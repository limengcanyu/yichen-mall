# 易宸商城 YiChen Mall v0.16.0

> 订单中心增强：待付款倒计时与自动关单同口径、订单号/商品名一键搜索、任意订单「再来一单」按可用库存封顶加回购物车。

## 亮点

- **倒计时不在前端另算一套**：`OrderService` 注入 `yichen.mall.order.timeout-minutes`（默认 30），待支付订单返回 `payDeadline = createdAt + timeoutMinutes` 与 `payRemainSeconds`，和 `OrderTimeoutTask` 自动关单共用同一个配置项——改配置只改一处，页面倒计时与真实关单时间不会漂。剩余秒数不为负，任务还没扫到超时单时是 `0`，前端提示「订单已自动关闭，请刷新」。
- **只有待支付订单带倒计时**：`payDeadline/payRemainSeconds` 在已支付、已发货、已完成、退款等状态下为 `null`，避免页面为每种状态各写一套判断；详情额外返回 `timeoutMinutes`，前端文案不必硬编码 30。
- **搜索一条输入框覆盖两种命中**：`GET /api/orders?keyword=` 同时模糊订单号与明细商品名（`EXISTS (SELECT 1 FROM oms_order_item ...)` 走 `idx_order`），trim 后 ≤32 字（超长报中文业务错误），并与 `status`、`afterSale` 条件 **AND** 叠加——「待发货里搜这个商品」这种组合查询直接可用，不需要新增筛选维度。
- **再来一单逐行判定，能加就加**：`POST /api/orders/{id}/reorder` 把明细按行加回购物车，可用库存（`stock - locked_stock`）封顶，原数量超过余量就按余量加入；下架或售罄的明细**跳过并回报原因**（`skipped[{skuId,skuName,reason}]`），不会因为一件下架整单失败。
- **再来一单只碰购物车**：不锁库存、不建单、不用券、不改任何状态；已取消、已退款订单同样可再来一单——这才是买家对「再来一单」的真实期待。
- **买家 H5 三处体验补齐**：订单列表顶部搜索条（回车搜索、清空恢复、「没有匹配的订单」空态）、待支付卡片倒计时行（≤5 分钟转红、归零提示刷新）、任意状态可点「再来一单」并经弹层直达购物车；详情页待支付状态头内嵌「请在 mm:ss 内完成支付，超时自动关闭」横幅，与原有状态提示互斥不重复。

## 接口

- `GET /api/orders?pageNo=&pageSize=&status=&afterSale=&keyword=` —— 我的订单分页，新增 `keyword`（订单号或商品名，trim、≤32 字）；待支付行带 `payDeadline` / `payRemainSeconds`
- `GET /api/orders/{id}` —— 详情新增 `payDeadline` / `payRemainSeconds` / `timeoutMinutes`
- `POST /api/orders/{id}/reorder` —— 再来一单，返回 `{added, addedQty, skipped:[{skuId,skuName,reason}]}`

## 验证

- 后端 401 项单测（+6：倒计时正/反向、超长关键词被拒、reorder 正常带跳过、按可用库存封顶、他人订单被拒），Spotless / Checkstyle 0。
- H5 122 项单测（新增 `orderCenter.spec.ts` 13 项：0/59/3600 秒文案边界、紧迫与归零判定、本地截止时间换算、关键词校验、再来一单摘要与跳过明细），`vue-tsc` 与 lint 通过；管理端 62 项不受影响。
- 8 套 e2e 全绿，新增 `scripts/order_center_e2e.py` **36 项**：倒计时字段与 `createdAt + 30 分钟` 口径、支付后不再返回倒计时、订单号精确/后缀/商品名/叠加状态/trim/超长/无结果七种搜索、再来一单正常加入与累加、库存置 0 与 SKU 下架逐行跳过、他人订单被拒、已取消订单可再来一单、**SQL 前移 `created_at` 31 分钟**后等任务关单并核对状态与倒计时（不 sleep 30 分钟）。
- 真实页面走查：订单列表（倒计时常态 / 剩余 00:06 紧迫态 / 归零提示）、搜索命中与空态、再来一单弹层、订单详情倒计时横幅。

## 兼容性

- 无数据库变更，沿用 `yichen.mall.order.timeout-minutes`；`payDeadline/payRemainSeconds` 为新增字段，旧客户端忽略即可。
- `GET /api/orders` 不传 `keyword` 时行为与旧版一致；`POST /api/orders/{id}/reorder` 为新增接口，仅操作当前登录用户自己的订单。
- 不做：改订单状态机、列表上拉分页、管理端改动、发票、物流轨迹、金额/时间区间搜索。
- 版本接口 `/api/ping` 返回 `pong @ yichen-mall v0.16.0`。
