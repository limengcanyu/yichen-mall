# 易宸商城 YiChen Mall v0.13.0

> 拆包裹发货：一张订单可以分多个包裹发出，每个包裹有自己的承运商、单号与商品清单，买家一眼看清哪件在哪个包裹里。

## 亮点

- **一单多包裹**：真实发货从来不是「一次全发」——部分缺货先发、多仓分头发、大小件分开寄、赠品补寄。M20 把 M19 的单个物流位升级为包裹表 `oms_order_package` + `oms_order_package_item`，`package_no` 形如 `{orderNo}-P{seq}`，`seq` 从 1 自增。
- **接口向后兼容**：`PUT /api/admin/orders/{id}/ship` 新增可选 `items:[{orderItemId, quantity}]`；不传 = 剩余未发全部，M19 的 19 处脚本零改动。传了就只发选中明细，重复行自动合并件数。
- **状态与时间口径不变**：首包裹在一条 `shipOrder` UPDATE 里写 `1 → 2`、`ship_time` 和订单级 `ship_company/ship_no`（保证 M19 接口不破）；追加包裹只插包裹行，不改状态、不改 `ship_time`，自动确认收货仍从首次发货起算。
- **超发在服务端就挡住**：累计已发件数按包裹明细求和现算，超发提示「明细『曜石黑 8GB+256GB』已发 1 件，剩余 0 件」；包裹上限 20；全部发完再发提示「订单已全部发货」。
- **买家 H5**：物流卡从「一张卡」变成包裹列表——每个包裹带「包裹 1/2」胶囊、承运商、等宽单号、复制、发货时间与本次件数；没发完时底部提示「商家已发出 1/2 件，剩余商品将尽快发出」。
- **管理端**：发货弹层按明细选件（默认勾满剩余、已发完的行置灰、底部实时「本次共 N 件」）；列表发货信息列多包裹显示「顺丰速运 等 2 个包裹」，并挂「已发 1/2 件」胶囊；`status=2` 且没发完时按钮变「追加发货」；详情抽屉新增「包裹」分组（序号、承运商、单号、件数、时间、明细）。

## 接口

- `PUT /api/admin/orders/{id}/ship`，body `{"company":"顺丰速运","trackingNo":"SF1234567890","items":[{"orderItemId":11,"quantity":1}]}`（`items` 可省略）
- `GET /api/orders/{id}`、`GET /api/admin/orders/{id}` 新增 `packages[]`、`shippedItemCount`、`allShipped`
- `GET /api/admin/orders` 列表新增 `packageCount`、`shippedItemCount`、`itemCount`、`allShipped`

## 验证

- 后端 363 项单测（`OrderServiceTest` 新增 7 项拆包用例 + 2 项列表包裹摘要）、Checkstyle 0；H5 85 项、管理端 52 项前端单测。
- 6 套 e2e 全绿，`scripts/refund_v2_e2e.py` 新增 M 段 21 项（179 → 200）：首包裹只发选中明细、超发拒绝、追加不改状态与 `ship_time`、订单级摘要仍为首包裹、全部发完再发被拒、明细不存在被拒、包裹表 `package_no` 与明细落库、管理端列表摘要、管理端详情一致、不传明细一次发完仍是一个整单包裹。
- 真实页面走查：管理端「追加发货」点通一次（toast「已发货，买家可在订单详情查看本次包裹」），列表从「已发 1/2 件」变「等 2 个包裹」；H5 单包裹与双包裹两种形态截图核对。

## 兼容性

- 老库 Flyway 自动迁移到 V16，无需手工改表；历史已发货订单没有包裹行，详情用订单级 `shipCompany/shipNo` 合成一个 `legacy` 包裹，前端照常展示。
- M19 发货调用（不传 `items`）行为不变：一次发完、仍是一个整单包裹。
- 不做物流轨迹查询（需第三方快递 API key）、包裹级改单、部分签收、合并发货、面单打印。
- 版本接口 `/api/ping` 返回 `pong @ yichen-mall v0.13.0`。
