# 易宸商城 YiChen Mall v0.19.0

发布日期：2026-12-21 · Tag：`v0.19.0`

## 本次主题：运营看板（工作台二期）

一期工作台只有累计数字：累计订单、累计交易额。看到「今天卖了多少、比上周好还是差、有没有货快卖光了」，得自己翻订单页和库存页。这一版把工作台升级成真正的运营看板：选一个区间，一次请求拿到区间 GMV、环比、趋势、转化、退款、热销与待办。

## 新增

- **接口**：`GET /api/admin/dashboard?days=1|7|30`（仅 ADMIN），一次返回 `range / metrics / prev / trend / hotProducts / lowStock / todos / orderTotal / statusCounts / salesAmount`；`days` 非 1/7/30 一律回落 7 且不报错。
- **指标口径**：
  - 区间左闭右开 `[start, endExclusive)`，GMV 按 `pay_time` 归集，**含之后退款的单**；净 GMV = GMV − 区间已退款金额（不小于 0）；退款率 = 退款额 / GMV。
  - 支付转化率 = 付款单数 / 下单数；客单价 = GMV / 付款单数；比率 1 位小数、金额 2 位小数。
  - 环比 = (本期 − 上期) / 上期，上期为 0 返回 `null`（前端显示「—」），本期与上期等长、上期紧邻本期之前。
  - 待办是**全量累计**值（待发货 / 待审退款 / 待补发 / 待买家补款 / 低库存 SKU），不随区间变化。
- **趋势**：按天给出付款单数与 GMV，点数等于区间天数，日期升序、末日为今天；两列都按 `pay_time` 归集，保证柱高与单量是同一批订单。
- **热销 Top 5**：按已付款件数聚合到 SPU，带件数与金额；**低库存 Top 10**：`可售 = stock − locked_stock ≤ 阈值`（`yichen.mall.dashboard.low-stock-threshold`，默认 10，`<0` 关闭），禁用 SKU 不参与，按可售升序。
- **架构**：看板聚合整体放在 `yichen-mall-server` 的 `com.yichen.mall.dashboard`，不放进交易模块——模块依赖是 `member → trade → product`，交易模块反向读会员会成环。
- **数据**：`V20__dashboard_index.sql` 加 5 条读路径索引；退款区间统计用 `idx_refund_status_time (status, refund_time)`。
- **管理端**：工作台整页重写——问候头（区间成交额）+ 今天/近 7 天/近 30 天切换（记忆到 `localStorage`）+ 待办 5 卡（可点击跳转，0 时置灰）+ 资产行 + KPI 6 卡（前 3 张带环比徽标）+ GMV 趋势柱（柱顶付款单数、30 天横向滚动、日期标签隔 3 天）+ 订单状态分布 + 热销 Top 5 + 低库存列表。

## 口径与边界

- 不引 echarts：手写 div 柱状图，柱高按 GMV 占比、最低 2% 保证零值可见，`title` 给「日期 + 单量 + GMV」。
- 环比徽标只给 GMV / 付款订单 / 客单价：转化率与退款率是比率型指标，再算百分比容易误读，直接展示绝对值。
- 不做自定义日期区间、导出、推送、漏斗转化、多店对比。

## 兼容性

- 新增 Flyway `V20`：只加索引，不改表结构；升级只需重启。
- 路径不变，一期 `/api/admin/dashboard` 的累计字段仍在响应里（`orderTotal` / `statusCounts` / `salesAmount`），旧调用方不受影响；`days` 为新增可选参数。
- `/api/ping` 返回 v0.19.0。

## 验证

- 后端单测 **442**（删除交易模块 4 个旧看板例，`DashboardServiceTest` 迁入 server 并扩到 13 例）。
- 管理端 **73**（新增 `utils/dashboard.spec.ts` 11 例），`npm run lint` 与 `npm run build`（含 `vue-tsc --noEmit`）通过。
- e2e **643**（11 套）：新增 `scripts/dashboard_e2e.py` 63 项，覆盖权限、参数归一、返回结构、GMV/付款单/客单价/转化率、净 GMV 与退款率、趋势求和与日期连续、环比上期为 0 返回 null、订单前移 8 天后跨窗口、热销件数与金额、低库存可售口径与补货/禁用、会员与收藏足迹计入区间、累计口径与库内一致。
- 截图走查：7 天 / 30 天 / 今天三档（待办、资产、KPI 环比、趋势柱、状态分布、热销、低库存全部按接口数值渲染）。
