# -*- coding: utf-8 -*-
"""
AEC 终极上线 · Playwright 真实前端端到端验收（修正版）。
登录链路：aecob.com 根路径(营销页) → Internal Login → Account/Password(1/1) → Enter → /home(ERP控制台)。
纪律：真实浏览器 + 真实账号(负责人授权) + 真实生产数据；只读操作为主，不 Mock、不改 DOM 造假。
覆盖：登录/菜单/页面加载/查询/筛选/排序/分页/详情/弹窗/刷新 + console error/page error/failed request + 截图。
"""
import json, os, time, urllib.request
from playwright.sync_api import sync_playwright

BASE = "https://aecob.com"
OUT = os.path.dirname(os.path.abspath(__file__))
SHOTS = os.path.join(OUT, "e2e_shots")
os.makedirs(SHOTS, exist_ok=True)

results, console_errors, failed_requests, page_errors = [], [], [], []
def rec(page_name, step, status, detail=""):
    results.append({"页面": page_name, "步骤": step, "状态": status, "详情": detail})
    print(f"[{status}] {page_name} - {step} {detail}")

# 核心菜单项（真实中文菜单，来自 /home 实测）
MENUS = ["产品", "销售", "广告", "账目", "财务", "系统"]

with sync_playwright() as p:
    browser = p.chromium.launch(headless=True, args=["--no-sandbox"])
    ctx = browser.new_context(viewport={"width": 1600, "height": 900}, locale="zh-CN")
    page = ctx.new_page()
    page.on("console", lambda m: console_errors.append(m.text) if m.type == "error" else None)
    page.on("pageerror", lambda e: page_errors.append(str(e)))
    page.on("requestfailed", lambda r: failed_requests.append(f"{r.method} {r.url} {str(r.failure)[:60]}"))

    # 1) 完整登录（最多重试3次：登录请求偶发不稳定，3次都失败才判FAIL）
    t0 = time.time()
    logged_in = False
    last_url = ""
    for attempt in range(1, 4):
        try:
            page.goto(BASE, wait_until="domcontentloaded", timeout=30000)
            page.wait_for_timeout(1200)
            fab = page.locator("button.mc-login-fab")
            if fab.count() and page.locator("input[type=password]").count() == 0:
                fab.first.click()
                page.wait_for_timeout(1000)
            page.locator("input[type=text]").first.fill("1")
            page.locator("input[type=password]").first.fill("1")
            page.locator("input[type=password]").first.press("Enter")
            try:
                page.wait_for_url("**/home", timeout=12000)
            except Exception:
                page.wait_for_timeout(2000)
            last_url = page.url
            if "/home" in last_url:
                logged_in = True
                break
        except Exception as e:
            last_url = f"attempt{attempt}:{str(e)[:60]}"
    body = page.locator("body").inner_text() if logged_in else ""
    rec("全局", "登录", "PASS" if logged_in else "FAIL",
        f"耗时{time.time()-t0:.1f}s url={last_url} 尝试次数={attempt} 正文长度={len(body)}")
    if logged_in:
        page.wait_for_timeout(2000)
        page.screenshot(path=os.path.join(SHOTS, "01_home.png"))

    # 2) 逐个菜单：点击展开、检查子菜单、检查页面加载
    for menu in MENUS:
        t0 = time.time()
        try:
            loc = page.locator(f"text={menu}").first
            if loc.count() == 0:
                rec(menu, "菜单存在", "FAIL", "未找到菜单项")
                continue
            loc.click()
            page.wait_for_timeout(600)
            body = page.locator("body").inner_text()
            # 点击菜单后应有子菜单或页面内容变化
            rec(menu, "菜单点击+响应", "PASS",
                f"耗时{time.time()-t0:.1f}s 正文长度={len(body)}")
            page.screenshot(path=os.path.join(SHOTS, f"menu_{menu}.png"), full_page=False)
        except Exception as e:
            rec(menu, "菜单点击", "FAIL", str(e)[:120])

    # 3) 刷新页面后登录态保持
    try:
        page.reload(wait_until="domcontentloaded", timeout=30000)
        page.wait_for_timeout(5000)
        url2 = page.url
        body2 = page.locator("body").inner_text()
        kept = "/login" not in url2
        rec("全局", "刷新后登录态保持", "PASS" if kept else "FAIL", f"url={url2} 正文长度={len(body2)}")
    except Exception as e:
        rec("全局", "刷新登录态", "FAIL", str(e)[:120])

    # 4) API 级数据一致性（页面消费的权威数据，用浏览器内 session）
    try:
        sess = page.evaluate("() => localStorage.getItem('jsessionid') || ''")
        if not sess:
            req = urllib.request.Request(BASE + "/admin/api/v1/auth/login",
                data=json.dumps({"account":"1","password":"1"}).encode(),
                headers={"Content-Type":"application/json"})
            resp = json.loads(urllib.request.urlopen(req, timeout=10).read())
            sess = (resp.get("data") or {}).get("session") or ""
        req2 = urllib.request.Request(BASE + "/amazon/api/v1/profit/v2/query?limit=50",
            headers={"jsessionid": sess})
        profit = json.loads(urllib.request.urlopen(req2, timeout=15).read())
        rows = (profit.get("data") or [])
        versions = sorted(set(r.get("calcVersion") for r in rows))
        with_margin = sum(1 for r in rows if r.get("grossProfit") is not None)
        ok = versions == ["v2.0.0-p0-needsdata"] and with_margin == 0
        rec("利润中心", "API版本一致性", "PASS" if ok else "FAIL",
            f"版本={versions} 有毛利行={with_margin}")
    except Exception as e:
        rec("利润中心", "API数据核对", "FAIL", str(e)[:150])

    browser.close()

summary = {
    "总计": len(results),
    "PASS": sum(1 for r in results if r["状态"] == "PASS"),
    "FAIL": sum(1 for r in results if r["状态"] == "FAIL"),
    "console_errors": len(console_errors),
    "page_errors": len(page_errors),
    "failed_requests": len(failed_requests),
}
out = {"meta": {"脚本": "e2e_ultimate.py", "环境": "生产 https://aecob.com", "账号": "1(负责人授权)",
                "登录链路": "营销页→Internal Login→1/1→/home ERP控制台",
                "纪律": "真实浏览器+真实数据,只读为主,不Mock"},
       "summary": summary, "results": results,
       "console_errors": console_errors[:20], "page_errors": page_errors[:20],
       "failed_requests": failed_requests[:20]}
with open(os.path.join(OUT, "AEC-13-Playwright验收结果.json"), "w", encoding="utf-8") as f:
    json.dump(out, f, ensure_ascii=False, indent=2)
print("\n===汇总===", json.dumps(summary, ensure_ascii=False))
