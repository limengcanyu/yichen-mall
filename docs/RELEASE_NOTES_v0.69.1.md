# v0.69.1 · 让利复盘空窗口修复（近 7 天没成交时整页 500）

> 补丁版本：不改接口契约、不动表结构、不加功能。修一个「干净店铺打开价格与让利复盘就 500」的健壮性缺陷，并把三个 dependabot 依赖升级落实到主线。

## 一、修了什么

### 1. 让利复盘在空窗口返回 500（M68 遗留缺陷）

`DiscountQueryMapper.orderAggBetween` 把三个计数用 `SUM(CASE WHEN ... THEN 1 ELSE 0 END)` 一条 SQL 带出来，映射到 `DiscountRows.OrderAgg` 的 `long promotionOrders / couponOrders / pointOrders`。**空集时 `SUM` 返回 `NULL`**，MyBatis 往基本类型参数塞 `null` 直接抛：

```
org.mybatis.reflection.ReflectionException: Error instantiating class
com.yichen.mall.discount.dto.DiscountRows$OrderAgg with invalid types
(long,BigDecimal x7,long,long,long,BigDecimal) or values (0,null,...)
```

接口返回 `{"code":500,"msg":"系统繁忙，请稍后再试","data":null}`，管理端「价格与让利复盘」整页打不开。

触发条件很常见：**近 7 / 30 / 90 天一张已付款订单都没有**（新开店、刚清理过数据、只做采购不做零售的子店）。首版只在有历史订单的库里测过，所以没暴露。

修法：三处计数聚合加 `COALESCE(..., 0)`（金额列保持 `NULL` 语义，由 `DiscountService.amount2` 兜底成 `0.00`，前端仍能区分「没有数据」与「真的是 0」）：

```sql
COALESCE(SUM(CASE WHEN promotion_amount > 0 THEN 1 ELSE 0 END), 0),
COALESCE(SUM(CASE WHEN coupon_amount    > 0 THEN 1 ELSE 0 END), 0),
COALESCE(SUM(CASE WHEN points_amount    > 0 THEN 1 ELSE 0 END), 0),
```

顺带在 `DiscountRows` 类注释里写死一条约束：**新增 record 时，凡基本类型字段都要确认聚合在空集下不为 `NULL`，否则改包装类型**；`PaymentAccountTotalsRow` 正是用 `Long` 包装才没踩到同样的坑。

### 2. 依赖升级（三个 dependabot PR 落地）

| 依赖 | 从 | 到 | 范围 |
| --- | --- | --- | --- |
| `axios` | 1.22.0 | **1.23.0** | `yichen-mall-admin-ui` / `yichen-mall-app-ui` |
| `vite` | 8.4.5 | **8.4.6** | `yichen-mall-admin-ui` / `yichen-mall-app-ui` |
| `springdoc-openapi-starter-webmvc-ui` | 2.10.2 | **2.10.3** | 父 `pom.xml`（Spring Boot 3.x 仍走 springdoc 2.x 线） |

`swagger-annotations-jakarta 2.2.56`、`maven-compiler-plugin 3.16.0`、`jacoco 0.8.16`、`spotless-maven-plugin 3.12.0` 主线早就是这些版本，本轮不再动；dependabot 那几个 PR 属于分支落后导致的过期提议。

## 二、口径

- **空窗口**：`orderCount = 0`、四层金额 `0.00`、三个计数 `0`、`discountRate` 等比率按现有零分母规则返回 `null`——与「有订单但没让利」仍是两件事，前者页面显示空态、后者显示 0。
- **不改判定**：有效单口径仍是 `pay_time IS NOT NULL AND (pay_amount − COALESCE(refunded_amount,0)) > 0`，全退单不计、部分退款按原单金额计。
- **无 DDL**：`V49` 仍是最新迁移，schema 版本不动。

## 三、测试与验收

- 后端 **1722** 单测（`DiscountServiceTest` 15 例回归）全绿，九模块 JaCoCo 门槛（行 ≥70% / 分支 ≥55%）、`checkstyle`、`spotless:check` 全过。
- 管理端 **675** 例 / 48 文件 + `vue-tsc --noEmit` + `eslint` + `build` 全绿；H5 **291** 例 + `vite build` 全绿（axios / vite 升级后无回归）。
- **第 44 套 `scripts/discount_review_e2e.py` 75 项**：修复前空库复现 `summary` 500（应用日志见上述 `ReflectionException`），修复后 **75/75**；本地全量 `scripts/ci-e2e.sh` 48 套 **3298 项全绿**。
- 顺带修 **第 43 套 `member_rfm_e2e.py` 在完全空库（一个活跃会员都没有）时误红**：脚本用 `money(api.thresholds.mAmount) == median_amounts([])` 比对，`money(None)` 会兜成 `0.00` 而与 SQL 侧的 `None` 不等；改成 `same_num()` 判空后，空库与有数据两种状态都 **62/62**。
- CI（`CI` workflow 五项 job：build / Frontend ×3 / E2E regression）与 `Docs`、`Release` 均以本提交为 head 通过。

## 四、升级说明

- 老库直接升级，**不需要跑迁移**、不需要改配置。
- 如果你之前遇到过「让利复盘页白屏 / 报系统繁忙」，本版之后同一窗口会正常显示 0 与空态。
- 自建前端若把 `promotionOrders / couponOrders / pointOrders` 当 `null` 处理过，可以简化成直接当数字用。

## 五、致谢

问题由 CI 的端到端回归（第 44 套）在干净数据卷上暴露，属「只在有数据的环境测」的典型盲区。
