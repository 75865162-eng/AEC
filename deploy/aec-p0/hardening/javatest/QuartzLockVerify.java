import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** 用真实 Spring Data Redis API 复刻 QuartzTaskFactory 锁块，验证双实例互斥行为 */
public class QuartzLockVerify {
    static final String LOCK_PREFIX = "aec:scheduler:lock:";
    static final DefaultRedisScript<Long> UNLOCK = new DefaultRedisScript<>(
        "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end", Long.class);
    static final StringRedisTemplate redis;

    static {
        LettuceConnectionFactory cf = new LettuceConnectionFactory("127.0.0.1", 16380);
        cf.afterPropertiesSet();
        redis = new StringRedisTemplate(cf);
        redis.afterPropertiesSet();
    }

    /** 与 executeInternal 锁块逐字一致的核心逻辑 */
    static boolean tryExecuteOnce(String jobPath, String instanceName, AtomicInteger executed) {
        String lockKey = LOCK_PREFIX + jobPath;
        String lockValue = UUID.randomUUID().toString();
        long ttl = 30, renew = 10;
        boolean locked = false;
        ScheduledExecutorService renewer = null;
        try {
            Boolean acquired = redis.opsForValue().setIfAbsent(lockKey, lockValue, ttl, TimeUnit.SECONDS);
            if (!Boolean.TRUE.equals(acquired)) {
                System.out.println("  [" + instanceName + "] 锁被占用，跳过（不执行）");
                return false;
            }
            locked = true;
            final StringRedisTemplate r = redis;
            final long ttlFinal = ttl;
            renewer = Executors.newSingleThreadScheduledExecutor();
            renewer.scheduleAtFixedRate(() -> {
                try { r.execute(new DefaultRedisScript<>(RenewScript.S, Long.class),
                        Collections.singletonList(lockKey), lockValue, String.valueOf(ttlFinal)); }
                catch (Exception ignored) {}
            }, renew, renew, TimeUnit.SECONDS);
            // 模拟业务执行（带登录态 HTTP 调用）——不同实例耗时不同，制造重叠
            executed.incrementAndGet();
            Thread.sleep(instanceName.equals("A") ? 400 : 100);
            return true;
        } catch (Exception e) {
            System.out.println("  [" + instanceName + "] 异常: " + e.getMessage());
            return false;
        } finally {
            if (renewer != null) renewer.shutdownNow();
            if (locked) {
                try { redis.execute(UNLOCK, Collections.singletonList(lockKey), lockValue); }
                catch (Exception e) { System.out.println("  释放异常(TTL兜底): " + e.getMessage()); }
            }
        }
    }
    static class RenewScript { static final String S =
        "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('expire', KEYS[1], ARGV[2]) else return 0 end"; }

    public static void main(String[] args) throws Exception {
        String jobPath = "/amazon/api/v0/orders/refreshOrder";
        redis.delete(LOCK_PREFIX + jobPath);
        AtomicInteger executed = new AtomicInteger(0);
        CyclicBarrier barrier = new CyclicBarrier(2);
        Runnable instA = () -> { try { barrier.await(); } catch(Exception e){} tryExecuteOnce(jobPath, "A", executed); };
        Runnable instB = () -> { try { barrier.await(); } catch(Exception e){} tryExecuteOnce(jobPath, "B", executed); };
        Thread t1 = new Thread(instA), t2 = new Thread(instB);
        t1.start(); t2.start(); t1.join(); t2.join();

        System.out.println("双实例同时触发同一任务，实际执行次数=" + executed.get());
        boolean pass = executed.get() == 1;
        System.out.println(pass ? "[PASS] 同一任务双实例仅执行1次（无重复拉取）" : "[FAIL] 出现重复执行");
        System.exit(pass ? 0 : 1);
    }
}
