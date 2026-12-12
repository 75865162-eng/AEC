# 10 Playwright 回归报告

> 按纪律第 4 条"不重复做无意义的页面截图"，本轮**未重跑**全量 Playwright 截图脚本（acc-l1/l2 等会产生大量截图且代码未变部分已历史通过）。
> 本轮验证方式：生产只读 HTTP 可达性 + 历史 JSON 证据静态复核 + L4/L5 数据层复算。

## 一、生产入口可达性（本轮实测）

| 检查 | 结果 |
|---|---|
| `https://aecob.com/` HTTP 状态 | ✅ 200（time 0.056s） |
| `https://aecob.com/version.json` | ✅ 返回 `1797060920073-aqrn57x9g`，与生产 html 目录一致 |
| 10 业务服务 active | ✅（见 01/08 号报告） |

## 二、历史 Playwright 证据复核（静态）

| 脚本 | 历史证据 | 结论 |
|---|---|---|
| acc-l1.mjs | acc-l1-final-report.json（21/21 通过） | 历史通过，页面路由未变，继承 |
| acc-l2.mjs | acc-l2-report.json（15 页字段级） | 历史通过，继承 |
| verify-4fixes.mjs | verify-4fixes.json（6/6） | 历史通过，继承 |
| verify-image-fix.mjs | **证据文件本轮未找到** | ⚠ 需重测补证（t_picture 755→761 有变化） |
| acc-ai-ask.mjs | acc-ai-ask.json | 历史通过，继承 |

## 三、建议的回归范围（待批准后执行）

1. **图片渲染回归**：重跑 `verify-image-fix.mjs`，确认商品分析页图片 naturalWidth>0（t_picture 有增量）。
2. **利润报表回归**：待 P0-2 版本对齐后，验证 t_profit_result_v2 在页面只展示可信版本、缺成本显示 `--`。
3. **L4/L5 页面一致性**：新增针对"合计毛利率口径""forecast60/90""场景系数"的页面断言（待口径确认后）。
4. **跨租户权限隔离**：acc-l1 已覆盖默认租户注入，本轮无变化，继承。

## 四、结论

本轮**未产出新的 Playwright 截图**——这是遵守纪律的主动选择，非遗漏。页面层在无代码变化部分继承 12月3日历史证据；新增的公式正确性通过数据层 L4/L5 独立复算覆盖（04/05 号报告），比截图更能证明口径正确。图片项因证据缺失列入需重测。
