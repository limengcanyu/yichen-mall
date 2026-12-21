# 易宸商城 YiChen Mall v0.22.0

发布日期：2026-12-21 · Tag：`v0.22.0`

> 主题：**运费与包邮规则** —— 单条规则、按商品额判定，运费从「前端不算」变成「服务端唯一算」。

## 亮点

### 1. 一条规则，一个算法

`V23__freight.sql` 新建 `mkt_freight_rule`，给 `oms_order` 加 `freight_amount` / `refunded_freight`。

| 列 | 含义 | 说明 |
|----|------|------|
| `name` | 规则名 | 管理端展示，同租户不重名 |
| `free_threshold` | 包邮门槛 | 商品额达到即包邮；`0` = 永久包邮 |
| `base_fee` | 基础运费 | 未达门槛时收的金额；`0` 也等于永久包邮 |
| `sort_no` | 排序 | 生效规则取启用项中 `sort_no, id` 最小的一条 |
| `enabled` | 启停 | 停用后全店免运费，不阻断下单 |

种子：`默认运费` / `99.00` / **`0.00`** / `enabled=1`。**默认基础运费为 0（全店免运费）**，升级不会让存量环境突然加价、也不会让既有回归的实付金额错位；要收运费在管理端把基础运费改成 8 元即可。

算法只有一处（`FreightRuleService.freightOf`）：`freeThreshold <= 0 || 商品额 >= freeThreshold ? 0 : baseFee`。下单、结算试算、管理端预览全都调它，禁止前端再算一套。

### 2. 三个接口

| 接口 | 权限 | 用途 |
|------|------|------|
| `POST /api/orders/estimate` | 登录（游客亦可） | 结算页试算：`{skuIds:[], userCouponId?}` → 商品额 / 券额 / 运费 / 实付 + 规则快照与文案 |
| `GET /api/admin/freight-rule` | ADMIN | 读当前规则（含停用项，带 `permanentFree` / `previewText`） |
| `PUT /api/admin/freight-rule` | ADMIN | 保存规则（主数据式 upsert，只影响之后的新订单） |

试算是**只读**的：不锁库存、不落订单、不锁券；数量取购物车，`stock - locked_stock` 不足直接报错。

### 3. 金额口径：运费不参与优惠、不占售后额度

```
pay_amount  = total_amount − coupon_amount + freight_amount
goodsPayable = pay_amount − freight_amount      （售后额度上限）
```

- 运费**不进**优惠券门槛（门槛只看商品额），折扣券减免上限仍是 `商品额 − 0.01`，所以实付最低是「运费 + 0.01」。
- 售后额度 SQL 改为 `refunded_amount + 本次金额 <= pay_amount - freight_amount`：**运费不占额度**，买家能退的仍是商品额那部分。
- 部分退款 / 退货退款 / 换货**不退运费**；只有本次申请覆盖订单剩余全部件数（订单进「已退款」）时，才在转 6 之后调 `OrderMapper.markRefundedFreight` 记 `refunded_freight = freight_amount`，条件更新（`WHERE refunded_freight = 0`）保证幂等。
- 看板 GMV 口径**未变**：仍按 `SUM(pay_amount)` 归集，因此现在含运费；净 GMV 扣区间已退款额（商品额部分），两者并列展示时以此解释。

### 4. 三端体验

- **管理端**：新增「运费规则」页（左侧表单：名称 / 包邮门槛 / 基础运费 / 启用开关，各带口径 hint；右侧「买家看到的样子」：文案条 + 39 / 99 / 158 三档试算表 + 三条边界说明；下方当前规则只读区）。订单列表实付列下加「含运费 ¥x」小字，详情抽屉加「运费」项（0 元显示绿色「包邮」，整单退款后附「已退 ¥x」）。
- **买家 H5**：结算页金额改四行（商品金额 / 优惠券 / 运费 / 实付），**实付直接取 `/orders/estimate` 返回值**，本地 `payableAmount` 只作接口失败时的保底展示；改数量、选券 200ms 防抖重算并用序号丢弃过期响应；运费行给出「再买 ¥60 可包邮」/「已满 99 元包邮」，免运费时只显示绿色「已包邮」标签不显示 ¥0.00。订单详情加运费行与「整单退款已退运费 -¥8.00」。
- 试算失败**不阻断下单**：金额最终以提交时服务端结果为准。

## 修复

- **`permanentFree` 与文案自相矛盾**：`base_fee=0` 时 `previewText` 已是「全店免运费」，但 `permanentFree` 只判 `free_threshold<=0`，返回 `false`。改为「门槛为 0 或基础运费为 0」同口径，管理端两处展示不再打架（`FreightRuleServiceTest` 补一条用例）。

## 数据库

- `V23__freight.sql`：建 `mkt_freight_rule`（`uk_freight_rule_name(tenant_id, name, deleted)` + `idx_freight_rule_enabled`），种子一条；`oms_order` 加 `freight_amount` / `refunded_freight`（均 `NOT NULL DEFAULT 0`，历史单不回填）。
- 表都带 `tenant_id` 与 `deleted`，走 MyBatis-Plus 租户插件与逻辑删除。

## 测试

| 层 | 数量 | 说明 |
|----|------|------|
| 后端单测 | 465 → **482** | 新增 `FreightRuleServiceTest` 10 例；`OrderServiceTest` +4（试算三种命中、券额 `setScale`）；`RefundServiceTest` +3（额度按 `goodsPayable`、整单退款退运费） |
| 管理端单测 | 97 → **106** | `utils/freight.ts`：试算档位、预览文案、表单归一、停用文案 |
| 买家 H5 单测 | 166 → **172** | `utils/freight.ts`：金额四行、包邮标签、差额文案、空估算与已退文案 |
| 接口回归 | 13 套 739 项 → **14 套 784 项** | 新增 `scripts/freight_e2e.py` 45 项：试算三条命中、只读性、规则校验六类、部分退款不退运费、整单退款退运费且幂等、换货不动运费 |

设计见 `docs/设计_M29-运费与包邮规则.md`。

## 升级提示

- 直接 `./scripts/dev.sh start` 即可，Flyway 自动迁到 V23。
- 升级后默认**全店免运费**（`base_fee=0`）；想收运费：管理端「运费规则」把基础运费改成 8 元，或 `PUT /api/admin/freight-rule {"name":"默认运费","freeThreshold":99,"baseFee":8,"enabled":1}`。
- 历史订单 `freight_amount=0`、`refunded_freight=0`，金额无变化。
- 未做（留 v2）：按重量 / 体积计费、按地区（偏远加价）、多模板绑定商品、运费险、包邮券、货到付款。
