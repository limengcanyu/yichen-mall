# 架构与核心设计

## 整体思路

易宸采用**模块化单体**（Modular Monolith），不是微服务。开源项目初期用户最看重「快速跑起来」；
模块边界按未来可拆分的方向划清，需要时再演进为独立服务。

```text
yichen-mall-common ← yichen-mall-framework ← yichen-mall-system / yichen-mall-product / yichen-mall-trade / yichen-mall-payment
                                            ↑                  ↑
                                            └── yichen-mall-server ──┘（唯一启动入口）
```

- `yichen-mall-common`：统一响应 `R<T>`、分页 `PageResult`、错误码、业务异常
- `yichen-mall-framework`：JWT 鉴权、登录上下文、拦截器、MyBatis-Plus 配置
- `yichen-mall-system`：用户与登录
- `yichen-mall-product`：分类、SPU、SKU、库存原子 SQL
- `yichen-mall-trade`：购物车、订单状态机、订单服务、超时任务
- `yichen-mall-payment`：支付单、渠道策略、回调（依赖 trade，方向单向）
- `yichen-mall-admin-ui`：Vue 3 + TypeScript 管理后台

## 订单状态机

```text
待支付(0) ──支付──→ 已支付(1) ──发货──→ 已发货(2) ──收货──→ 已完成(3)
    └──用户取消 / 超时自动关闭（默认 30 分钟）──→ 已取消(4)
```

流转规则集中在 `OrderStatus#checkTransitTo`，Service 必须用订单**实际状态**校验，
禁止写死枚举常量（否则已支付订单也能被取消）。

## 库存三段式

SKU 表有两个字段：`stock`（可用）与 `locked_stock`（锁定），全部使用原子条件更新防超卖：

| 时机 | 动作 |
|------|------|
| 下单 | `stock -= n`，`locked_stock += n`（可用不足则下单失败） |
| 支付成功 | `locked_stock -= n`（正式扣减） |
| 取消 / 超时 | `stock += n`，`locked_stock -= n`（回补） |

## 购物车

Redis Hash，key 为 `yichen:cart:{userId}`，field 为 skuId，value 为数量。
加购时累加，下单后移除已购项，列表时自动清理已下架/删除的 SKU。

## 支付设计

一次支付请求 = 一条 `oms_pay_record` 记录，与订单解耦：

1. `POST /api/payments`：校验订单归属与状态 → 创建待支付记录（同订单复用）→ 渠道预下单
2. `POST /api/payments/{payNo}/confirm`：幂等确认；已成功直接返回，取消订单则支付单关闭并拒绝
3. 支付成功后驱动订单状态机 + 库存扣减
4. `POST /api/payments/notify/{channel}`：渠道异步回调入口（免登录，验签在渠道实现内）

渠道通过 `PaymentChannel` 策略接口接入：`mock` 已完整实现，`wechat` / `alipay` 为占位。
新增渠道只需新增一个实现 Bean，不改支付主流程。

## 会员与游客身份

买家有三种角色令牌，由 `role` 声明区分，`AuthInterceptor` 按前缀划界：

| 角色 | 令牌来源 | userId | 可访问 |
|------|----------|--------|--------|
| ADMIN | `POST /api/auth/login` | 自增正数 | `/api/admin/**` |
| MEMBER | `POST /api/member/auth/login` 或 `/register` | 自增正数 | `/api/mall/**`、`/api/cart`、`/api/orders`、`/api/member/**` |
| GUEST | `POST /api/mall/guest`（稳定 clientId） | 哈希负数 | 同 MEMBER，但 `/api/member/**` 返回 403 |

注册/登录时可携带 `guestToken`，成功后 `GuestDataMergeService` 把该游客的 Redis 购物车和
`user_id` 为负数的历史订单迁移到会员 ID 下，购物车与订单不会因身份切换而丢失；迁移按令牌签名与
负数 userId 校验，无法冒领他人数据。订单另存收货人/电话/地址快照，地址簿后续修改不影响历史订单。

## 多租户预留

所有业务表带 `tenant_id BIGINT DEFAULT 0`（0 = 平台自营），当前不启用。
未来启用 MyBatis-Plus `TenantLineHandler` 即可，无需改业务 SQL。

## 数据库表

| 表 | 用途 |
|----|------|
| sys_user | 管理端用户/管理员 |
| ums_member / ums_member_address | 买家会员、收货地址簿 |
| pms_category / pms_spu / pms_sku | 分类、商品、规格库存 |
| oms_order / oms_order_item | 订单、订单明细（SKU 名称/价格/收货信息下单快照） |
| oms_pay_record | 支付单与回调记录 |
| oms_refund | 整单退款单（待审核/已退款/已拒绝/已撤销，申请前订单状态、渠道退款号、审核人留痕） |
| pms_comment | 商品评价（订单明细唯一、评分/图片/匿名、审核状态、商家回复） |

表结构由 Flyway 管理，迁移脚本在 `yichen-mall-server/src/main/resources/db/migration/`（`V1__init_schema.sql` 为初始表结构）。表结构变更以新增 `V2__xxx.sql` 的方式追加，应用启动时自动执行，已有数据不受影响。
