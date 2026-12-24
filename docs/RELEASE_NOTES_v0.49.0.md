# 易宸商城 YiChen Mall v0.49.0 · 数据导出中心

## 一句话

管理端此前有 4 个「下载 CSV」的入口，实现是 3 份几乎逐行的私有方法 + 2 份重复的时间戳格式化；而运营最需要的两张表——订单流水、结算单——只能翻页看，导不出来。本版把下载通道收敛成一处，并补上这两张表的导出。

## 为什么需要它

翻页看数据和拿走数据是两件事。对账要发给财务、发给店主、发进 Excel 做透视，都需要一份文件。此前能导出 CSV 的只有「商品批量导入导出」「SKU 批量调库存」「订单批量发货模板」三处内部脚手架，普通人用的列表页一个都导不了。

同时，这三处的下载代码是复制出来的：`SpuController`、`SkuController`、`AdminOrderController` 各写一份 `download(byte[], filename)`，CSV 的 `MediaType` 声明两种写法各来一次，文件名时间戳在两个 ImportService 里各拼一遍。加第四个入口前先把这条通道收成一个类，否则就是第四份复制。

## 做了什么

1. **`CsvDownload`（framework/web）** —— 一个常量 `CSV = text/csv;charset=UTF-8`、一个 `of(bytes, filename)` 组 `ResponseEntity`、一个 `stamped(prefix)` 出 `前缀-yyyyMMdd-HHmm.csv`。4 处存量调用全部改过来（`SpuController` / `SkuController` / `AdminOrderController#shipTemplate` / `SpuImportService` / `SkuStockImportService`），删掉 3 个私有 `download` 方法与 2 套 `DateTimeFormatter`。
2. **`ExportService`（trade）** —— 两个方法：`exportOrders(status, orderNo, from, to)` 出 17 列订单流水，`exportSettlements(status, from, to)` 出 15 列结算单，都带 UTF-8 BOM（Excel 直开不乱码）。
3. **两个端点** —— `GET /api/admin/orders/export`、`GET /api/admin/settlements/export`，字面量路径优先于 `/{id}`，参数 `@DateTimeFormat` 收 `yyyy-MM-dd`。
4. **管理端「数据导出」页** —— 两张报表卡（订单流水 / 结算单），选中谁就换谁的筛选栏与列说明卡；顶部实时回显「当前条件：全部数据 / 订单号含「Y2026」/ 下单日期 2026-12-01 起」；点导出走裸 `axios` 拿 blob 落盘。
5. **`utils/exportCenter.ts` 11 纯函数 + 12 单测** —— 报表元信息、条件校验（日期倒挂先在前端拦）、query 拼装（空值不上 URL）、文件名兜底、`isJsonBlob` 判定业务错误。

## 四个设计取舍

**为什么业务错误要按 Content-Type 判，而不是按状态码**：这个项目所有业务错误都是 `HTTP 200 + {"code":1000,"msg":"..."}`。导出接口返回的是二进制流，如果直接用项目的 `api` 实例（拦截器按 `R<T>` 解包），一个「导出结果超过 5000 行上限」的 JSON 会被存成 `orders-20261224-1801.csv`，用户打开是乱码。所以下载走裸 `axios` + `responseType: 'blob'`，拿到响应后先看 `Content-Type` 是不是 `application/json`，是就读文本、解出 `msg` 抛错 —— 这条判定在 `isJsonBlob()` 里，单测覆盖了「JSON 伪装成 blob」的场景。

**为什么上限是 5000 行且直接拒绝、不截断**：截断是最坏的体验——用户拿到一份 5000 行的文件，以为就是全部，拿去对账永远差一截，而且没有任何提示能让他察觉。所以命中上限就报「导出结果超过 5000 行上限，请缩小时间范围或筛选条件」，让他自己缩条件。探超用 `LIMIT 5001` 一次查询判定，不做 `COUNT(*)` 再查一遍。

**为什么不做分页查询复用**：分页的 `PageQuery.MAX_PAGE_SIZE = 100`，导 5000 行要 50 次查询再拼接，比一次 `LIMIT` 慢且更占连接。导出是单表只读、无 join，直接一条 `LambdaQueryWrapper` 查完 —— 唯一要注意的是**先探超再取数**，否则内存里已经装下 20 万行了才发现超限。

**为什么不导出订单明细行、为什么不导手机号**：明细行会把 21 行变成 60 行、把列数从 17 拉到 25，且需要 join 两张表，属于「另一张报表」而非本表的另一种格式。手机号与收货人则更敏感 —— 管理端列表本来就不下发这两个字段，CSV 落到本地文件就脱离了权限体系（转发、截图、上传网盘都拦不住），所以**页面上能看到的才导出**。

## 两张表的列（口径）

订单流水 17 列，`id ASC`：

`orderNo, status, statusLabel, userId, totalAmount, promotionAmount, couponAmount, pointsUsed, pointsAmount, freightAmount, payAmount, refundedAmount, createdAt, payTime, shipTime, shipCompany, shipNo`

结算单 15 列，`periodStart DESC, id DESC`：

`settleNo, periodStart, periodEnd, orderCount, gmv, refundCount, refundAmount, netGmv, commissionRate, commissionAmount, settleAmount, statusLabel, settledBy, settledAt, remark`

统一口径：状态给「数字 + 中文」两列（数字便于 Excel 筛选，中文便于人读，中文只取 `OrderStatus.getLabel()` 与 `SettlementView.labelOf()`，不另写一份映射）；金额 2 位小数 HALF_UP；佣金率 4 位；时间 `yyyy-MM-dd HH:mm:ss`；空值输出空串而非 `null`。

## 边界（服务端校验，中文业务错误）

| 项 | 规则 | 报错 |
|---|---|---|
| 日期先后 | 开始不晚于结束（单边可缺省） | `开始日期不能晚于结束日期` |
| 行数 | ≤ 5000 | `导出结果超过 5000 行上限，请缩小时间范围或筛选条件` |
| 订单状态 | 只收 `0~6` | `非法订单状态：9` |
| 结算状态 | 只收 `0~2` | `非法结算状态：3` |
| 鉴权 | 仅 ADMIN | 401 |

## 数据

- 后端 1174 → **1190** 单测（`CsvDownloadTest` 4、`ExportServiceTest` 9、两个 Controller 各补导出用例），行覆盖 **85.67%** / 分支 **72.33%**
- 管理端 341 → **353**（31 文件）；H5 291 不变
- e2e 29 套 1875 → **1895 项**（第 8 套 `order_center_e2e.py` 45 → 55、第 26 套 `dashboard_e2e.py` 93 → 103，两段都含「未登录 401 / Content-Type / 附件名 / BOM / 表头逐列 / 行数与库内 SQL 对账 / 状态过滤逐行 / 参数校验」）
- schema 仍 **V34**（本版无 DDL，纯只读）；`/api/ping` 返回 `v0.49.0`

## 升级提示

- 无表结构变更，`./scripts/dev.sh rebuild app` 即可；管理端需 `rebuild web` 才能看到新菜单。
- 入口：管理端左侧「库存流水」之后的「数据导出」。
- 本版把 3 个 Controller 的私有 `download` 方法删掉了（改用 `CsvDownload`），行为与响应头一致，无需改动调用方。
