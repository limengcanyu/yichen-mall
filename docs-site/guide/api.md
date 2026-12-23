# 接口清单

> 本文是接口速查入口。完整逐接口清单以运行时的 Swagger / OpenAPI 为准，
> 另有维护版文档见 [docs/ai/API.md](https://github.com/limengcanyu/yichen-mall/blob/main/docs/ai/API.md)。

- 基础地址：`http://localhost:8081`
- 统一响应：`{"code":0,"msg":"成功","data":...}`；分页 data 为 `{"total":N,"records":[...]}`
- 鉴权：除标注「公开 / 放行」外，均需请求头 `Authorization: Bearer <token>`
- 多店铺：买家侧接口支持可选请求头 `X-Tenant-Code`（**仅在无令牌时生效**，令牌里的 `tid` 优先）

## 交互式 API 文档

后端启动后访问 [Swagger UI](http://localhost:8081/swagger-ui.html)，或在 `/v3/api-docs` 获取 OpenAPI 3 JSON。
接口按 `admin`（管理端）与 `mall`（买家端）分组；在线调试时点右上角 **Authorize** 填入登录返回的 token（无需 `Bearer ` 前缀）。

Swagger 由 springdoc 在运行时从 Controller 自动生成，每个端点都带 `@Tag` / `@Operation` / `@Parameter` / `@Schema` 注解，
`description` 写明鉴权要求、边界与副作用；生产部署设 `SWAGGER_ENABLED=false` 关闭。

## 分组速查

| 分组 | 代表接口 | 鉴权 | 说明 |
|------|----------|------|------|
| 探活与认证 | `GET /api/ping`、`POST /api/auth/login`、`GET /api/auth/me` | 公开 / 登录 | 探活、管理端账密登录（可带 `tenantCode`）、当前用户 |
| 会员认证 | `POST /api/member/auth/login`、`POST /api/member/auth/register` | 公开 | 手机号注册登录，返回 `accessToken` + `member` |
| 分类 | `GET /api/mall/categories`、`/api/admin/categories` | 公开 / ADMIN | 公开分类树；后台 CRUD + `/tree` |
| 商品 | `GET /api/mall/spus`、`GET /api/mall/spus/{id}`、`/api/admin/spus` | 公开 / ADMIN | 关键词、分类、价格区间、排序；后台 SPU+SKU 同事务维护 |
| 商品批量 | `GET /api/admin/spus/export`、`GET /import-template`、`POST /import/preview`、`POST /import` | ADMIN | CSV 一行一个 SKU；预览只校验不落库；导入任一行有错整批回滚 |
| 库存 | `GET /api/admin/stock-logs`、`GET /api/admin/skus/export`、`POST /stock/import/preview`、`POST /stock/import` | ADMIN | 库存流水；CSV 导出与批量调库存（`SET` / `DELTA`），每行一条盘点流水 |
| 限时折扣 | `GET /api/mall/flash-sales`、`/api/admin/flash-sales` | 公开 / ADMIN | 单品促销价，成交价取「促销价与原价更低者」 |
| 文件上传 | `POST /api/admin/files/upload` | ADMIN | S3 兼容存储，PNG/JPG/GIF/WebP/SVG ≤5MB，魔数校验 |
| 店铺目录 | `GET /api/mall/tenants`、`GET /api/mall/tenant` | 公开 | 可选店铺列表（平台自营置顶）；当前店铺 `{code,name,platform}` |
| 购物车 | `/api/cart`、`/api/cart/items`、`/api/cart/clear` | 登录（GUEST/MEMBER） | Redis Hash，按租户隔离；失效 SKU 自动清理 |
| 订单 | `GET/POST /api/orders`、`/api/orders/{id}/{pay,cancel,confirm,reorder}` | 登录 | 下单、查询（关键词/状态/售后筛选）、支付、取消、确认收货、再来一单 |
| 试算 | `POST /api/orders/estimate` | 登录 | 只读试算：商品额、满减、券、积分、运费一次算清，不锁库存不锁券 |
| 支付 | `POST /api/payments`、`POST /api/payments/{payNo}/confirm`、`POST /api/payments/notify/{channel}` | 登录 / 回调放行 | 支付单、本人幂等确认、验签后的渠道回调 |
| 售后 | `POST /api/orders/{id}/refunds`、`PUT /api/refunds/{id}/return`、`POST /api/refunds/{id}/cancel` | 登录 | 按明细分件申请仅退款 / 退货退款 / 换货；填退货物流；撤销 |
| 售后差价 | `GET/POST /api/refunds/{id}/diff-pay`、`POST /api/refunds/{id}/diff-pay/{payNo}/confirm` | 登录 | 换规格需补差价时的补款单与确认 |
| 售后轨迹 | `GET /api/orders/{id}/traces`、`GET /api/refunds/{id}/return-traces` | 登录 | 发货物流轨迹与退货轨迹（读时懒同步） |
| 售后管理 | `GET /api/admin/refunds`、`/api/admin/refunds/summary`、`POST /{id}/{approve,reject,receive,reship}` | ADMIN | 列表与区间汇总；单笔审核四动作；线下补款 |
| 售后批量 | `POST /api/admin/refunds/batch/{approve,reject,receive}` | ADMIN | 逐单独立事务的「部分成功」，每单返回 `SUCCESS/SKIPPED/FAILED` |
| 售后原因 | `GET /api/mall/refund-reasons`、`/api/admin/refund-reasons` | 公开 / ADMIN | 原因字典（按售后类型过滤）；后台只启停不删除 |
| 评价 | `POST /api/comments`、`GET /api/mall/spus/{id}/comments`、`GET /api/admin/comments` | 登录 / 公开 / ADMIN | 提交（返回奖励积分）、公开列表（全部/有图/好评/差评）、后台运营筛选 |
| 评价运营 | `GET /api/admin/comments/summary`、`PUT /api/admin/comments/{id}/reply`、`PUT /{id}/status` | ADMIN | 口碑汇总、待回复、回复与显示/隐藏 |
| 优惠券 | `GET /api/mall/coupons`、`POST /api/coupons/{id}/claim`、`GET /api/coupons/{mine,usable}` | 公开 / 登录 | 领券中心、我的券、按金额查可用券 |
| 满减活动 | `GET /api/mall/promotions`、`/api/admin/promotions` | 公开 / ADMIN | 店铺级阶梯满减，无需领取，自动命中一档 |
| 运费规则 | `GET /api/admin/freight-rule`、`PUT /api/admin/freight-rule` | ADMIN | 单条规则：包邮门槛 + 基础运费 |
| 会员 | `/api/member/points`、`/api/member/sign-in`、`/api/member/addresses` | MEMBER | 积分与流水、每日签到、地址簿 |
| 收藏与足迹 | `POST /api/favorites/{spuId}`、`GET /api/footprints` | MEMBER | 收藏加删查、浏览足迹上报（一人一商品只留一行） |
| 积分兑券 | `GET /api/mall/point-exchanges`、`POST /api/point-exchanges/{id}/exchange` | 公开 / MEMBER | 校验 → 发券 → 扣分同一事务，用掉或过期都不退分 |
| 会员与规则管理 | `/api/admin/members`、`/api/admin/member-levels`、`/api/admin/sign-in-rule`、`/api/admin/comment-reward-rule`、`/api/admin/point-exchanges` | ADMIN | 会员查询、等级档位、签到规则、评价奖励规则、兑换配置 |
| 运营看板 | `GET /api/admin/dashboard?days=1\|7\|30` | ADMIN | 区间 KPI / 环比 / 趋势 / 热销 / 低库存 / 6 类待办 |
| 跨店看板 | `GET /api/admin/dashboard/shops?days=` | 平台超管 | 逐店复用单店聚合，汇总比率按汇总值重算 |
| 多店铺 | `/api/admin/tenants/**`（含 `/{id}/bootstrap`、`/{id}/renew`）、`GET ?expiring=true` | 平台超管 | 建店并创建店长、初始化主数据、启停、续期、临期筛选 |
| 订单批量发货 | `GET /api/admin/orders/ship/import-template`、`POST /ship/import/preview`、`POST /ship/import` | ADMIN | CSV 三列 `orderNo,company,trackingNo`；预览只校验；执行逐单部分成功 |
| 可观测 | `GET http://127.0.0.1:8091/actuator/health` | 仅容器内 | Actuator 走独立管理端口，不对外发布，业务端口 `/actuator` 返回 404 |

完整参数与示例以 Swagger 为准。管理端导出类接口（`spus/export`、`skus/export`、两个 import-template）返回**二进制 CSV**（`text/csv;charset=UTF-8` + BOM），不走统一响应包装。

## 关键约定

**角色与租户**

- `ADMIN` / `MEMBER` / `GUEST` 三类令牌；游客可调用购物车、订单、支付接口，访问 `/api/admin/**` 返回 403。
- `/api/admin/tenants/**` 与跨店看板只对 `tid=0` 平台超管开放；子店访问返回 403。
- 业务表 `tenant_id` 由 MyBatis-Plus 租户插件自动追加条件，业务代码**不写**租户条件；上下文来自 JWT `tid`，跨租户批处理必须用 `TenantContext.call/run`。

**金额链路**

\[
pay = 商品额（成交价） - 满减 - 优惠券 - 积分抵扣 + 运费
\]

- 满减与包邮门槛按**成交额**判定，券门槛按**原始商品额**判定；券额封顶扣减后实付 ≥ 0.01。
- 100 积分抵 1 元，`points_used` 必须是整数倍且不超过可用额度，抵扣后实付恒 ≥ 0.01。
- 售后可退额度 = `pay − 运费`；部分退款、退货退款、换货都不退运费。

**订单与库存**

- 状态机：`待支付(0) → 待发货(1) → 已发货(2) → 已完成(3)`；待支付可取消或超时关闭为 `已取消(4)`，售后期间进 `退款中(5)` / `已退款(6)`。
- 状态流转只走条件 UPDATE（带原状态入参）抢流转权，禁止整行覆盖；支付单状态同理。
- 库存三段式：下单 `stock -= n, locked_stock += n`；支付 `locked_stock -= n`；取消 / 超时回补；每次变动写库存流水。

**售后**

- 类型 1 仅退款 / 2 退货退款 / 3 换货；状态 0 待审核 / 1 已退款 / 2 已拒绝 / 3 已撤销 / 4 待买家退货 / 5 待商家收货 / 6 待商家补发 / 7 换货完成 / 8 待买家补款。
- 金额由服务端按「单价 × 件数」重算；额度用 `refunded_amount` 条件累加，拒绝或撤销才释放；同单同时只允许一张进行中售后单。
- 换货金额恒 0、不占额度、不改订单状态：收货回补原 SKU、补发扣减目标 SKU；目标更便宜退差价，更贵先补差价。

**批量作业**

- 三个批量入口（商品导入、库存调整、售后批量、订单批量发货）都遵守同一套契约：文件级校验 → 逐行/逐单校验 → 预览不落库 → 执行部分成功。
- 商品导入与库存调整是「任一行有错整批拒绝」；售后批量与批量发货是「逐单独立事务、部分成功」，每项返回 `SUCCESS/SKIPPED/FAILED`。
- 批量层不直接操作 Mapper，全部副作用下沉到领域服务，由守门单测保证。

**支付安全与幂等**

- 用户主动确认校验支付单归属；渠道回调无登录态但必须验签，服务端还校验金额一致、时间戳不超 5 分钟、`nonce` 不重复（Redis 去重）。
- 确认时对支付单行锁，重复回调不会重复落账或重复扣减库存；`MockPaymentChannel` 的签名覆盖 `payNo|amount|timestamp|nonce`，可用 `MOCK_PAY_SIGN_SECRET` 覆盖密钥。

**错误码**

`0` 成功，`400` 参数错误，`401` 未登录，`403` 无权限，`500` 系统繁忙，`1000` 通用业务错误（业务异常一律抛 `BizException`，文案为中文可直接展示）。

## 调用示例

```bash
# 管理员登录
curl -X POST http://localhost:8081/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"yichen123"}'

# 游客换令牌 → 加购（同一 clientId 稳定映射同一负数 userId）
TOKEN=$(curl -s -X POST http://localhost:8081/api/mall/guest \
  -H 'Content-Type: application/json' -d '{"clientId":"demo-client"}' \
  | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["token"])')
curl -s -X POST http://localhost:8081/api/cart/items -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"skuId":1000,"quantity":1}'
```

> 初始管理员账号 `admin / yichen123` 仅用于本地开发，生产部署务必通过环境变量覆盖。
> 微信 / 支付宝真实渠道暂缓，当前 `mock` 开箱可用，`wechat` / `alipay` 为占位实现。
