# 易宸商城 YiChen Mall v0.50.0 · 订单明细导出

## 一句话

上一版的数据导出中心只出了两张「一行一单」的表；运营真正要拆的是明细——哪个 SKU 卖了几件、退了几件、按品类汇总多少流水。本版补上第 3 张报表：一行一条订单明细，19 列，订单字段每行重复，拿到就能直接透视。

## 为什么需要它

订单流水（17 列）回答「这一单付了多少」，回答不了「卖了哪些货」。要回答后者，运营目前只有两条路：翻订单详情一单一单抄，或者拿订单 CSV 再去系统里反查每个 `orderNo` 的明细——两条都不现实。

差别不只是「多几列」：

- 粒度不同。订单表一行一单，明细表一行一个 SKU；同一单买 3 个 SKU 就是 3 行，`SUM(lineAmount)` 才是商品额。
- 口径不同。`skuName` 要的是**下单时的快照**（当时选的规格），`skuNo`/`spuName` 要的是**商品主数据当前值**（现在的编码与商品名，商品下线了也得能查），两者都可能不一样，所以都给。
- 退款要按件。订单级的 `refundedAmount` 是钱，明细要的是「这一行退了几件」，只有把售后单按明细聚合才能算。

## 做了什么

1. **`GET /api/admin/orders/items/export`（trade）** —— 参数与订单流水完全一致（`status` / `orderNo` / `from` / `to`），响应 `Content-Type: text/csv;charset=UTF-8` + `Content-Disposition: attachment; filename="order-items-yyyyMMdd-HHmm.csv"`，UTF-8 BOM。
2. **`OrderItemMapper#exportItems`** —— wrapper 表达不了这个查询（要 join 商品主数据 + 退款件数派生表），用原生 `@Select("<script>")`：`oms_order_item i JOIN oms_order o` 左连 `pms_sku s` / `pms_spu p`，再左连一个按 `order_item_id` 聚合的退款件数派生表。
3. **`ExportService#exportOrderItems`** —— 第 3 个方法，复用同一套 `MAX_ROWS = 5000` 探超（`LIMIT 5001`）、同一套日期倒挂/非法状态校验、同一套 `CsvCodec` 编码与 `CsvDownload.stamped("order-items")` 文件名。
4. **管理端「数据导出」页第 3 张报表卡** —— 「订单明细 / 19 列」，选中后筛选栏变「状态 + 订单号 + 下单日期」，下方 5 条列口径说明。顺手把报表元信息补了一个 `dateLabel` 字段，页面不再用 `key === 'orders' ? ... : ...` 猜标签；导出调用也从「按 key 三元选函数」改成 `exportReportCsv(report.path, params)` 一个入口。

## 19 列（顺序不可变）

`orderNo, status, statusLabel, userId, createdAt, payTime, skuNo, spuId, spuName, skuId, skuName, quantity, skuPrice, originPrice, flashSaleName, lineAmount, refundedQuantity, orderPayAmount, orderRefundedAmount`

排序 `o.id ASC, i.id ASC` —— 同一单的明细必然相邻，且单与单之间按订单先后。

## 三个设计取舍

**为什么不新建一个 `OrderItemExportService`**：导出这件事的边界是「把筛选结果编成 CSV」，编排放哪儿不该因为第 3 张表就分家。`ExportService` 现在三个方法共用 `MAX_ROWS`、共用参数校验、共用 `CsvCodec`/`CsvDownload`，拆开只会让「上限改 5000」这种事要改两处。

**为什么 `refundedQuantity` 只算 `status=1` 的售后单**：售后有 0 待审核 / 1 已完成 / 4 待买家退货 / 5 待商家收货 / 6 待补发 / 7 换货完成 / 8 待补款 等状态。只有「已完成」才真的退了货、钱也退了；把申请中的也算进去，退一件的明细会连续两周显示退了两件。用一张派生表一次聚合（`GROUP BY ri.order_item_id`），避免 5000 行跑 5000 次子查询。

**为什么 join 商品主数据时不带 `deleted = 0`**：商品被逻辑删掉、SKU 下架后，历史订单仍然要能读出它的编码与商品名（这是对账刚需）。带上 `deleted = 0` 会让这些行直接变空串。所以 `pms_sku` / `pms_spu` 只按 `id` 连，行不存在时该几列为 `NULL`，导出层按空串输出。

## 踩过的坑

**MyBatis 映射 record 是按位置，不是按别名。** 第一次真机 curl 报 `Cannot determine value type from string '山野 云南小粒咖啡豆'` —— SQL 里的 `AS orderNo` 这类别名对 record 构造映射不生效（`argNameBasedConstructorAutoMapping` 默认关），列是按顺序塞进构造参数的。当时的 select 列表把 `skuNo` 放在第 14 位、`skuId` 放在第 6 位，而 record 的字段顺序是 `skuNo` 第 6、`spuName` 第 8 —— `spu_id` 落进了 `spuName`，JDBC 拿到字符串要转 Long 就炸了。修法是把 select 列表逐列对齐 record 字段顺序，并在方法注释里写明这条约束。

**回归脚本不能假设「库里没有进行中的促销」。** 全量 e2e 这一轮在优惠券套挂了 4 项：演示态播种脚本 `scripts/demo-seed.sh` 会主动启用种子满减，成交价被减 30，而券套的断言是「实付 = 商品总额 − 券额」，差一个活动减免就红。此前这个耦合只在 `promotion_e2e` / `flash_sale_e2e` 内部各自处理过，券套没防。修法是券套开跑前先把进行中的满减与限时折扣逐条停用（`quiet_promotions`），本套只看券，先清场再取价。

## 边界（服务端校验，中文业务错误）

| 项 | 规则 | 报错 |
|---|---|---|
| 日期先后 | 开始不晚于结束（单边可缺省） | `开始日期不能晚于结束日期` |
| 行数 | 明细行 ≤ 5000（不是订单数） | `导出结果超过 5000 行上限，请缩小时间范围或筛选条件` |
| 订单状态 | 只收 `0~6` | `非法订单状态：9` |
| 鉴权 | 仅 ADMIN | 401 |

## 数据

- 后端 1190 → **1194** 单测（`ExportServiceTest` 9 → 12，`AdminOrderShipImportControllerTest` 5 → 6），行覆盖 **85.71%** / 分支 **72.29%**
- 管理端 353 → **355**（31 文件，`exportCenter.spec.ts` 12 → 14）；H5 291 不变
- e2e 29 套 1895 → **1907 项**（第 8 套 `order_center_e2e.py` 55 → 67：未登录 401 / `Content-Type` / 附件名 / BOM / 19 列表头逐列 / 行数与库内明细数对账 / 同一订单明细行连续不交错 / `lineAmount = skuPrice × quantity` / 状态过滤逐行 / **退款件数与库内已完成售后单对账** / 日期倒挂与非法状态）
- schema 仍 **V34**（本版无 DDL，纯只读）；`/api/ping` 返回 `v0.50.0`

## 升级提示

- 无表结构变更，`./scripts/dev.sh rebuild app` 即可；管理端需 `rebuild web` 才会出现第 3 张报表卡。
- 入口：管理端左侧「数据导出」→「订单明细」卡。
- 明细表上限按**明细行**算，一单多件会比订单流水更早触顶，建议先按状态或日期缩小范围。
