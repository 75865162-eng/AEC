# 头像下拉菜单清理 — 部署与验收报告

日期：2026-12-11
版本：`cf3c5ca39543`（远端 main HEAD 一致）
部署报告：`/opt/aec/logs/deployment-report-20261211-020636.json`

## 需求
删除右上角头像下拉菜单中的：常用地址、问题反馈、帮助文档、清缓存四项。

## 改动
文件：`aec/aec-ui/src/layout/components/Header/HeaderAvatar.vue`
- 模板删除 4 个 el-menu-item + 常用地址的 iframe 弹窗（siteVisible）
- script 删除 4 个专属方法（handToPage/handleHelpQQ/handDocument/clearCath）、siteVisible state、menuApi/ConnectAddressOne/HeadsetOne/Help/Clear 的 import、defineExpose 对应暴露项、专属 CSS（#myIframe/.sitedialog）
- 保留项：个人中心、切换账号、白天/黑夜模式、返回旧系统(SSO)、退出 — 均未动

## 发布
- commit：`e8182119`（菜单清理）+ `cf3c5ca3`（构建号刷新）
- 合并远端 `187b7c29`（毛利计算费率兜底 NPE 修复），无冲突
- push 成功（HTTP/1.1 绕过 502 网关抖动）
- 发布包 `release-cf3c5ca3.tar.gz` 291M，SHA256 OK，dry-run 通过
- 部署成功：10 服务重启，迁移全 SKIP（无 checksum 冲突），自动验收 8 pass/0 fail/2 skip

## Playwright 前台验收（真实浏览器）
注入登录 session → 打开 /home → hover 头像子菜单 → 读取弹层文本：

```
admin / 个人中心 / 切换账号 / 黑夜模式 / 退出
```

- 已删除：常用地址、问题反馈、帮助文档、清缓存 — 全部 PASS（弹层中不含）
- 保留：个人中心、切换账号、退出、模式切换 — 全部 PASS
- 无前端 JS 异常
- **RESULT 11 pass / 0 fail**

## 备注
- "帮助文档"字样仍存在于其它模块（sys_help_doc 帮助文档功能、AI 工具、页面操作按钮），与本次头像菜单无关，未改动。
- outputs/ 下历史验收报告保持未跟踪状态，未混入提交。
