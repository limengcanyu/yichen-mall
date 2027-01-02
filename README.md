<div align="center">

# 易宸商城 · YiChen Mall

**易用的电商底座** —— 简易之易，众星之宸

[![CI](https://github.com/limengcanyu/yichen-mall/actions/workflows/ci.yml/badge.svg)](https://github.com/limengcanyu/yichen-mall/actions/workflows/ci.yml)
[![Docs](https://img.shields.io/badge/docs-在线文档-blueviolet.svg)](https://limengcanyu.github.io/yichen-mall/)
[![Tests](https://img.shields.io/badge/tests-2327%20passing-brightgreen.svg)](https://github.com/limengcanyu/yichen-mall/actions/workflows/ci.yml)
[![Coverage](https://img.shields.io/badge/coverage-87.0%25-yellowgreen.svg)](https://github.com/limengcanyu/yichen-mall/actions)
[![E2E](https://img.shields.io/badge/e2e-66%20suites-informational.svg)](scripts/ci-e2e.sh)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-17-orange.svg)](https://openjdk.org/projects/jdk/17/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5-brightgreen.svg)](https://spring.io/projects/spring-boot)
[![Release](https://img.shields.io/badge/release-v0.88.1-green.svg)](https://github.com/limengcanyu/yichen-mall/releases/tag/v0.88.1)

单店 B2C 起家 · 一套部署开多家店 · 模块化单体 · Apache-2.0

`Java 17` `Spring Boot 3.5` `MyBatis-Plus` `MySQL 8.4` `Redis 7` `RustFS / S3` `Vue 3 + TypeScript`

</div>

---

## 一眼看懂

| 买家 H5（Vant 4） | 管理后台（Element Plus） |
|:---:|:---:|
| ![买家 H5 首页](docs/screenshots/h5-home.png) | ![管理后台工作台](docs/screenshots/admin-dashboard.png) |

- **交易闭环**：分类 → 商品（SPU/SKU）→ 购物车 → 下单（成交价 − 满减 − 券 − 积分 + 运费五层算价）→ 支付 → 拆包裹发货 → 自动确认收货
- **售后闭环**：按明细分件申请「仅退款 / 退货退款 / 换货」，换货可换规格、可退差价、可补收差价；额度、库存、积分、券全程留痕
- [x] M75 资金日结快照与结账锁定：M74 之后资金账户六条腿齐了，但账一直是「活的」——**历史会自己变**（结过账以后来一笔跨期退款，上个月的期末就跟着变）、**账可以无限往回改**、而且**没有「我认了这一个月」的落点**。本版加一层账期语义：`V52` 建 `pms_account_close`（单号 `JS+yyyyMMdd+6位`、区间、`scope` 1 指定账户 2 全部账户、`status` 1 已结账 2 已反结账 + `reopen_reason`/`reopened_*`、备注）+ `pms_account_close_item`（逐账户快照 期初 / 流入 / 流出 / 期末 / 付款 / 回款 / 费用 / 转入 / 转出 / 天数），两表**不建带 `deleted` 的唯一键**；**结账不写第二套口径**——快照五数直接复用日记账逐日聚合（抽出 `rangeSummary(row, from, to)`，两者同源）；**锁定按日、唯一入口** `AccountLockGuard.lockedOn/requireOpen`，付款 / 费用 / 转账两侧四条写入口全部接同一判定；**锁账不阻断交易**——回款归户走 `PayAccountResolver` default 方法，落在已结账日期只 **skip + 告警**，钱留「未归户」；**快照永不回写**，结账后的跨期改动只体现为 `variance = 快照期末 − 实时期末`（KPI / 详情 / 日记账三处只提示）；**反结账只剥最后一期**（原因必填 ≤100、幂等、明细不删留痕、锚点链条保持连续）；5 端点 `GET/POST /api/admin/account-closes`、`GET /{id}`、`POST /{id}/reopen`、`GET /{id}/export`（15 列 CSV + BOM）；管理端新增独立页 `#/account-closes`（4 KPI + 差异黄条 + 筛选 + 9 列台账 + 4 段脚注）、600px 结账抽屉（默认上一个自然月 + 三条「结账会锁住什么」）、880px 批次详情抽屉（逐账户快照期末 vs 实时期末）；账户列表加「已结账至」、日记账逐日「已结账」小字与末日「快照 / 差异」列 + banner 三态；踩坑：**区间末日恰是已结账末日时快照被叠一次**（`rangeSummary` 期初段锚点日直接取快照期末并 `continue`，区间段一律实时累加）、**日记账差异 banner 的「实时」取了 `endBalance`**（结账后日初已切快照锚点，写成「44,520 − 44,520」还挂 +200.00，改 `实时 = 快照 − 差异`）、`scope=1` 文案由「单账户」改「指定账户」（`V52` 列注释故意不动，改注释会变更 Flyway checksum）；第 51 套 `scripts/account_close_e2e.py` **159 项**本地全绿；后端 1797→**1827** 单测（行覆盖 86.68% / 分支 74.33%）、管理端 720→**740**、H5 291、**51 套 3697 项**；v0.72.0 发布
- [x] M76 银行对账单与余额调节：M75 给了账内「这一期我认了」的落点，但那个数字没有任何外部对手方校验——日记账说期末 44,320、银行 App 说 44,500，只能去问银行。本版补上 ERP 里最标准的**银行存款余额调节表**：`V53` 建 `pms_bank_statement`（单号 `BD+yyyyMMdd+6位`、账户编码与名称快照、`period_from/period_to` 两端含、`line_count`、`statement_balance` 银行期末、`book_balance` 账面期末、`bank_only_net` / `book_only_net`、`status` 1 对账中 2 已定稿、定稿人与时间、备注）+ `pms_bank_statement_line`（`txn_date` / `direction` 1 收 2 支 / `amount` / `balance_after` / `counterparty` / `summary` / `bank_txn_no` / `match_source` 3 费用 5 采购付款 6 退款 / `match_ref_id` / `match_type` 1 自动 2 手工 / `matched_at` / `matched_by`），两表**不建带 `deleted` 的唯一键**（撞号由 `nextNo` 现查顺延）；**调节表三算式只有 `BankReconcile` 一份**（`调整后银行 = 银行期末 − 银有账无`、`调整后账面 = 账面期末 − 账有银无`、`variance = 调整后银行 − 调整后账面`，净额是带号的「收入 − 支出」、五个数全部现算不落冗余列）；**勾对只有 `BankMatchRules` 一份**（同账户 / 同方向 / 同金额 / 日期差 ≤3 天；自动只勾「候选恰好 1 条」，0 条或 ≥2 条留手工；`(account, source, refId)` 全局唯一，同一笔账内流水不能被两个批次各勾一次）；**CSV 逐行错误不抛异常**（走 `valid=false + errors[]` 让前端逐行标红，只有空文件 / >2MB / 账户不存在才报业务错误），12 类校验含 7 列表头、日期 ISO 或 `yyyy/MM/dd`、方向 1/2、金额 >0 且 ≤2 位小数不舍入、余额可空可为负、同文件 `bankTxnNo` 不重复、≤2000 行、区间 ≤366 天、错误 ≤20 条带「第 N 行」；**定稿是「认了这一期」不改余额**（要求带银行期末且差额 0，定稿后勾对 / 取消勾对全冻结，删除只允许「未定稿 + 零勾对」）；12 端点 `/api/admin/bank-statements`（preview / 建批 / 列表（区间按**重叠**语义）/ 详情（批次 + 逐行 + 调节表 + 账有银无段）/ auto-match / candidates / match / unmatch / settle / unsettle / DELETE / 13 列 CSV 导出带 BOM）；顺手修「必填 `@RequestParam` 缺失被兜成 HTTP 200 + `code 500 系统繁忙`」（`accountId` / `file` 改 `required=false` + 服务层文案）、已勾行的 `candidates` 直接返回空数组；管理端新增独立页 `#/bank-statements`（4 KPI + 两态 banner + 区间/账户/状态三段筛选 + 8 列台账 + 4 段脚注）、640px 导入抽屉（选账户 → 拖 CSV → 预览行数/区间/期末余额/错误与警告）、1120px 详情抽屉（批次头 + 4 动作 + 三态 banner + 7 格调节表卡片 + 银行流水表 + 「账有银无」段）；**「导入人 / 时间」并入批次号单元格第二行**（省 120px，否则 9 列超表体约 1015px 把操作列挤出）；踩坑：`@RequestParam` 必填缺失走 500、`selectFlows` 的 `limit` 是 `long` 单测要用 `anyLong()`、`BankStatementCsvTest` 两处把 `Parsed` 声明成 `String`、e2e 一开始把「两边都记了但没勾」当成不平（两个净额互相抵消、差额本就是 0）；第 52 套 `scripts/bank_statement_e2e.py` **90 项**本地全绿；后端 1827→**1882** 单测、管理端 740→**758**、H5 291、**52 套 3787 项**；schema 到 **V53**；v0.73.0 发布
- [x] M79 见票付款：M71 让钱能付、M77 让票能登，但两者互不相干——钱可以先付光、票可以永不到，台账也看不出「这张单开没开票、压了多少票」。本版只补**一条闸门 + 一处可见性**、**不新增单据**：`V56` 只给 `pms_supplier` 加 `pay_requires_invoice`（开关放**供应商主数据**而不是全局配置，见票付款是「这家能不能赊」的商务条件）；**付款上限 = `min(应付, 已开票) − 已付`**（票只开 200、应付 500 也只能付 200；多开票不放宽上限），算式只有 `PurchasePaymentService.invoiceCapOf` 一份、事务内二次复核同样校验；**票额只认有效票、按不含税 `invoice_amount` 汇总到到货单**，作废票不占额度、票是快照不回刷；票维度**全部派生不落列**（窗口五数 + GR/IR 六数与「最近一张有效票号」一次 `IN` 装配），发票四态 未开票 / 部分开票 / 已开满 / 金额待补；管理端台账新增「未开票」KPI（含「N 张未开满 · 超 30 天」）、「发票」列（标签 + 票号）与应付列下挂「已开 / 待开」，10 列重排到 1046px 一次装进表体；供应商页加「见票付款」列与抽屉开关，付款抽屉加见票黄条与「被票卡住」的红字上限；踩坑：`SUM(CASE …)` 映射 `int` 遇空集返回 NULL 让 `/payables/summary` 整页 500（补 `COALESCE`，第五次踩）、Mockito 连续 `thenReturn` 在 LENIENT 桩下失效、checkstyle `UnusedImports` 只在全量 verify 触发、rebuild web 后只改 hash 路由不重载 bundle；第 55 套 `scripts/pay_requires_invoice_e2e.py` **49 项**本地全绿；后端 1972→**1988** 单测、管理端 795→**797**、H5 306、**55 套 3979 项**；schema 到 **V56**；v0.76.0 发布
- [x] M80 票级付款核销：M79 只做到「付款上限受已开票约束」，但付款仍按**到货单**冲销——同一张到货单开两张票时说不清哪张票付清、发票台账也没有已付 / 未付。本版只加**一列 + 一个选票接口**、不新增表与单据：`V57` 给 `pms_payment_item` 加 `invoice_id`，明细行从「一行 = 一张到货单」变成「一行 = 一张票 × 一张到货单」；`invoiceId` 的必填 / 禁填跟着 M79 的供应商开关走，**历史付款一律不补、不猜归属**；**两层上限取小**（票级 `票额 − 该票对本单已付`、单级 `min(应付, 已开票) − 已付`），算式只有 `pairCapOf/invoiceCapOf` 一份、事务内二次复核同样按两层上限；**票对校验**必须是「本供应商 × 本到货单 × 本票」的有效开票明细（票不存在 / 没开在这张单上 / 同票同单重复 / 作废票各有独立文案）；**票的付款状态全部派生**（已付 / 未付 / 未付·部分付·已付清，作废票回未付且未付恒等于票额、`paid` 快照留审计），已付只认 `status=0`、撤销自动回落；新增 `GET /api/admin/purchase-invoices/payment-options` 选票清单（每行给票级剩余与两层取小的可付额），应付台账「发票」列加「N 张票未付清」小字；管理端付款抽屉改为**按票分组**（组头票额 / 本票已付 / 票级剩余，行内本行可付与金额上限、footer「N 张票」），发票台账加「已付 · 未付」与「付款」两列、详情金额卡 4→5 格与明细「本行已付 / 剩余」、付款记录展开行显示票号；踩坑：`PaymentItemRow` 扩字段但 `selectByPayment` 的 `@Select` 仍 4 列，撤销付款 500（record 位置映射，单测打桩没暴露、e2e 才炸，改 `LEFT JOIN pms_purchase_invoice`）、`/api/admin/payments` 返回的是 `paymentId` 不是 `id`、票对 `keyword` 匹配的是到货单号 `RR…`；第 55 套 `scripts/pay_requires_invoice_e2e.py` **49 → 80 项**本地全绿；后端 1988→**1994** 单测、管理端 797→**805**、H5 306、**55 套 4010 项**；schema 到 **V57**；v0.77.0 发布
- [x] M81 销项发票红冲：M78 把票开了出来，但代码里明确留着「已开票的申请不因后续退款回滚（红冲不在本期）」——订单退了一半钱、票面仍挂全额，台账合计虚高，也没有任何地方能记「这张票被冲掉多少」。本版补**一张红冲单表 + 两个端点 + 一套派生状态**，红冲只登记、**不改票面、不改票状态、不动订单与资金**：`V58` 建 `oms_order_invoice_red`（单号 `RC + yyyyMMdd + 6 位`、票面发票号快照、红字发票号、红冲日期、原因、操作人，两索引，按惯例不建带 `deleted` 的唯一键）；**额度算式只有 `redCapOf` 一份** = `max(min(票面, 退款合计) − 已红冲, 0)`，退款合计 = `refunded_amount + refunded_freight`（与开票「价税合计含运费」同口径，退款少于票面只能冲退掉的部分、票面小于退款时被票面封顶）；**红冲状态全部派生** `redStatus` 1 无需 / 2 待红冲 / 3 已红冲（未开票或未退款是「无需红冲」不是「待红冲 0 元」），SQL 侧 `countPendingRed` 用 `LEAST(...)` 镜像同一口径；前置只有「已开票 + 已退款」（待开票 / 已驳回 / 已撤销 / 未退款 / 余额为 0 各有独立文案），事务开头 `selectForUpdate` 锁票行防两人同时按同一余额各冲一次；金额 0 / 负 / 三位小数被 DTO 与服务层双重拦、超额文案 `可红冲 X 元，本次 Y 元`，红字票号 2~64、日期严格解析且不晚于今天、原因 2~100；新增 `POST /api/admin/order-invoices/{id}/red` 与 `GET /{id}/reds`；台账行带 `refundedTotal/redAmount/redRemain/redStatus`（退款合计与已红冲各一次 `IN` 批量装配，不给每行单查）、详情带 `reds`、KPI 5→7 项（待红冲笔数 + 区间已红冲金额）、导出 **12→14 列**；管理端台账加红冲 tag 列与「红冲」按钮、`OrderInvoiceRedDrawer`（560px，余额与上限先摆出来，前置不满足按钮禁用并给可读原因）、详情金额卡 4→6 格与「红冲记录」小表；H5 已开票卡加「已红冲 / 待红冲」两行；踩坑：`api.ts` 同名函数定义两遍（`TS2323`，还顺手把采购发票导出的 15 列注释改成 14）、H5 模板用了未定义的 `redAmount/redRemain` computed、老 fixture 缺新增必填字段、e2e 公共 `call()` 把 CSV 截到 200 字骗过导出断言（补 `call_text` 读全文）；第 56 套 `scripts/order_invoice_red_e2e.py` **60 项**本地全绿；后端 1994→**2015** 单测、管理端 805→**831**、H5 306、**56 套 4070 项**；schema 到 **V58**；v0.78.0 发布
- [x] M82 采购红字发票：M77 的进项发票只有「整票作废」一个出口——供应商把 500 开成 400 时系统里只能作废重登，税控里真实的「红字 100 + 蓝字 400」没有落点；更麻烦的是**额度不跟着降**：票被冲掉 100，可付上限（M79）还挂着 100、可开票额度（M77）也不恢复、区间已开票与 GR/IR 差额全按票面算。本版补**逐行红冲**：`V59` 给 `pms_purchase_invoice_item` 加 `red_amount`（行可红冲 = `invoice_amount − red_amount`，**额度占用的唯一计数列**，不按票头比例摊分——摊分会把「Σ 明细」与票头拆成两套数，而 M77/M79 的额度全锚在到货单维度，同 M59 的 `returned_qty`），并建 `pms_purchase_invoice_red`（单号 `PH + yyyyMMdd + 6 位`、发票号 / 供应商名 / 税率三项快照、红字票号、红冲日期、金额、税额、行数、原因、操作人）与 `pms_purchase_invoice_red_item`（逐 `invoiceItemId` + `receiptId` + `receiptNo` 快照）做审计；**一处改、六处生效**：`INVOICE_JOIN` 派生表改成 `SUM(invoice_amount - red_amount)`，于是可开票清单 / 待开票合计 / 票对票额 / 付款上限 / GR/IR 差额 / 台账小字同时按净额算，别处不再减第二次；**净额与状态全派生**（净不含税 = 票面 − Σ 已红冲、净税额 = 净额 × 原票税率 2 位 HALF_UP、`redStatus` 1 未冲 / 2 部分 / 3 全额、`overPaid = max(已付 − 净票额, 0)` 且**付款不因红冲回退**）；九类校验（只有有效票可冲、跨票行与重复行拒、行额 0 / 三位小数 / 超可冲额、头金额须等于明细合计、红字票号 2~64 且同供应商不重复、日期不晚于今天且不早于原票、原因 2~100），并发用 `addRedAmount` 条件 UPDATE （`red_amount + ? <= invoice_amount`）抢额度、0 行即「额度已被占用」整单回滚；新增 `POST /api/admin/purchase-invoices/{id}/red` 与 `GET /{id}/reds`；台账行带 `redAmount/netAmount/redStatus/overPaid`（一次 `IN` 批量装配）、详情带 `reds` 与整票 `redCap`、KPI 4→6 项（区间已红冲 / 区间净票额）、导出 **12→14 列**；管理端台账加「红冲」tag 列与「已冲」小字、详情抽屉 900→1040px 与 7 格金额、新增 `PurchaseInvoiceRedDrawer`（700px：三卡余额 + 逐行填「本次红冲额」留空即不冲 + 实时合计）；**踩坑**：`summary` 红冲汇总空集 NULL 会 NPE（逐列 `COALESCE` + 兜底）、抽屉 640px 塞不下 5 列（168+96×3+132=588）被迫加宽到 700、第 53 套导出断言写死 12 列要同步改 14、e2e 导出 `keyword` 是 LIKE 前缀把作废票 `FP{TAG}V` 也命中导致按序号取行取错（改按发票号定位）、测试多余 `eq` import 只有收口全量才被 checkstyle 拦；第 57 套 `scripts/purchase_invoice_red_e2e.py` **64 项**；后端 2015→**2036** 单测、管理端 831→**843**、**57 套 e2e**；schema 到 **V59**；v0.79.0 发布
- [x] M83 GR/IR 差额溯源：M77 给了「已入库未开票」一个总数、M82 之后净票额也对得上，但数字一旦看着不对就**查不下去**——是哪个供应商欠票、哪张到货单没开、开了多少、超没超、压了多久，只能把应付台账、发票台账、对账汇总三张表人工对一遍。本版只补**可下钻**：**纯读、零 DDL**（schema 停在 V59、不动任何写路径），把 GR/IR 拆成「五个金额 + 账龄四档 + 按供应商小计 + 逐到货单明细」，**口径全部沿用既有、不另起一套**——应付取 `PayableQueryMapper.RECEIPT_FROM` 的 `a.amount`（`Σ(合格+让步) × 成本价快照`、拒收不计、全拒收单剔除），净开票取 M82 改过的 `INVOICE_JOIN`（`SUM(invoice_amount − red_amount)`、只认 `status=1` 有效票）并同列给出 `Σ red_amount` 与有效票数；**净开票一律不截断到应付**，所以「票开多了」以**超开票**单列露出（`max(净开票 − 应付, 0)`）、不会被静默压回；**五个派生状态**（未开票 / 部分开票 / 已开满 / 超开票 / 金额待补）与 M61「空 ≠ 0」一致——缺价单金额写「—」且不进任何合计；账龄按到货日分 ≤30 / 31~60 / 61~90 / 90+ 四档（档位之和恒等于未开票合计、另给超 30 天），按供应商小计固定 `未开票 desc → 超开 desc → id asc`、**未指定供应商恒排最后**（`supplierId=0` 是约定过滤值、只看 `supplier_id IS NULL` 不读脏名字、合计行由各行 Java 累加故「合计 = 行求和」）；新增 `GET /api/admin/purchase-invoices/gr-ir`、`/gr-ir/rows`、`/gr-ir/export`（12 列 CSV + BOM），`MAX_ROWS=20000` 超限「到货单过多，请收窄区间或指定供应商」；管理端在应付台账「未开票」KPI 卡挂「差额溯源」入口，抽屉 1180px 三段式（筛选条 / 五金额卡 + 账龄条与图例 / 按供应商 6 列 + 逐到货单 10 列 + 对账式脚注），状态列 tag 后跟账龄天数（悬停看档位）；**踩坑**：`SupplierAcc` 取组内首行名字会被历史脏数据带跑（改为 `supplierId==null || name blank` 即「未指定供应商」）、10 列合计 1192px 撑出横向滚动（压到 1110 并把状态与账龄改同一行 + tooltip）、`el-table` slot 行是 `DefaultRow` 传 `Pick<...>` 会 TS2345、`supplierId/status` 用 truthy 判断会把 `0`（未指定 / 未开票）筛选吞掉、单测两处断言是我自己算错（`covered 780 / open 220`）、e2e 首跑三条废断言（「库存≥0」「流水>基线」）加固成只读三证与逐行账龄精确核算；第 58 套 `scripts/gr_ir_trace_e2e.py` **77 项**；后端 2036→**2065** 单测、管理端 843→**861**、**58 套 e2e**；schema 停在 **V59**；v0.80.0 发布，v0.80.1 补丁修掉支付单号同秒撞号（同秒多单撞 `uk_pay_no` 会让支付 500）与第 48 套 e2e 的时钟基准
- [x] M84 供应商预付与付款冲抵：付款此前只有「现金支出」一种形态——先打 1000 再慢慢收货、按季度预付享折扣，这笔钱在系统里没有落点，只能等账期到了再付一次；真付了预付款又想把「本该付的」冲掉，也只能撤销付款重登，账面现金与挂账两头都不对。本版补**预付单这一根新腿**，并把账户余额算式从六来源扩成**七来源**：`V60` 建 `pms_prepayment`（`PP` + `yyyyMMdd` + 6 位、供应商与付款账户双向名称快照、金额 / 预付日期 / 付款方式 / `used_amount` / `status` 1 有效 2 已用完 3 已作废 + 作废原因时间 / 备注 / 操作人）与 `pms_prepayment_apply`（预付 × 付款冲抵明细，审计用），`pms_payment` 加 `prepayment_id` / `prepaid_amount`、`pms_account_close_item` 加 `prepaid_amount`，两表**都不建带 `deleted` 的唯一键**；**余额 = 期初 + 回款净额 − Σ有效付款(`amount − prepaid_amount`) − Σ有效预付 − Σ有效费用 + Σ转入 − Σ转出**——**登记预付即扣钱、付款只扣现金部分**，冲抵**只搬挂账、不重复扣钱**（会计上那 1000 只出去过一次），落实在 `PaymentAccountMapper` 五个聚合 SQL（列表 / 汇总 / 详情 / 区间合计 / 流水）并新增 `PREPAID_JOIN`，流水侧 `AccountFlowRow` 新增 **`source=5` 预付支出**；**冲抵三层上限**同供应商 → ≤ 该预付单余额 → ≤ 本次付款总额，`prepaymentId` 与 `prepaidAmount` **同给同不给**、冲抵额恒 ≤ 本次付款额，付款返回体加 `prepaidAmount` / `cashAmount`；`used_amount` 条件累加，**用尽自动转「已用完」、撤销付款按 `releaseUsed` 退回并自动回「有效」**；**作废只允许 `used_amount = 0`**（已冲抵过的先撤付款，拒绝文案给路径）、原因必填 ≤100、重复作废幂等；7 端点 `/api/admin/prepayments`（`supplierId/status/from/to/keyword/pageNo/pageSize`、`/summary` 五数、`/options?supplierId` 只出有余额 ≤50 条、`/{id}` 带 `applies[]` 与付款是否已撤销、`POST`、`/{id}/void`、`/export` **11 列** CSV 带 BOM ≤20000 行）；结账明细与 CSV **15 → 16 列**（`prepaidAmount` 插在 `transferOut` 之后、`dayCount` 之前）且已结账期间的预付被拒；管理端新增 `#/prepayments`「预付账款」（5 KPI + 状态页签 + 四段筛选 + 9 列台账 + 导出）、720px 登记抽屉、880px 详情抽屉（预付信息 + 冲抵了哪些付款），M71 登记付款抽屉加整宽「用预付冲抵」区（下拉只列有余额的预付单 + 「可用 / 最多可抵」+ 红字校验），账户页与详情抽屉同改现金口径（余额副标「− 预付」、已付小字「现金口径」、流水筛选加「预付支出（5）」、脚注六来源 → 七来源）；**踩坑**：`PrepaymentQueryMapper` 三处 `LIST_FROM` 拼接缺空格（Java 文本块首换行被丢弃 → 拼出 `apply_countFROM`，jsqlparser 解析失败让列表/计数/导出全 500）、`/options` 的 `supplierId` 原声明必需导致缺参 500（改 `required = false` 由服务报「请先选择供应商」）、e2e 需按真实行为断言（list 是 `{page:{total,records}, totals}`、DTO 校验多为 HTTP 200 + `code 400`、导出须显式把 `date_from` 映射成 `from`）、到货额需造到能触发「冲抵额 ≤ 总额但 > 预付余额」；第 59 套 `scripts/prepayment_e2e.py` **91 项**全绿、第 51 套结账套改 16 列后 **159/159**；后端 2065 → **2099** 单测（`PrepaymentServiceTest` 34 例）、行 **88.9%** / 分支 **76.8%**、管理端 861 → **880**（58 文件）、H5 306、**59 套 e2e**；schema 到 **V60**；v0.81.0 发布，详见 `docs/设计_M84-供应商预付与付款冲抵.md`
- [x] M85 预付款退回：M84 给了预付单，但只有「冲抵」与「作废」两个出口——供应商把多打的钱退回来时没有落点；作废又要求 `used_amount = 0`，一旦「冲抵掉 300、退回剩余 700」就两头都走不通（作废是假装没付过，退回是真实发生后退回，语义不同）。本版补**退回这一根腿**：`V61` 建 `pms_prepayment_refund`（单号 `PR` + `yyyyMMdd` + 6 位、日期段是**登记当天**、退回日期允许回填过去；预付单号 / 供应商 / 收款账户名称快照、`status` 0 有效 1 已撤销 + 撤销原因、方式 1/2/3、备注），`pms_prepayment` 加 `refunded_amount`、`pms_account_close_item` 加 `prepaid_refund_amount`（**流入方向**）；**余额算式从七来源扩成八来源** `期初 + 回款净额 − Σ有效付款(amount − prepaid_amount) + Σ有效预付退回 − Σ有效预付 − Σ有效费用 + Σ转入 − Σ转出`，流水加 `source=7`「预付退回」；可退额度 `amount − used − refunded` **现算不落列**、`addRefunded` 条件 UPDATE 守上限，冲抵上限同步从 `amount` 收紧到 `amount − refunded`；状态机新增 **4 已退回**（全退才进，`markRefunded`）、`markUsedUp` 与 `reopen` 改按 `used + refunded` 判、新增 `reopenRefunded`（4→1）、作废收紧为 `used = 0 且 refunded = 0`；3 端点（登记退回 / 列退回 / 撤销退回），详情加 `refundedAmount/refundable/refundCount/refunds[]`、summary 六数、导出 **14 列**、结账 CSV **17 列**（`prepaidRefundAmount` 插在 `prepaidAmount` 后）；管理端预付台账 6 KPI + 五档页签 + 「冲抵 / 退回」合并列、详情抽屉六格金额 + 退回记录表 + 560px 登记抽屉、账户侧「+ 退回」与 source=7 流水筛选、八来源口径脚注；**顺手修掉两个真实缺陷**（账户余额在全退后虚增 1000 —— `PREPAID_JOIN` 漏 `status=4`；预付域 KPI 金额口径漏 `status=4`）；第 59 套 e2e **91 → 132 项**、第 51 套改 17 列后 **159/159**；schema 到 **V61**；v0.82.0 发布，详见 `docs/设计_M85-预付款退回.md`。
- [x] M86 售后超时自动关闭：M12 之后「4 待买家退货」一直没有时限——买家不寄回，商家只剩「拒绝」可用，但拒绝的语义是「不同意这次售后」，而事实是「同意了、货却没回来」，留痕混在一起；更硬的是**名额与额度被永久占住**：`RefundService.create` 的两条硬拦（同订单只允许一张进行中售后单、`refunded_amount` 额度占用）只有拒绝或撤销才释放，整单售后还会把订单永久停在「退款中(5)」，商家连重新发货都做不了。本版补超时关闭：`V62` 给 `oms_refund` 加 `close_reason` / `close_time`（可空、不加索引——扫描条件 `status = 4` 走既有 `idx_refund_status_id`），`RefundStatus` 加 **9 已超时关闭**；**口径只有一处** `support/ReturnTimeoutWindow`（`yichen.mall.after-sale.return-timeout-days:7`）：锚点 `audit_time`（兜底 `updated_at`，商家同意那刻起算）、`deadline = 锚点日期 + N 天`、**到期日当天仍可操作**（`overdueDays >= 1` 才关）、`scanCutoff = 今天 − N 天 00:00`、`<= 0` 关闭整个功能；`POST /api/admin/refunds/auto-close?dryRun=` **默认 dryRun=true 只读**，返回 `{dryRun, timeoutDays, scanned, closeable, closed, items[]}`（逐单带 `typeLabel / quantityTotal / amount / anchor / deadline / overdueDays / reason`，执行后再加 `result` SUCCESS / SKIPPED / FAILED），`RefundService.closeTimeout` 逐单独立事务：必须 4 → `transitClose` 条件 UPDATE 到 9（0 行即被人抢走）→ `releaseQuota` + `rollbackOrderIfRefunding`，**不退款、不退券、不返积分、不动库存**，`AfterSaleCloseService` 只做编排、`ReturnTimeoutTask` 每 60s 逐启用租户跑同一条路径；管理端售后页加第 9 张 KPI「已超时关闭」、页签「超时关闭」、页头「超时清理」680px 抽屉（三格「阈值 / 扫到待退货 / 可关闭」+ 四列表格 + 执行后「结果」列 + 页脚「关闭 N 单」），详情抽屉补关闭时间与橙色原因 + 「额度已释放，未退款、未动库存」；H5 状态 9 灰点文案、时间线停在「商家审核」之后、售后卡加关闭原因块且不显示「撤销」但仍可再次申请；**顺手修掉真实缺陷**：`selectInProgressByOrderId` 的 SQL 白名单 `IN (0,4,5,6)` 漏了 8（Java `inProgress()` 含待补款），换货单停在 8 时同订单还能再提一张售后；第 60 套 `scripts/after_sale_timeout_e2e.py` **52 项**全绿、售后四套回归 40/200/52/63 全通过；后端 **2133** 单测（trade 550）、管理端 880 → **888**、H5 306、**60 套 e2e**；schema 到 **V62**；v0.83.0 发布，详见 `docs/设计_M86-售后超时自动关闭.md`。
- [x] M87 售后退款归因：`oms_refund.reason_code` 从 M22 落库到今天，Java 侧一次都没被读过——管理端能看到的只有一张售后单自己的原因文本，看板只有一个整体 `refundRate`，经营上真正要问的三件事一直没答案：**为什么退**（各原因占多少件/多少笔/多少钱）、**哪个 SKU 退得凶**（按件数排、谁最常被退）、**哪个供应商的货退得多**。本版把它做成**一页纯读归因视图**：零建表零加列，`V63` 只补一条索引 `idx_refund_item_sku (tenant_id, sku_id)`。**计入状态只有一份** `RefundAnalysisService.STATUSES = 0/1/4/5/6/7/8`（2 已拒绝 / 3 已撤销 / 9 已超时关闭不计，售后没成立），SQL 里走 `<script>` + `<foreach>` 参数化、不许再手写一遍；**时间锚点** `COALESCE(apply_time, created_at)`，按「问题何时提出」归集，与看板按 `refund_time` 归集**不可直接对比**。**两套金额互不折算**：`refundAmount = Σ oms_refund.amount`（单头实退、换货恒 0）用于概览与原因分布，`skuAmount = Σ CASE WHEN refund_type = 3 THEN 0 ELSE item.amount END` 用于 SKU 排行与导出，`amountGap = skuAmount − refundAmount` 如实下发——实测 86 张售后单里 **27 张**两者不等（换货 22 张单头 0.00 / 明细 39.00，5 张走优惠或积分被 `goodsPayable` 收敛），任何互折都会产生第二套假账。**未分类在 SQL 层归一**：原因码为空**或字典已不存在**（现网留有 `E2E_RENAME_72762` / `E2E_RENAME_75028` 两个悬空码）一律归成未分类、恒排最后并计入合计，只在 Java 兜底会让悬空码与空码分成两行。端点 `GET /api/admin/refund-analysis/{summary,skus,export}`：概览 8 数 + 原因分布（按件数降序、占比 0.1% 合计 100），SKU 排行 `件数 desc → 商品金额 desc → sku_id asc`（件数是跨 1/2/3 型唯一可比指标，只按金额会把换货全沉底）、带主供应商快照与最常见原因（并列取小），`amountTotal` 是当天全量商品金额**不受 `keyword`/`limit` 影响**；导出 9 列 CSV（BOM + 「原因 × SKU」聚合行，超 20000 行拒绝）。管理端新页 `#/refund-analysis`：7/30/90 天与自定义区间 + 类型/原因/关键字筛选、5 张 KPI（未分类 warn 态）、商品金额与差额行、原因分布表（占比条）、SKU 排行表、四段口径页脚，`utils/refundAnalysis.ts` 14 纯函数 + 12 例单测。**顺手修掉边界**：`from`/`to` 由 Spring 必填改为 `required = false` 收 `String` 交服务层自解析，缺参从 HTTP 500「系统繁忙」变成 `code 1000 ·「日期格式不正确」`。第 61 套 `scripts/refund_analysis_e2e.py` **80 项**全绿（自建夹具商品 + 三张售后单：仅退款/退货退款/换货，覆盖六项增量、三恒等式、未分类置末、件数主排序、时间锚点前移 40 天落出窗口、导出聚行、参数边界与 401/403、清场回基线），**反向验证**：去掉换货归零后红 2 条、恢复后全绿；后端 **2155**、管理端 880→900、H5 306、**61 套 e2e**；schema 到 **V63**；v0.84.0 发布，详见 `docs/设计_M87-售后退款归因.md`。
- [x] M88 定时任务运行台账：项目里有四个 `@Scheduled` 任务（订单超时关单 / 自动确认收货 / 售后超时关闭 / 店铺到期停用），跑了多久、成功没成功、影响了几单、失败了能不能马上补一次——一直以来只有 `docker logs` 里的散行，出问题只能翻日志猜。本版把它做成**一张可读的运行台账**：`V64` 建两表，`sys_job_state` 每任务一行存最近快照与累计（`total_runs / failed_runs / consecutive_failures`），`sys_job_run` 只在「手动触发 / 失败 / 影响数 > 0」时写流水（空跑不写，否则四任务一天 4320 行噪音）；**关键陷阱：流水行数不能算成功率**（空跑成功不写流水），成功率只读 state 累计，页面与导出都按这个口径。`framework/job/` 抽出 `JobDefinition`/`JobScope`/`JobResult`/`JobRunner`/`JobRunRecorder` 一套编排：四个任务类只 `implements JobDefinition`、`@Scheduled` 方法体收成一行 `jobRunner.runScheduled(this)`；同实例 `ReentrantLock.tryLock` 防重入（不引 Quartz/XXL-Job/ShedLock、不做跨实例互斥，靠任务本体幂等）；失败不外抛、只记 `异常类简名: message`（截 500）；`last_status=1 运行中不落库`，崩溃表现为「未完成」黄标；耗时用 `System.nanoTime()` 差值；手动触发逐租户任务只跑当前店铺、全局 `TENANT_EXPIRE` 仅平台超管（`TenantContext.requirePlatformAdmin`，顺手把 `TenantService` 的同名判定也收口到这一处）；4 端点（summary / 列表 / `POST /{taskCode}/run` / 导出 10 列 CSV 带 BOM、超 20000 行拒绝）；管理端新页 `#/job-runs`（汇总条 + 四张任务卡 + 6 列流水表，884px 视口不出横滚）；**顺手修掉 `JobRunService.page()` 漏 `order by started_at desc, id desc`**（列表退化成插入序、同秒多条翻页会重复或漏行，补单测用 `ArgumentCaptor` 断言 SQL 片段）；第 62 套 `scripts/job_run_e2e.py` **90 项**（首跑 88/90，两处失败一为真缺陷、一为脚本自身未传 MEMBER token，修后全绿）；后端 **2188**（新增 33 例）、管理端 900→**915**、H5 306、**62 套 e2e**；schema 到 **V64**；v0.85.0 发布，详见 `docs/设计_M88-定时任务运行台账.md`。
- [x] M78 订单开票：M77 只解决进项（供应商开票给我们），买家侧「我要发票」完全不存在——没有入口、没有台账，客服每次都得重问抬头、税号、邮箱。本版补销项：`V55` 建单表 `oms_order_invoice`（订单 id + 单号 + 买家 id、抬头类型 1 个人 2 企业、抬头 ≤64、税号、邮箱、发票类型 1 电普 2 专票、金额、`status` 0 待开票 1 已开票 2 已驳回 3 已撤销、发票号 ≤64、发票链接 ≤512、开票人与时间、驳回原因 ≤100 与时间人、撤销时间、备注 ≤200），3 索引，**不建带 `deleted` 的唯一键**——「一张订单同时只允许一张有效申请」由服务现查；**可开票金额唯一算式** `可开 = max(实付 − 已退商品额 − 已退运费, 0)`（**含运费的价税合计口径**，与售后「可退商品额」不含运费是两个口径），申请时落金额快照、**开票时重算并与快照按分比对，不等即拒绝**（不悄悄改发票金额），已开票不因后续退款回滚（红冲不在本期）；状态机全走 `eq(status,0)` 条件更新（`0→1` 开票 / `0→2` 驳回 / `0→3` 买家撤销，2、3 终态可重新申请），不动订单状态、不动库存、不写 `pms_stock_log`、不碰积分与券；买家 4 端点（提交 / 看当前 / 我的开票历史 / 撤销）、管理端 6 端点（台账 / 汇总 / 详情 / 开票 / 驳回 / 12 列 CSV 带 BOM，超 5000 行拒绝）；管理端新增独立页 `#/order-invoices`「订单开票」（4 KPI + 状态页签 + 日期与关键词筛选 + 9 列台账 + 导出）、560px 开票抽屉（**申请金额与此刻可开金额双卡 + 金额漂移红 banner**）、760px 详情抽屉（四金额卡 + 申请 / 开票 / 驳回 / 撤销记录）；H5 订单详情新增发票卡（可开票金额 + 申请入口 / 已开票展示号、日期、类型、金额、邮箱、下载链接 / 已驳回文案 / 撤销），申请走底部弹层；踩坑：**`summary` 不带日期时区间计数恒为 0**（`created_at >= NULL` 恒假，真机上明明有单却显示 0，改默认「本月 1 日 ~ 今天」并补单测）、`issuedAt` 收 `String` 由服务层 STRICT 解析（`LocalDate` 绑非法值兜成 500、默认 SMART 会把 `2026-02-30` 解成 2-28）、`PageResult` 是 getter 风格；第 54 套 `scripts/order_invoice_e2e.py` **54 项**本地全绿；后端 1914→**1972** 单测、管理端 773→**795**、H5 291→**306**、**54 套 3930 项**；schema 到 **V55**；v0.75.0 发布
- [x] M77 采购发票登记与三单匹配：M61 知道「该付多少」、M71 知道「付了多少」、M76 知道「钱到没到」，但审计必问的两句没人答得上来——**已入库未开票（GR/IR）还有多少**、**这张到货单开的票与入库金额对得上吗**。本版给发票一个落点：`V54` 建 `pms_purchase_invoice`（发票号 ≤32、供应商 id + 名称快照、开票日不许未来、不含税金额 / 税率 / 税额 / 价税合计、件数、`status` 1 有效 2 已作废、开票人时间、作废原因与时间、备注）+ `pms_purchase_invoice_item`（到货单 id + 单号快照、本次开票额、排序），**两表都不建带 `deleted` 的唯一键**（同号报警与一单多次开票都由服务现查）；**发票是另一个维度**——不参与应付算式（应付仍是 M61 现算）、不改付款（M71 仍按到货单冲销）、不动库存、不写 `pms_stock_log`，「已入库未开票」由「入库 − 有效票已开」现算；**金额唯一算式**`不含税 = Σ 明细`（服务端重算）、`税额 = 不含税 × 税率 / 100`（2 位 HALF_UP）、`价税合计 = 两者之和`，税率只收 0 / 6 / 9 / 13；**待开票额度** `open = 入库金额 − 有效票已开`（容差默认 1 分），超开报「待开票 X 元，本次 Y 元」，**缺成本价的到货单不进清单、禁止开票**、**未指定供应商的到货单不许开**；**一单可分多次开**（明细只存本次开票额、不存入库金额快照，当时额度用 `openBefore` 现算回看、累计价差用 `diffAfter`）；**作废只置状态**（`1→2` 条件更新、幂等、额度自动释放、同号可重登）；**三单价差** = 累计开票 − 入库金额（欠开为负、超开为正）；7 端点 `/api/admin/purchase-invoices`（台账 / 汇总 / 可开票清单 / 详情 / 登记 / 作废 / 12 列 CSV 带 BOM、超 5000 行拒绝）；管理端新增独立页 `#/purchase-invoices`「采购发票」（4 KPI + 缺价 banner + 区间/供应商/状态/关键词四段筛选 + 9 列台账 + 分页 + 导出）、760px 登记抽屉（选供应商 → 可开票清单 → 逐行金额默认取满可改小 → 合计预告）、900px 详情抽屉（4 金额卡 + 6 列明细含开票前待开与累计价差）；踩坑：**只读聚合空集未兜底**（`SUM(CASE ...)` 映射基本类型、空集返 `NULL` 直接 500，与 M68 同一个坑，补 `COALESCE(..., 0)`）、补货单创建返回是 `{orderId, replenishNo, orders[]}` 不是 `{id}`、补货明细数量字段是 `suggestQty`、缺价必须「下单时就没成本价」（取快照）、checkstyle 对静态 import 同样报未使用；第 53 套 `scripts/purchase_invoice_e2e.py` **89 项**本地全绿；后端 1882→**1914** 单测、管理端 758→**773**、H5 291、**53 套 3876 项**；schema 到 **V54**；v0.74.0 发布
- [x] M74 账户间转账与资金调拨：M73 之后账户能收（回款归户）、能付（采购付款）、能记费用，但**自己的钱在自己账户之间搬**没有落点——提现到银行卡、从银行取现进备用金、支付宝余额转回基本户，以前只能「撤销后重登」或干脆不记，于是某个账户的余额永远差一截。本版补资金账户的**第五条腿**：`V51` 建 `pms_cash_transfer`（单号 `ZZ+yyyyMMdd+6位`、两侧账户 id + **名称快照**、金额 / 日期 / 经办人 / 备注、`status` 0 有效 1 已撤销 + `void_reason` / `voided_at`，4 条索引，**不建带 `deleted` 的唯一键**——撞号靠现查顺延）；**余额唯一算式扩成六来源** `余额 = 期初 + 回款净额 − 有效付款 − 有效费用 − 有效转出 + 有效转入`（`PaymentAccountMapper` 派生表加第四支 `UNION ALL` 两侧展开，`PaymentAccountRow` 17→**19 参**、`AccountFlowRow.SOURCE_TRANSFER=4`）；**一张单覆盖双边**，「Σ转入 = Σ转出」且**全店余额合计不变**是硬不变量（`Totals` 另下发 `windowTransferIn/windowTransferOut` 供账户页 KPI 与恒等式 banner 吃）；**撤销只改状态**（`0→1` 条件更新、原因必填 ≤100、重复撤销幂等且不改首次原因），不删行、不写反向流水、两侧余额自动回补；**不拦余额不足**（钱已转出是事实，负余额页面标红）、**日期不许未来**（不做预约转账）、**手续费另登费用单**（不跨域写）；4 端点 `GET/POST /api/admin/cash-transfers`、`GET /{id}`（带 `fromBalance/toBalance`）、`POST /{id}/void`（默认近 30 天、`pageSize` ≤100、`keyword` 匹配单号/经办人/备注/两账户名、区间 ≥366 天报错）；管理端新增独立页 `#/cash-transfers`（3 KPI + 恒等式绿/红 banner + 四维筛选 + 8 列台账 + 4 段脚注）与 560px 登记抽屉（**两侧账户下拉互斥** + 「搬完之后的余额」预览）；账户页余额列加小字「转入 X · 转出 Y」（不增列）、详情抽屉来源筛选加「账户调拨（4）」、区间合计加两支；踩坑：**停用账户状态值是 `2` 不是 `0`**（e2e 传 0 被 DTO 拦，反而真建出两单串红十几项）、**`token=None` 会被兜成管理员**（验未登录要传空串）、**流水行 `id` 是流水主键不是转账 ID**（用 `refNo` 匹配）、**`Detail` 的账户行字段名是 `account` 不是 `row`**、自建账户会抬高 `balanceTotal`（须另取基线）；第 50 套 `scripts/cash_transfer_e2e.py` **127 项**连跑三次全绿并反向证明会红；后端 1765→**1797** 单测、管理端 707→**720**、H5 291、**50 套 3538 项**；v0.71.0 发布
- [x] M73 资金日记账与收支对账：M72 的账户余额只有一个减项（`期初 − Σ采购付款`），订单回款落在 `oms_pay_record`（有渠道、没账户）、非采购支出（房租/水电/工资/物流/办公/营销）**根本没有表**，店主看到「招商银行基本户 49,700」时答不出「这个月卖货收到的 8 万去哪了」。本版把账户升级成**能当日记账用的现金日记账**：`V50` 给账户表加 `channel_code`、给 `oms_pay_record` 加 `account_id/account_name`、新建 `pms_expense`（费用单 `FX+yyyyMMdd+6位`）；**余额唯一算式扩成四来源** `余额 = 期初 + 回款净额 − 有效付款 − 有效费用`（三处聚合各自 `COALESCE(...,0)`），回款按**净额** `GREATEST(支付额 − 订单已退, 0)` 只算 `status=1` 按 `pay_time` 归集、**退款不单独成行**（代价是跨日退款会回溯历史日记账期末，所以日记账是「当前状态重算」不是冻结快照）；**一渠道一账户**（渠道留空=不接收回款，落「未归户回款」不计入任何账户余额）；归户用 SPI 解依赖方向（payment 定义 `PayAccountResolver`、server 实现，payment 侧 `ObjectProvider` + 自有 `PayRecordMapper.bindAccount` 条件更新，`PaymentModuleIsolationTest` 守门「payment 不 import replenish」）；费用科目内置 7 类、入口独立页 `#/expenses`、**撤销只改状态不删行**（`POST /{id}/void`，首版写成 PUT 真机 405）；`GET /{id}/journal` 给按日期初/流入/流出/期末 + 逐日表（`from` 早于期初日静默抬平、上限 366 天）、`GET /{id}/flows` 加 `source`（付款/回款/费用）；`PaymentAccountMapper` 重写成三支派生表常量共用，流水改 `SELECT * FROM (三支 UNION ALL) t`；管理端账户页 KPI 3→**6 张**、台账 9→**10 列**（新增收款渠道/已收/费用，列宽 1034→926、`.kpi-grid` 改 `auto-fit minmax(320px,1fr)`）、详情抽屉重写 1240px 两页签（流水 8 列 / 日记账逐日表 + 期末=余额红绿 banner）、新增费用页 3 KPI 9 列（1074→980）；踩坑：`Period.getDays()` 是**天数余数**不是总天数（两处改 `ChronoUnit.DAYS.between`）、**注解 SQL 的 `<` 转义分两种**（带 `<script>` 必须 `&lt;`、不带 `<script>` 必须裸 `<`，写错报 `Parameter index out of range`）；第 49 套 `scripts/cash_journal_e2e.py` **113 项**连跑两次全绿（`totals` 是区间全店口径、断言与基线做差）；后端 1722→**1765** 单测、管理端 675→**707**、H5 291、**49 套 3411 项**；v0.70.0 发布
- [x] M72 付款账户与资金流水：M71 能记「这单付了 300」，但答不出「这 300 从哪个账户出的、那个账户还剩多少」——付款单上只有 `1 银行转账 / 2 现金 / 3 其它` 的枚举，几百笔付下来账上全是「其它」。本版补**付款账户主数据**并让付款单可选挂账户：`V49` 建 `pms_payment_account`（编码 / 名称 / 类型 / 开户行 / 账号 / 期初余额 / 期初日期 / 启停 / 排序）+ `pms_payment` 加 `account_id` / `account_name` 快照 + 3 个种子账户；硬口径：**余额不落列、现算**（`期初 − Σ(该账户 status=0 的付款)`，撤销只置 `status`、余额自动回加，不写反向流水也不做负数红冲）、**不拦余额不足**（付款是已发生的财务事实，负余额页面标红照算）、**账户与 `method` 是两个维度**（历史枚举不清洗不删列，只在管理端做「选中账户 → 按类型默认带出方式」）、**编码建后不可改**（`AC{id:04d}` 先插后回写，手填转大写且不得占 `AC+数字` 号段）、**账户可选且历史单不回填**（回填假账户等于伪造资金去向）、**未归户金额必须露出来**（`shopPaidTotal` 全店已付累计 − `paidTotal` 账户已付合计 = 没归户的钱，余额合计不含它）、**停用只禁新付款**（历史付款、余额、流水照常统计，不提供删除）、**账号明文存、接口只回末四位**；6 端点 `GET /api/admin/payment-accounts`（行带已付 / 现算余额 / 笔数，一次聚合）+ `POST` / `PUT /{id}` / `PUT /{id}/status` + `GET /{id}`（近 10 笔流水含撤销）+ `GET /{id}/flows`（`[from, to+1)`、`from` 缺省期初日期）；管理端「资金账户」页（30/90/180 + 4 KPI + 未归户 banner + 9 列台账 + 页尾五段口径）与 560 / 1200 两个抽屉，M71 的登记付款抽屉接入账户下拉、付款记录加「账户」列，`utils/paymentAccount.ts` 28 例；踩坑：KPI 一开始答不出「多少付款没归户」（后来补 `shopPaidTotal`）、`el-select` 不接受 `null`（加 `ACCOUNT_ALL_STATUS = 0` 占位修 `vue-tsc` 泛型报错）、付款记录 9 列 1078px 溢出（收到 922px）、`@Select` 注解里写 XML 实体 `&gt;=` 导致线上 500（改裸 `>=`）、e2e 首跑 8 条红全是把参数类异常当 `code 1000`（实际 `PARAM_ERROR` 是 `400`）；后端 1691→**1722** 单测、管理端 647→**675**、H5 291、**48 套 3298 项**；v0.69.0 发布
- [x] M71 应付账期与付款计划：M60 管「对得上多少账」、M69 管「按时」、M70 管「质量」，本版补最后一环——这批入库的货**该什么时候付、已付多少、还欠多少、欠了多久**。`V48` 加两列（`pms_supplier.payment_days` 默认 30、`pms_replenish_receipt.payment_days` 到货快照）+ 两表（`pms_payment` / `pms_payment_item`）；硬口径：**一条应付 = 一张到货单**（分次到货各有账期起算日，合并会把晚到的货提前算逾期）、金额与 M61 同源（`Σ 入库件数 × 下单成本价快照`，拒收件不计，`RECEIPT_FROM` 一份派生表骨架被列表/计数/汇总/详情四语句共用）、**一行缺价即整单 `null`**（`4 金额待补`、禁止付款、不给部分和）、到期日 = `DATE(到货日) + COALESCE(快照账期, 30)`（`0 = 现结`，改供应商账期**不回刷**历史单）、**逾期 = 今天 > 到期日 且 未付 > 0**（等于当天不算）、状态现算 `0 未付 / 1 部分已付 / 2 已付清 / 4 金额待补`（`3` 留空）、已付只认有效付款单（撤销只置 `status`、明细保留、金额自动释放，不做负数红冲）、**summary 有窗口而台账不设窗口**（三个季度前到货一直没付的单必须看得见）、账龄 5 桶合计恒等于未付；6 端点 `GET /api/admin/payables/{summary,list,detail}` + `GET/POST /api/admin/payments` + `POST /payments/{id}/void`；付款是纯财务动作（不改库存、不写 `pms_stock_log`），并发靠「插完明细后回查 `paidOf`」兜底；管理端「应付与付款」页（30/90/180 + 4 KPI + 账龄构成条 + 供应商排行 + 筛选卡 + 9 列台账 + 页尾五段口径）与 1000 / 720 / 1000 三个抽屉，`utils/payable.ts` 32 例；踩坑：`PaymentService` bean 名与既有支付域撞名（10 个 `@SpringBootTest` 全红，改名 `PurchasePaymentService`）、台账 9 列 1240px / 付款记录 8 列 1078px / 供应商页 1170px 三处横向溢出（收到 984 / 930 / 934px）、撤销后父页漏接 `@changed="reload"` 不刷新、e2e 超额用例写 200.01（A1 应付 500 并不超额）竟真落库连带 6 条断言全红；后端 1655→**1691** 单测、管理端 615→**647**、H5 291、**47 套 3197 项**；v0.68.0 发布
- **会员运营**：等级按成长值现算、积分冻结→扣减→发放→退款回滚、每日签到、评价即得积分、积分兑券、RFM 九群分层（只读）
- **一套部署多店**：业务表 `tenant_id` 由 MyBatis-Plus 插件强制隔离，平台超管建店 + 一键初始化主数据 + 跨店运营看板，子店数据互不可见
- **批量作业**：商品/库存/改价 CSV 导入导出、售后批量审核、订单批量发货，都是「部分成功 + 逐行原因 + 可重试」
- **能对账的账**：店铺结算单靠看板同一套聚合、支付对账逐笔比渠道账单、供应商对账把到货 / 入库 / 拒收 / 已退 / 待退按月汇总并导出 CSV、库存盘点按账面快照与实盘的差异量调整库存、供应商交付绩效按约定到货日算准时率与超期天数、供应商质量分级把合格 / 让步 / 拒收三分与退货处理按固定阈值打成 A/B/C、应付账期按到货快照账期算到期日与逾期账龄并支持付款登记与撤销、付款账户按「钱从哪出」汇总现算余额与资金流水、账户间转账一笔记两边（全店余额合计恒不变）
- **可复现的质量**：2133 后端单测 + 1194 前端单测 + 60 套 e2e（JaCoCo 逐模块门槛行 ≥70% / 分支 ≥55% 全过），CI 三 job 并行

## 为什么叫「易宸商城」

- **商城（Mall）**：与 `yichen-erp`、`yichen-pay`、`yichen-mes` 一致，用业务后缀明确职责，仓库目录统一为 `yichen-mall`。
- **易**，《易经》三义：**简易**——开箱即用，Docker 一键部署；**变易**——模块边界清晰，业务灵活可扩展；**不易**——订单状态机与库存一致性，核心稳定可靠。
- **宸**，北辰之居，众星共之——北极星安居其位，众星环绕。愿每一位贡献者都是环绕易宸的星辰。

## 特性

**交易与商品**

- 库存三段式：下单锁定 / 支付扣减 / 取消回补，全部条件 UPDATE 防超卖；每次变动写 `pms_stock_log`（锁定 / 扣减 / 回补 / 盘点 / 退款回补 / 换货回补 / 补发扣减）
- 订单状态机：显式枚举流转校验 + 条件更新抢流转权，超时订单自动关闭，发货满 N 天自动确认收货
- 金额链路唯一实现：`pay = 商品额（成交价）− 满减 − 券 − 积分 + 运费`；满减与包邮门槛按成交额、券门槛按原始商品额，售后额度 `goodsPayable = pay − 运费`
- 搜索与筛选：关键词同时匹配名称与副标题；价格区间与价格排序统一按「该 SPU 最低 SKU 价」，排序带 `id DESC` 兜底保证翻页稳定
- 商品编码：`SP000123` / `SP000123-0001` 自动生成后不可改，手填编码不得占用自动号段；批量导入导出的行锚点就建在编码上

**售后（M11 ~ M18、M38、M45）**

- 按订单明细分件申请，金额服务端按「单价 × 件数」重算；同单同时只允许一张进行中售后单
- 仅退款：同意即退款；退货退款：`待买家退货 → 待商家收货 → 已退款`，收货才退款并回补库存；换货：`收货回补原 SKU → 补发扣减目标 SKU`，金额恒 0
- 换规格：同 SPU 同价可换尺码/颜色，异价自动走「退差价」或「买家先补差价」
- 售后期限以确认收货时间为锚点（默认 15 天，可配），超期后端拒绝且 H5 隐藏入口
- 退货物流轨迹懒同步（10 分钟节流、`INSERT IGNORE` 幂等），管理端可强制刷新
- 批量审核：同意 / 拒绝 / 收货三个动作各自「部分成功」，逐单独立事务与结果码

**营销与会员（M22、M29 ~ M35）**

- 优惠券：满减与折扣两种、每人每模板 1 张、领取固化到期、未使用懒过期；整单退款才退券
- 阶梯满减：店铺级 1~5 档、无需领取、一单只命中一条活动的一档（多档不累加），与券「先活动后券」叠加
- 限时折扣：单品促销价，成交价取「促销价与原价更低者」，原价划线 + 倒计时 + 已省；与满减、券三层叠加
- 运费与包邮：单条规则（门槛 + 基础运费），算法只在服务端一处；结算页四行金额由 `POST /api/orders/estimate` 试算
- 会员等级：4 档现算（不改历史单），积分倍率随等级；100 积分抵 1 元，抵扣有上限、实付恒 ≥ 0.01
- 签到与评价奖励：连签周期额外奖励、只加积分不加成长值；评价即得积分（带图额外，不看星级），规则后台一处可改

**多店铺与运营（M26、M27、M39 ~ M43、M55）**

- 租户隔离五条硬契约 + 4 条静态门禁测试（禁手写租户条件、禁绕过插件、建表必须带 `tenant_id`）
- 买家 H5 可选店（令牌 `tid` 优先，防跨店越权），购物车按店隔离，会员切店弹确认登出
- 店铺生命周期：到期即停用（判定下沉目录服务、缓存事实不缓存结论），续期起算 `max(now, 原到期)`
- 运营看板：区间 KPI / 环比 / 趋势 / 热销 / 低库存 / 6 类待办；跨店看板逐店复用同一套聚合，不写跨店 SQL
- 评价运营：口碑汇总、6 维筛选、待回复直达；售后原因字典化并统计原因分布
- 库存预警与补货：每个 SKU 一条规则（安全库存 / 覆盖天数 / 起订量），按「窗口内已付款件数 ÷ 天数」算日均、目标水位 = 日均×覆盖 + 安全库存，缺口按起订量向上取整；补货单只是意向单，全程不改库存

**工程与质量**

- 一键部署：`./scripts/dev.sh start` 起六服务全栈（含 S3 兼容对象存储），Flyway 启动即迁移，改表不用清库
- 可观测：Actuator 走独立管理端口 8091（不对外发布），业务端口 `/actuator` 一律 404；全部接口带 OpenAPI 注解（`@Tag` / `@Operation` / `@Schema`），Swagger UI 在线可调试
- 质量门禁：`mvn verify` 带 JaCoCo `check`（逐模块行 ≥70% / 分支 ≥55%，不达标构建直接失败）
- 守门测试：状态流转只走条件更新、批量层不碰 Mapper、租户条件不手写……改错直接红

## 界面预览

**管理后台**（工作台 / 商品管理 / 订单管理）

| 工作台 | 商品管理 |
|:---:|:---:|
| ![工作台](docs/screenshots/admin-dashboard.png) | ![商品管理](docs/screenshots/admin-products.png) |

订单管理（含批量发货入口）

![订单管理](docs/screenshots/admin-orders.png)

**售后与营销**

| 售后与退款（原因分布 + 8 状态页签） | 满减活动 |
|:---:|:---:|
| ![售后与退款](docs/screenshots/admin-refunds.png) | ![满减活动](docs/screenshots/admin-promotions.png) |

| 限时折扣 | 会员（含签到规则卡） |
|:---:|:---:|
| ![限时折扣](docs/screenshots/admin-flash-sales.png) | ![会员](docs/screenshots/admin-members.png) |

**多店铺**

| 店铺管理 | 店铺运营（跨店排行） |
|:---:|:---:|
| ![店铺管理](docs/screenshots/admin-tenants.png) | ![店铺运营](docs/screenshots/admin-shops.png) |

**买家前台 H5**（首页 / 商品详情 / 每日签到 / 我的积分 / 我的）

| 首页 | 商品详情 |
|:---:|:---:|
| ![H5 首页](docs/screenshots/h5-home.png) | ![商品详情](docs/screenshots/h5-product.png) |

| 我的订单（商品明细 + 倒计时） | 每日签到 |
|:---:|:---:|
| ![我的订单](docs/screenshots/h5-orders.png) | ![每日签到](docs/screenshots/h5-sign-in.png) |

| 我的积分 | 我的 |
|:---:|:---:|
| ![我的积分](docs/screenshots/h5-points.png) | ![我的](docs/screenshots/h5-mine.png) |

**交互式 API 文档**（Swagger UI，按管理端/买家端分组，可在线调试）

![Swagger UI](docs/screenshots/api-swagger.png)

## 快速开始

```bash
git clone https://github.com/limengcanyu/yichen-mall.git
cd yichen-mall
./scripts/dev.sh start     # 构建并启动全套服务（首次约 3~8 分钟）
```

启动后访问：

- **买家前台 H5**：http://localhost:8083 （移动端商城，桌面浏览器自动居中手机框，免注册直接逛）
- **管理后台**：http://localhost:8082 （初始账号 `admin / yichen123`，登录后右上角头像菜单可改密码，生产必须改）
- **后端 API**：http://localhost:8081 （探活 `GET /api/ping`，Swagger UI `http://localhost:8081/swagger-ui.html`）

📖 **在线文档**：https://limengcanyu.github.io/yichen-mall/ （快速开始 / 部署 / 架构 / FAQ）

### 启动与停止

项目只有一套启停方式——Docker Compose，`scripts/dev.sh` 是它的薄封装：

```bash
./scripts/dev.sh start        # 构建并启动全部服务（docker compose up -d --build）
./scripts/dev.sh status       # 容器状态 + 各端口探活
./scripts/dev.sh logs app     # 跟随后端日志（web / app-ui / mysql / redis / s3 同理）
./scripts/dev.sh rebuild app  # 改完后端代码后重建镜像并重启该服务
./scripts/dev.sh stop         # 停止容器，数据保留；再 start 秒级恢复
./scripts/dev.sh down         # 移除容器与网络，数据卷保留
./scripts/dev.sh demo         # 复位商品种子（分类/商品/SKU/轮播/评价/券）
./scripts/demo-seed.sh        # 演示态一键播种：再补会员/地址/订单/售后/评价/券/收藏/签到/子店
./scripts/dev.sh clean        # 只删数据卷，不启动（清空数据，需输入 yes 确认）
./scripts/dev.sh reset        # 清空数据卷并重新初始化（数据库彻底重来，会丢数据）
```

> 表结构由 **Flyway** 在应用启动时自动迁移（`yichen-mall-server/src/main/resources/db/migration/`）。
> 改表只需新增 `V3x__xxx.sql` 再 `./scripts/dev.sh rebuild app`，**不需要清库**。
> `reset` / `demo` 导入的演示商品要等应用重启才补上商品编码（`SP000123`），必要时 `docker compose restart app` 触发一次（`demo-seed.sh` 已内置）。
> `demo-seed.sh` 走真实接口造数（下单/支付/发货/收货/售后审核都由状态机推进），按订单状态**幂等补齐**，重复执行不会把订单越堆越多；`demo` 只灌商品种子，不造业务数据。

统一端口：买家前台 8083 / 管理后台 8082 / API 8081 / MySQL 13306 / Redis 16380 / S3 9000（控制台 9001）。

## 性能表现

单实例、MySQL 同机的实测基线（Intel i9-9880H / 16 核 / 32 GB，50 VU，数据集 5000 SPU + 15000 SKU）：

| 场景 | 吞吐 | P95 | 说明 |
|------|-----|-----|------|
| 分类树 `GET /api/mall/categories` | 11927 次/秒 | 6.9 ms | 60 秒分类缓存（v0.43.0）+ 内存建树 |
| 商品列表 `GET /api/mall/spus?sort=sales` | 1948 次/秒 | 38.1 ms | 最低价子查询 + 30 秒计数缓存（v0.41.0）+ 30 秒活动缓存（v0.42.0） |
| 商品详情 `GET /api/mall/spus/{id}` | 2519 次/秒 | 32.3 ms | SPU 主键 + SKU 按 `spu_id` 批量取 + 30 秒活动缓存（v0.42.0） |
| 下单链路（会话 → 加购 → 下单 → 查单） | 173.7 单/秒 | 173.6 ms | 零 5xx，库存不足是合法业务返回 |

口径提醒：压测端与被测端同机、CPU 饱和，数字用于横向对比与量级判断，不是生产容量承诺。
本次复测（2026-12-24，v0.40.0）宿主机上还有其它项目容器并行，分类树与详情这两个短请求比 2026-12-22 那轮低 20%~28%——同代码同数据集重跑一轮就浮动 19%，列表与下单与上轮持平（±1.5%），归因边界见基线文档第 4 节。
**列表的 885 → 1269 次/秒（+43.3%）来自 v0.41.0 的 M48-1**：分页 `COUNT(*)` 从「每次请求都算」改成「同一筛选条件 30 秒本地缓存」并让计数与排序解耦，那条累计 1093 秒的头号慢 SQL 降到 0.27 秒、MySQL CPU 峰值 690% → 424%（见基线文档 §7）。
**列表再 1269 → 1948（+53.5%）、详情 1522 → 2519（+65.5%）来自 v0.42.0 的 M48-2**：促销价取价链路上每次请求一次的 `mkt_flash_sale` 查询改成「启用活动集合 30 秒本地缓存 + 时间窗内存判定」，该 SQL 从 22.9 万次 / 119 秒降到 49 次 / 0.023 秒，价格口径一位未变（见基线文档 §8）。

**分类树 3642 → 11927 次/秒（+227.5%）来自 v0.43.0 的 M48-3**：`pms_category` 从「每请求一次全表」改成「当前租户全部分类 60 秒本地缓存 + 买家树内存过滤 + 写路径主动失效」，该 SQL 从 65.8 万次 / 302 秒降到 50 次 / 0.026 秒，MySQL CPU 峰值只剩 36.9%（见基线文档 §9）。

**v0.45.0 的 M48-4** 不改取价与计数口径，只把三个缓存收敛成一份 `LocalTtlCache` 并加上同 key single-flight：TTL 到期瞬间 50 个并发原本各查一次库（上表里那「50 / 49 / 50 次」就是 VU 数），现在每窗口只查 1 次——50 线程压 75 秒打到 12.7 万次请求，`pms_category` 只查了 2 次（见基线文档 §10）。它对均值影响很小，省的是**每次到期放给 MySQL 的那一波尖刺**。
完整数据、EXPLAIN 证据与已知限制见 `docs/性能基线_2026-12-24.md`（上一版 `docs/性能基线_2026-12-22.md` 保留作对比），复现用 `bash scripts/load/run.sh`（支持 `--only list` 单场景验收）。

## 模块结构

| 模块 | 说明 |
|------|------|
| yichen-mall-common | 通用工具、统一响应 `R<T>` / 异常体系 |
| yichen-mall-framework | 技术组件封装（安全、缓存、多租户隔离） |
| yichen-mall-system | 管理端用户、角色、权限、字典 |
| yichen-mall-member | 买家会员、等级积分、签到、地址簿 |
| yichen-mall-product | 商品、分类、品牌、SKU、限时折扣、收藏足迹 |
| yichen-mall-trade | 购物车、订单状态机、库存、售后、优惠券、满减、运费 |
| yichen-mall-payment | 支付抽象层与渠道实现（mock 已实现，微信/支付宝占位） |
| yichen-mall-comment | 商品评价：提交、审核、回复、评分汇总、评价奖励 |
| yichen-mall-server | 启动、聚合、看板与租户管理 |
| yichen-mall-admin-ui | 管理后台前端（Vue 3 + TS + Element Plus） |
| yichen-mall-app-ui | 买家前台 H5（Vue 3 + TS + Vant 4） |

## 文档

**在线文档站**：https://limengcanyu.github.io/yichen-mall/

**指南**

- [快速开始](docs-site/guide/quick-start.md)：环境准备、本地开发、功能回归
- [演示导览](https://limengcanyu.github.io/yichen-mall/guide/demo.html)：20 分钟走完下单 → 售后 → 批量发货 → 商品批量 → 多店铺
- [部署指南](docs-site/guide/deployment.md)：Docker Compose 与生产注意事项
- [架构说明](docs-site/guide/architecture.md)：模块依赖、订单状态机、库存模型、支付设计
- [常见问题](docs-site/guide/faq.md)

**项目资料**

- [规划与路线图](https://limengcanyu.github.io/yichen-mall/guide/plan.html)：立项定位、技术选型、里程碑与暂缓事项
- [接口清单](https://limengcanyu.github.io/yichen-mall/guide/api.html)：分组速查 + Swagger 入口
- [版本说明](https://limengcanyu.github.io/yichen-mall/guide/releases.html)：逐版发布说明与升级步骤
- [全量体检报告](https://limengcanyu.github.io/yichen-mall/guide/audit.html)：质量体检结论与修复记录

OpenAPI JSON 在 `http://localhost:8081/v3/api-docs`；生产部署请设 `SWAGGER_ENABLED=false` 关闭文档。

## 路线图（Roadmap）

早期（M0 ~ M17）按依赖顺序逐层落地，M18 之后按业务域成组推进，每个里程碑都以「设计文档 → 后端 → 前端 → e2e → 版本收口」交付。

- [x] M0 工程骨架：多模块 + 统一响应/异常 + CI
- [x] M1 用户与商品域：JWT 鉴权 + 分类树 + SPU/SKU 管理
- [x] M2 交易域：购物车（Redis）/ 订单状态机 / 库存锁定-扣减-回补 / 超时关闭
- [x] M3 支付：支付单 + 渠道策略抽象（模拟支付闭环，微信/支付宝占位）
- [x] M4 联调部署：管理后台 + Docker Compose 一键部署
- [x] M5 开源发布：文档站 + 社区配套 + v0.1.0
- [x] M6 买家前台：H5 商城 + 游客免注册购物 + 三角色隔离
- [x] M7 会员体系：手机号注册登录 + 游客资产迁移 + 地址簿
- [x] M8 评价与对象存储：订单完成后评价、评分汇总、审核/回复、S3 图片上传
- [x] M9 体验与运营：库存流水 / 库存预校验 / 首页运营位 / 热销推荐（v0.3.0）
- [x] M10 性能与容量基线：隔离压测环境 + k6 四场景 + 索引优化（v0.4.0）
- [x] M11 售后与退款最小闭环：整单退款申请/撤销、运营审核、库存回补（v0.4.0）
- [x] M12 售后 v2：单品/多品退款、退货物流与确认收货、额度与库存流水（v0.5.0）
- [x] M13 售后期限：确认收货时间落库、15 天申请窗口、超期拦截（v0.6.0）
- [x] M14 自动确认收货：发货时间落库、发货满 10 天自动完成（v0.7.0）
- [x] M15 换货：寄回 → 收货回补 → 补发扣减，金额恒 0、不改订单状态（v0.8.0）
- [x] M16 换规格：收货回补原 SKU、补发扣减目标 SKU（v0.9.0）
- [x] M17 换规格退差价：目标更便宜时补发完成自动原路退回，`{refundNo}D` 幂等（v0.10.0）
- [x] M18 ~ M28：换规格补收差价、订单发货物流、拆包裹发货、搜索筛选、优惠券、订单中心增强、收藏足迹、物流轨迹、运营看板、评价运营、售后原因字典（v0.11.0 ~ v0.21.0）
- [x] M29 运费与包邮规则：单条规则按商品额判定、结算试算与四行金额、运费不占售后额度（v0.22.0）
- [x] M30 阶梯满减：店铺级 1~5 档、无需领取、一单只命中一条活动的一档、与券「先活动后券」（v0.23.0）
- [x] M31 限时折扣：单品促销价、成交价取低者、原价划线 + 倒计时、与满减及券三层叠加（v0.24.0）
- [x] M32 会员等级与积分：成长值自动升档、等级倍率发积分、下单积分抵现与退款回滚（v0.25.0）
- [x] M33 评价激励：评价即得积分（带图额外、不看星级）、规则后台一处可改与启停（v0.26.0）
- [x] M34 会员签到：每日签到与连签进度、第 N 天周期额外奖励、只加积分不加成长值（v0.27.0）
- [x] M35 积分兑券：兑换「先校验 → 发券 → 扣分」同事务、只扣可用积分、与领券中心共享每人每券 1 张（v0.28.0）
- [x] M36 性能与依赖收口：Vant 按需引入（首屏 CSS −60.6% / JS −49.1%）、gzip 与强缓存（H5 首屏裸传 −81%）、依赖全量升级（v0.29.0）
- [x] M37 测试覆盖率补齐：后端单测 623 → 818、整体行覆盖 75.9% → 86.6%，并把覆盖率门槛写进 `mvn verify`（v0.30.0）
- [x] M38 退货物流跟踪：退货寄出后可查轨迹、懒同步 + 节流、终态取商家确认收货（v0.31.0）
- [x] M39 多租户底座：一套部署开多家店（`sys_tenant` + JWT `tid` + 服务按上下文取租户）、建店/初始化/启停/到期（v0.32.0）
- [x] M40 H5 多店铺入口：买家选店、`X-Tenant-Code`（令牌 `tid` 优先）、购物车按店隔离、停用兜底（v0.33.0）
- [x] M41 平台超管跨店运营看板：一个接口 + 逐店复用单店聚合、汇总比率按汇总值重算（v0.34.0）
- [x] M42 店铺生命周期治理：到期即停用（缓存事实不缓存结论）、续期起算 `max(now, 原到期)`、临期筛选与看板卡（v0.35.0）
- [x] M43 店铺数据隔离审计：五条硬契约 + 4 条静态门禁测试，用 MySQL general log 实测确认插件改写范围（v0.36.0）
- [x] M44 商品批量维护：`spu_no` / `sku_no` 可读编码（先插后回写、建后不可改）、CSV 导入导出（任一行有错整批回滚）、库存批量调整（v0.37.0）
- [x] M45 售后批量处理：同意 / 拒绝 / 收货三个动作部分成功、六类副作用只在 `RefundService` 一份、管理端勾选批量（v0.38.0）
- [x] M46 订单批量发货：CSV 三列（订单号/承运商/运单号）、预览只校验不落库、执行逐单部分成功、只做整单发完（v0.39.0）
- [x] M47-0 订单列表商品明细：列表下发前 3 行商品快照与件数、H5 订单卡片带缩略图、不改表结构（v0.40.0）
- [x] M47-1 管理端订单列表明细：与买家列表共用一份明细装饰、包裹件数优先复用 `itemCount`（v0.44.0）
- [x] M48-1 列表计数缓存：同一筛选条件 30 秒本地缓存、计数与排序解耦、`total` 兜底不下于已返回序号（v0.41.0）
- [x] M48-2 促销价读缓存：缓存「启用活动集合」、时间窗用请求时刻现算，列表 1948 / 详情 2519 次/秒（v0.42.0）
- [x] M48-3 分类树读缓存：全租户分类 60 秒缓存 + 买家树内存过滤 + 写路径失效，分类树 3642 → 11927 次/秒（v0.43.0）
- [x] M48-4 缓存统一与防击穿：一份 `LocalTtlCache` + per-key 锁，到期时查库次数从「等于并发数」降到「等于窗口数」（v0.45.0）
- [x] M49 商品相册与图文详情：新建 `pms_spu_image`、管理端加图/排序/删图、H5 轮播与竖排长图、老商品回退主图（v0.46.0）
- [x] M50 SKU 批量改价：CSV 两列 `skuNo,price`、预览逐行当前→目标价、超两位小数直接拒绝、涨/降/未变分开计数（v0.47.0）
- [x] M51 店铺结算对账：按区间把已付款订单与已完成退款聚成快照单、生成后只能确认/作废、净 GMV 与看板同一套聚合（v0.48.0）
- [x] M52 数据导出中心：下载通道收敛到 `CsvDownload`、订单流水 17 列与结算单 15 列按筛选条件导 CSV（带 BOM）、超 5000 行直接拒绝（v0.49.0）
- [x] M53 订单明细导出：一行一条商品明细 19 列、同一单明细相邻、退款件数只算已完成售后、skuNo 取主数据 / skuName 取快照（v0.50.0）
- [x] M54 支付对账中心：按渠道 + 账期把渠道账单与库内成功支付单逐笔比对、三类差异（渠道独有 / 库内独有 / 金额不符）带符号差额、CSV 导入账单、差异导出 11 列，只标差异不回写支付单（v0.51.0）
- [x] M55 库存预警与补货建议：每个 SKU 一条规则（安全库存 / 覆盖天数 / 起订量），按最近 N 天真实销量算建议量、按起订量取整，一键生成补货单；补货单不改库存，同 SKU 只允许一张待下单（v0.52.0）
- [x] M56 采购到货回填：补货单标记已下单后按明细行登记到件数，每次登记真实增加库存并写「采购入库」流水，支持部分到货（1 → 3）与全部到齐（→ 4）；超收整单拒绝、错数走批量调库存（v0.53.0）
- [x] M57 供应商主数据与补货拆单：一家供应商一行、SKU 挂一个主供应商（三态赋值：缺省不动 / 0 清空 / 正数设置），生成补货单按供应商自动拆成多张并给 `splitHint`，未指定供应商单独成单；供应商只启停不删除，停用不阻断补货（v0.54.0）
- [x] M58 采购到货质检与让步接收：按 SKU 开关需检，需检时一次登记填「合格 / 让步 / 拒收」三个数，和必须等于实到；入库只加合格 + 让步，拒收只留痕不写流水，全拒收的单照样能进「已到货」；四种结论（全合格 / 含让步 / 部分拒收 / 全拒收）现算不落库（v0.55.0）
- [x] M59 采购退货（拒收件退供应商）：退货额度锚在到货明细行（可退 = 拒收 − 已退），从补货单详情挑拒收行建单、件数可少于可退，建单占额度、取消释放额度，确认已退或取消；退货是纯单据流——不动库存、不写库存流水、不改补货单状态（拒收件从未入库）（v0.56.0）
- [x] M60 供应商对账（拒收/退货口径汇总 + 月结导出）：零建表零加列，按到货时间把某区间内每个供应商的到货 / 入库 / 拒收 / 已退 / 待退一次算清（已退含已建单未确认的占用，所以「已退 + 待退 = 拒收」恒成立）；「未指定供应商」单独成行计入合计、恒定排最后；汇总表可下钻到明细、导出 12 列 CSV（超 20000 行直接拒绝），5 张 KPI 直观看拒收率（v0.57.0）
- [x] M61 采购价与应付金额：给 SKU 补成本价（可空 = 未维护），补货单生成时把价快照进明细，于是预览 / 补货单 / 到货 / 对账 / 导出都有金额——采购金额 = 件数 × 快照价，到货拆入库金额（只算合格 + 让步）与拒收金额，**应付金额 = 入库金额**；**空 ≠ 0**（缺价行金额为 null、页面 `—`、CSV 空串，一行缺价则单头算不全 + `missingCostCount`），改 SKU 价不回刷历史单；对账 KPI 5→6 张（新增入库金额）、导出 12→15 列（v0.58.0）
- [x] M62 库存盘点单：仓库实际有多少不再只靠人记——建单时把每行 SKU 的账面数**快照**下来，人填实盘，审核通过后按**差异量 DELTA** 调整库存（不是 SET 到实盘，盘点点差不会被吞），`diff=0` 的行不写流水，盘亏超出可用库存整单拒绝；三种范围（全量 / 按分类 / 手工选）、四态状态机与幂等、7 列 CSV 导出；管理端「库存盘点」页 + 1200px 详情抽屉行内填数（v0.59.0）
- [x] M63 盘点差异趋势与商品差异排行：**纯读 · 零建表**（只补一条 `(tenant_id, status, finished_at)` 索引）——三份视图与 `summary` 同一字面，只算「已完成」单、差异现算：月度趋势（点集恒为 `months` 个、没盘过的月补零）、按 SKU 的盘亏/盘盈排行（`times` 含零差异行、`lastDiff` 取最近一次）、单 SKU 差异历史（倒序）；管理端「差异分析」抽屉 1160px，CSS 双色对称月度柱 + 双栏 TOP10 + 点行展开历史（v0.60.0）
- [x] M64 盘点差异归因：给差异行补「为什么少」——原因字典（盘盈 / 盘亏 / 通用分方向，只启停不删除，平台自营种 8 条、子店随建店播种）、逐行归因（已完成单可后补，只有「已盘且有差异」的行能归因，整批一个事务）、归因汇总（与 M63 `trend` 同条件，未归因恒排最后）；归因只写 `reason_code` 一列——不动库存、不写流水、不改单据状态；明细只存 code 不落名称快照，改名即时反映到历史统计；管理端详情 1320px 加「归因」列与独立「保存归因」、560px 原因字典抽屉、差异分析「原因分布」块（v0.61.0）
- [x] M65 盘点点差解释：回答「单子上差异 0，为什么现在少了 5 件」——**纯读 · 零建表**（只补一条 `(tenant_id, sku_id, created_at)` 索引），把 `pms_stock_log` 按一张盘点单的视角摊开：恒等式 `current = book + Σchange + unexplained`，差额**不修正不回填**（流水是旁路，解释不了的部分如实露出）；锁定库存单列不进等式（支付扣减可用不变）；差异量（数错了多少）与点差（期间卖了多少）两个概念分开；`GET /{id}/gaps` 整单解释 + `GET /{id}/gaps/{itemId}/logs?limit=` 期间流水（时间正序、只认 20/50/100/200）；管理端详情 1400px 加「点差」列、720px 解释抽屉（三数卡 + 结论句 + 分桶表 + 流水表）；踩坑：`started_at` 秒精度会让建单同秒内的流水混进区间（e2e 等过秒边界）（v0.62.0）
- [x] M66 库存周转与呆滞分析：M55 只回答「该补什么」（缺货方向）、M26 看板只回答「卖了多少」（流量口径），M61 给了 `cost_price` 之后「库存金额」才第一次算得出来却没人算——本版把 **库存 × 成本价 × 销量** 放在一起，**纯读 · 零 DDL**（schema 停 V46，先按 `idx_pay_time` 圈订单、再按 `idx_order` 关联明细，现有索引够用）；三条硬口径：销量只看支付时间是否落窗口（退款 / 取消 / 超时不回退，故不可与 M26 含退款的 GMV 互校）、库存金额只算**可用库存**（锁定件只展示不计价，库存 0 恒 0.00，缺价即 null、任一行缺价汇总 null + `missingCostCount`）、只统计在售 SKU（下架货在仓但不参与周转）；周转天数 = 库存 ÷ 日均销量（`sold = 0` 为 null），状态五分支顺序短路 `EMPTY → ZERO → DEAD(>180) → SLOW(>60) → NORMAL`；`GET /summary` 区间五桶互斥完备 + `GET /skus` 排行（金额降序、缺价沉底）+ `GET /sku-history` 逐月点集；管理端「库存周转」页（30/90/180 + 4 KPI + 缺价提示 + 状态分布条 + 四页签 + 8 列表格）与 560px 单 SKU 抽屉；踩坑：空状态桶金额曾返回 0.00、抽屉按 `months × 30` 折算导致同一 SKU 页面「慢销 160 天」抽屉「呆滞 320 天」（已给 `sku-history` 加 `days`，与排行同窗口），e2e 排序断言在干净库（演示成本价全空）被打红后改成整串比键（v0.63.0）
- [x] M67 会员 RFM 分层：会员域到 M34 只有「等级 / 积分 / 签到」，没有一页回答「谁最值钱、谁正要流失」（M26 只看店、M66 只看货）——本版把 **R（最近购买）× F（购买频次）× M（净额）** 放进九宫格，**纯读 · 零 DDL**（schema 停 V46，走 `oms_order.idx_pay_time`）；三条硬口径：**有效订单 = `pay_time` 非空且「实付 − 已退 > 0」**（不用状态白名单：全退单既不进 F 也不进 M、部分退款按净额、取消/超时天然排除）、**R 用自然日差**（今天 0）、**阈值取活跃会员中位数**（偶数平均、判定含等号，一个 5 万的大客户拉不动全员）；九群固定序 `CHAMPION → … → LAPSED`、LAPSED 不参与中位数且时间列显示注册时间、`空 ≠ 0`（无活跃会员时人均与三阈值全 null）；3 个只读端点 `GET /api/admin/members/rfm/{summary,members,members/{id}/profile}`；管理端「会员分群」页（30/90/180 + 4 KPI + 阈值条 + 九群 3×3 卡）与 720px 清单 / 620px 画像抽屉（12 月 CSS 柱 + 最近 10 单）；踩坑：record 访问器是 `id()`、`OrderStatus.of` 未知值抛异常要遍历 `values()` 兜底、未消费会员首版时间列为空（补 `createdAt`）、菜单是 `Layout.vue` 手写清单、e2e 硬编码单价被演示满减打红后改成 SQL 现算复刻（v0.64.0）
- [x] M68 价格与折扣运营复盘：四层让利（限时折扣 / 满减 / 券 / 积分）各自都有入口，**但没有任何页面回答「这一段时间一共让掉多少、花在哪一层、有没有换来更高的客单」**（M26 只看店、M66 只看货）——本版把四层拆开算并给出与「无让利单」的客单对照，**纯读 · 零 DDL**（schema 停 V46，走既有 `oms_order.idx_pay_time` 与明细索引）；四条硬口径：**有效单 = `pay_time` 非空且「实付 − 已退 > 0」**（全退单不计、部分退款按原单金额计、优惠不按退款比例拆分）、**限时折扣是明细级** `Σ max(原价 − 成交价, 0) × 件数`、**让利率分母用原价商品额**（不用成交商品额，否则折得越深分母一起缩）、**比较基准 = 无让利单**（`NOT EXISTS` 明细子查询，避免把「纯限时折扣单」算成基准）；两条恒等式 `原价额 − 限时折扣 = 成交商品额`、`成交商品额 − 满减 − 券 − 积分 + 运费 = 实付`（限时折扣不得在第二条再减一次）；4 个只读端点 `GET /api/admin/discount/{summary,trend,sources,stacking}`（`type` 取 `promotion|coupon|flash|point`、`limit` 1~20 越界报错、`days` 只认 7/30/90 回落 30）；管理端「让利复盘」页（7/30/90 + 5 KPI + 四层构成条 + 让利率趋势 CSS 柱 + 叠加分布 0~4 层 + 来源排行四页签 + 页尾口径说明）与 `utils/discountReview.ts` 13 纯函数 13 例；踩坑：`baseAov` 为空时 `subtract(null)` NPE（抽 `liftRateOf` 判空）、叠加分布要在派生表上 `GROUP BY layers`、限时折扣排行「一单两个活动各计一次」属已知近似、`DATE_FORMAT` 与 `month` 都会被租户插件/关键字坑、e2e 造数新建 SPU 默认下架要先上架且 `/api/coupons/mine` 字段是 `userCouponId`；后端 1575→**1596** 单测、管理端 560→**573**、H5 291、**44 套 2939 项**；v0.65.0 发布
- [x] M69 供应商交付绩效（OTIF）：采购侧「这家供应商有没有按说好的日子到货、拖了几天、到货质量如何」此前没有页面回答（M60 只按到货时间对账件数、M58 只看到货质检结论）——本版补**一列 DDL**（`pms_replenish_order.expected_date`，schema 到 V47）+ 三个只读端点；硬口径：参与单需「首到货落在窗口内」且**首到货取该单全量 `MIN(created_at)`**（分批发货不影响判定）、**当天到货算准时**、`withDueOrders` 是准时率分母并下发 `coverRate` 暴露「只有 N/M 单填了交期」、`lateOrders = 0` 时平均/最长超期为 `null`、P50/P90 用 nearest-rank 现算、在途单不受区间限制但不进分母；件数金额全复用 M60/M61（`receiveRate + rejectRate = 100`，原稿的让步率已删）、缺价只计 `missingCostRows` 不抹整行金额；3 个端点 `GET /api/admin/supplier-eval/{summary,detail,late}`（`days` 只认 30/90/180 回落 90、`limit` 1~20、`supplierId=0` = 未指定供应商组）；交期从建单或「标记已下单」录入、**创建后不可改**；管理端「交付绩效」页（30/90/180 + 6 KPI + 合计条 + 准时率表 10 列 + 超期排行）与 1120px 明细抽屉，`utils/supplierEval.ts` 20 纯函数 20 例；踩坑：`detail` 的 `supplierId=0` 未归一导致「未指定供应商」查成空组 + 名字「供应商 0」（第 45 套抓到并修）、免检规则的到货不能传三数、对账（按到货时间）与绩效（按单全量）不是同一口径要用「两窗合计」才可比；后端 1596→**1621** 单测、管理端 573→**593**、H5 291、**45 套 3014 项**；v0.66.0 发布
- [x] M70 供应商质量分级：M69 管「按时」，本版管「质量」——到货件数里**合格 / 让步 / 拒收**三分此前只散落在到货登记与质检弹层里，**没有一页回答「这家供应商该不该继续压量」**。**纯读 · 零 DDL**（schema 停 V47，时间锚点与 M60/M69 同为到货时间）；六条硬口径：主体是**到货明细行**（`arrived = qualified + conceded + rejected`）、**让步率单列**（M69 的 `receiveRate` 把让步并进入库率，本版拆出 `concedeRate` 并保留 `receiveRate` 便于两页对照）、**三率之和恒 100**（分母 0 时同为 `null`）、**评级写死常量**（样本 < 100 件 `grade = null`；拒收 ≥ 5.00% 或退货 > 50% 判 C；拒收 ≤ 2.00% 且退货 ≤ 20% 判 A；**判定顺序 C→A→B**）、**趋势带宽 0.50 个百分点**、**环比用紧邻等长窗口**（同一 mapper 调两次，不写第二套 SQL）；「已退 + 待退 = 拒收」恒成立（M59 建单即占额度）；3 个只读端点 `GET /api/admin/supplier-quality/{summary,detail,worst}`（`days` 只认 30/90/180、`limit` 1~20、`supplierId=0` = 未指定供应商组、**`String` 收参**：`days=abc` 回落 90 而不是 500）；与 M69 同窗口七项件数金额全等（第 46 套逐项断言）；管理端「质量分级」页（30/90/180 + 4 KPI + 三分构成条 + 11 列排行 + 质量最差行 5/10/20 + 页尾五段口径）与 **1200px** 明细抽屉，`utils/supplierQuality.ts` 约 30 纯函数 22 例；踩坑：补货建议**同一 SKU 会复用在途单**（上期/本期两张单必须两个 SKU）、`safetyStock` 决定单张建议量、CI 干净库**没有「未指定供应商」分组**（清场断言必须写成存在性双向一致，否则本地绿 CI 红）、`spotless:check` 干净 ≠ `checkstyle` 干净（未使用 import 只在全量 `verify` 才红）；顺带修 M69 三个端点 `days/limit` 传字符串返回 500；后端 1621→**1655** 单测、管理端 593→**615**、H5 291、**46 套 3096 项**；v0.67.0 发布
- [ ] 微信/支付宝真实渠道接入（**暂缓**：需商户资质与密钥，当前仅 MOCK 支付闭环）
- [ ] demo 云部署（**暂缓**：需云服务器或托管平台账号，当前仅 Docker Compose 本地部署）

> 以上两项为明确暂缓事项，不属于当前版本待办；启动前需先补齐对应资质或账号。

## 参与贡献

欢迎 Issue 与 PR！请先阅读 [CONTRIBUTING.md](CONTRIBUTING.md) 与
[行为准则](CODE_OF_CONDUCT.md)；发现安全问题请按 [SECURITY.md](SECURITY.md) 私下反馈。
小项目有大梦想，每一颗星都算数。

## 许可证

[Apache License 2.0](LICENSE)
