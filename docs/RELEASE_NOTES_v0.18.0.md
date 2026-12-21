# 易宸商城 YiChen Mall v0.18.0

发布日期：2026-12-21 · Tag：`v0.18.0`

## 本次主题：物流轨迹查询

M19/M20 让订单能发货、能拆包裹，但买家看到只有「顺丰 SF1234567890」，具体走到哪一步得自己去快递官网查。这一版把发货之后的黑盒补上：每个包裹一条节点时间线，买家在订单详情、客服用管理端都能看。

## 新增

- **数据**：`V19__ship_trace.sql` 给 `oms_order_package` 加 `trace_synced_at`，新建 `oms_ship_trace`（`node_time / status_code / description / location`，唯一键 `uk_trace_node(package_id, node_time, status_code)` + `idx_trace_package`）。
- **渠道抽象**：`LogisticsChannel` 接口（交易域声明），`MockLogisticsChannel` 按发货时间 `+0h/6h/18h/30h/36h` 生成「已揽收/运输中/运输中/派送中/已签收」确定性节点，只返回已发生的；将来接顺丰/快递鸟只换实现，上层不动。
- **懒同步**：读轨迹时若包裹未同步或超过 10 分钟（`yichen.mall.logistics.refresh-minutes`，`<=0` 关闭）才拉渠道；已有 `SIGNED` 的包裹是终态不再拉；节点 `INSERT IGNORE` 幂等；渠道异常只 warn 并返回缓存，不影响订单详情打开。
- **接口**：
  - `GET /api/orders/{id}/traces` 买家看自己订单，未发货返回空数组，他人订单按「订单不存在」拒绝。
  - `GET /api/admin/orders/{id}/traces` 管理端同结构。
  - `POST /api/admin/orders/{id}/traces/sync` 强制同步（忽略节流，已签收仍跳过），返回 `added` 新增节点数。
- **买家 H5**：包裹卡每个包裹底部「查看物流轨迹 ›」，底部弹层展示承运商 + 单号（可复制）、状态胶囊（已签收绿 / 派送中蓝 / 运输中靛 / 已揽收灰）、节点时间线（最新高亮）、空态与「轨迹自动更新」提示。
- **管理端**：包裹行「轨迹」按钮，弹层顶部「刷新轨迹」，同步后 toast「已同步，新增 N 个节点」；已签收/历史包裹按钮禁用。

## 口径与边界

- 节点状态只有 `PICKED / TRANSIT / DELIVERING / SIGNED / EXCEPTION` 五种；节点按时间倒序、同时间按 `SIGNED > DELIVERING > TRANSIT > PICKED > EXCEPTION` 兜底。
- 历史订单（无包裹行）返回 `legacy=true` 的占位包裹 + 空节点，不为它补造包裹行；列表接口不带轨迹，避免一页 20 单各自查渠道。
- 不做轨迹推送、签收自动确认（仍由 M14 的 10 天任务负责）、面单打印、ETA 预测、物流异常工单，也不接真实快递接口（与微信/支付宝同样留待真实资质）。

## 兼容性

- 新增 Flyway `V19`：只加一列与一张新表，不改既有列语义，历史订单 `trace_synced_at` 为空、读时首次懒同步。
- 三个新接口均为增量；`/api/ping` 返回 v0.18.0。

## 验证

- 后端单测 **433**（新增 `LogisticsTraceServiceTest` 10 例、`MockLogisticsChannelTest` 9 例）。
- H5 **149**（新增 `utils/shipTrace.spec.ts` 13 例）、管理端 **62**。
- e2e **580**（10 套）：新增 `scripts/logistics_e2e.py` 35 项，覆盖未发货空态、权限、懒同步节流、手动同步幂等、`ship_time` 前移 31h/40h 的节点递增、已签收终态、拆包裹独立轨迹、legacy 占位、列表不带轨迹。
