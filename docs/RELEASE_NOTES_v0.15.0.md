# 易宸商城 YiChen Mall v0.15.0

> 优惠券：满减券与折扣券两种券面、每人每模板限领 1 张、下单用券自动算价、取消与整单退款自动退券，管理端可新建/编辑/上下架。

## 亮点

- **两种券面，规则写在服务端**：满减券（`threshold_amount` 门槛 + `discount_amount` 减额）与折扣券（`discount_rate` 折率，如 0.85 = 85 折 + 可选 `discount_cap` 封顶）。折扣额按「商品总额 × (1 − 折率)」算，先取封顶、再统一收敛到**实付不低于 0.01 元**，不会出现 0 元订单把支付域带进边界分支。
- **每人每模板 1 张，双保险**：领券前查一次，落库时 `uk_user_coupon(user_id, coupon_id)` 唯一索引兜底（并发重复领取直接转成「该优惠券已领取」的中文提示）；库存用 `issued_count` 条件自增，领完提示「优惠券已领完」，不会超发。
- **领取即固化到期时间**：`expire_at` 在领取时写成模板的 `end_time`，之后运营改有效期只影响后续领取，已领的券口径不变；未使用券在查询时懒过期（`expire_unused`）。
- **下单用券原子锁券**：`POST /api/orders` 新增可选 `userCouponId`，服务端先校验归属/状态/有效期/门槛算优惠（`coupon_amount`、`pay_amount = total − coupon_amount`），订单落库后 `lockForOrder` 把券从「未使用」条件更新为「已使用」并绑 `order_id`，锁券失败整单回滚，不会出现「用了券却没扣券」。
- **退券口径明确**：取消订单、超时关单、**整单退款完成**都退券（已使用 → 未使用，过期的置过期）；部分退款、换货不退券——订单还在履约，券算已消耗。
- **领券中心只出能领的券**：`GET /api/mall/coupons` 公开可看（游客也能逛），只返回**启用且在发放期内**的模板，带 `claimed`（登录后按会员判断是否已领）、`remaining` 余量与 `faceText/ruleText` 券面文案；未开始的券不再「能看不能领」。
- **结算页选券即时试算**：`GET /api/coupons/usable?amount=` 返回该用户所有未使用券，逐张给出 `usable` / `reason`（如「订单满 ¥100 可用」）/ `discount`，结算页按商品总额实时展示「已省 ¥xx」。
- **管理端模板维护**：新建/编辑抽屉（类型创建后锁定、门槛、满减额或折率+封顶、发放总量不小于已领数、起止时间、买家端券面预览）、列表带发放进度与有效期状态、启用开关即上下架（停用后不可领，已领的券仍可用到到期）。

## 接口

买家侧：

- `GET /api/mall/coupons` —— 领券中心（公开，登录后带 `claimed`）
- `POST /api/coupons/{id}/claim` —— 领取（需 MEMBER 角色，游客提示「请先登录会员后再领取优惠券」）
- `GET /api/coupons/mine?status=` —— 我的券（0 未使用 / 1 已使用 / 2 已过期，留空全部）
- `GET /api/coupons/usable?amount=` —— 结算可用券（含 `usable/reason/discount`）

管理端：

- `GET /api/admin/coupons?pageNo=&pageSize=&status=&keyword=` —— 模板分页
- `POST /api/admin/coupons` —— 新建
- `PUT /api/admin/coupons/{id}` —— 编辑（类型不可改，总量不能小于已领取数）
- `PUT /api/admin/coupons/{id}/status` —— 上下架

下单入参新增可选 `userCouponId`；买卖双方订单详情与列表新增 `couponId` / `userCouponId` / `couponAmount` / `couponName`。

## 验证

- 后端 395 项单测（`CouponServiceTest` 19 项覆盖面额算法、封顶、最低实付、领取前置校验与并发唯一键、锁券/退券；`OptionalAuthInterceptorTest` 4 项覆盖公开接口的可选登录），Checkstyle 0。
- H5 109 项单测（新增 `coupon.spec.ts` 11 项），管理端 62 项（新增 `couponAdmin.spec.ts` 10 项）。
- 7 套 e2e 全绿，新增 `scripts/coupon_e2e.py` **71 项**：管理端模板 CRUD 与 6 类非法参数、关键字分页、领券中心公开可看与 `claimed`、游客/未登录领取被拒、重复领取、限量 1 张与领完、可用券门槛与试算、用券下单金额口径、同券复用被拒、折扣券封顶、最低实付 0.01、取消退券与整单退款退券、上下架与未开始券、查库核对 `coupon_amount/pay_amount` 与券状态绑定。
- 真实页面走查：H5 领券中心（游客/会员两态）、我的券三态、结算页选券弹层与实付变化、订单详情优惠行；管理端列表、编辑折扣券抽屉、新建抽屉截图核对。

## 兼容性

- 新增 Flyway `V17__coupon.sql`：`mkt_coupon`、`mkt_user_coupon`（`uk_user_coupon` 唯一键 + `idx_user_status` + `idx_order`），`oms_order` 加 `coupon_id` / `user_coupon_id` / `coupon_amount`（可空，历史订单不受影响）。
- 不传 `userCouponId` 时下单行为与旧版完全一致；`/api/mall/coupons` 属新增公开接口，`WebMvcConfig` 抽 `PUBLIC_PATHS` 后挂「可选登录」拦截器（有合法令牌才写登录上下文），其余鉴权分区不变。
- 不做：多券叠加、券转赠/分享、定向发券、每人限领 N 张、券适用商品范围（全店通用）。
- 版本接口 `/api/ping` 返回 `pong @ yichen-mall v0.15.0`。
