#!/usr/bin/env python3
# 验证 QuartzTaskFactory 分布式锁原语语义（与Java实现一致：SET NX EX + Lua校验value释放 + TTL续期）
import redis, time, threading
r = redis.Redis(host='127.0.0.1', port=16380, db=0, decode_responses=True)
UNLOCK = "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end"
RENEW  = "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('expire', KEYS[1], ARGV[2]) else return 0 end"

results = []
def rec(name, cond, detail=""):
    results.append((name, cond, detail))
    print(f"[{'PASS' if cond else 'FAIL'}] {name} {detail}")

# 测试1：双实例原子抢锁（同一 jobPath 只有一个成功）
key = "aec:scheduler:lock:samejob"
r.delete(key)
acquired = {}
def try_lock(inst, val):
    acquired[inst] = bool(r.set(key, val, nx=True, ex=30))
t1 = threading.Thread(target=try_lock, args=("A", "uuidA"))
t2 = threading.Thread(target=try_lock, args=("B", "uuidB"))
t1.start(); t2.start(); t1.join(); t2.join()
rec("双实例并发抢锁-仅1个成功", sum(acquired.values()) == 1, f"结果={acquired}")
winner = [k for k,v in acquired.items() if v]
loser = [k for k,v in acquired.items() if not v]
rec("抢锁失败方被跳过(不执行)", len(loser)==1, f"失败方={loser}")

# 测试2：Lua安全释放-不能删他人锁
loser_val = "uuidB" if "B" in loser else "uuidA"
winner_val = "uuidA" if "A" in winner else "uuidB"
res = r.eval(UNLOCK, 1, key, loser_val)
rec("Lua释放-失败方删不掉赢家锁", res==0 and r.get(key)==winner_val, f"del返回={res}, 锁值={r.get(key)}")

# 测试3：赢家正确释放
res = r.eval(UNLOCK, 1, key, winner_val)
rec("Lua释放-赢家可释放自己的锁", res==1 and r.get(key) is None, f"del返回={res}")

# 测试4：TTL自动过期兜底（异常退出不死锁）
k2 = "aec:scheduler:lock:ttlfail"
r.set(k2, "v", ex=2)
rec("TTL设置生效", 0 < r.ttl(k2) <= 2, f"ttl={r.ttl(k2)}")
time.sleep(3)
rec("异常后TTL过期-锁自动释放", r.exists(k2)==0, f"exists={r.exists(k2)}")

# 测试5：看门狗续期（长任务执行中超周期）
k3 = "aec:scheduler:lock:renewjob"
r.set(k3, "v", ex=10)
res = r.eval(RENEW, 1, k3, "v", "60")
rec("Lua续期-匹配value成功", res==1 and r.ttl(k3)>50, f"renew返回={res}, 新ttl={r.ttl(k3)}")
res2 = r.eval(RENEW, 1, k3, "wrongval", "60")
rec("Lua续期-错误value被拒(不误续他人)", res2==0, f"renew返回={res2}")

# 测试6：锁过期后另一实例可抢（避免永久死锁）
k4 = "aec:scheduler:lock:expire"
r.set(k4, "old", ex=1)
time.sleep(2)
got = r.set(k4, "new", nx=True, ex=30)
rec("锁过期后新实例可抢(无死锁)", bool(got), f"新抢锁={got}")
r.delete(k4)

print("\n=== 汇总 ===")
passed = sum(1 for _,c,_ in results if c)
print(f"PASS {passed}/{len(results)}")
raise SystemExit(0 if passed==len(results) else 1)
