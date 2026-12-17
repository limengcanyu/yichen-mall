# 接口清单

> 本文是接口速查入口。完整逐接口清单见 [docs/ai/API.md](https://github.com/limengcanyu/yichen-mall/blob/main/docs/ai/API.md)。

- 基础地址：`http://localhost:8081`
- 统一响应：`{"code":0,"msg":"成功","data":...}`；分页 data 为 `{"total":N,"records":[...]}`
- 鉴权：除标注「公开 / 放行」外，均需请求头 `Authorization: Bearer <token>`

## 交互式 API 文档

后端启动后访问 [Swagger UI](http://localhost:8081/swagger-ui.html)，或在 `/v3/api-docs` 获取 OpenAPI 3 JSON。
接口按 `admin`（管理端）与 `mall`（买家端）分组；在线调试时点右上角 **Authorize** 填入登录返回的 token（无需 `Bearer ` 前缀）。

Swagger 由 springdoc 在运行时从 Controller 自动生成，与速查表内容一致。

## 分组速查

| 分组 | 代表接口 | 鉴权 | 说明 |
|------|----------|------|------|
| 认证 | `GET /api/ping`、`POST /api/auth/login`、`GET /api/auth/me` | 公开 / 登录 | 探活、账密登录、当前用户 |
| 分类 | `/api/admin/categories` | ADMIN | CRUD + `/tree` 分类树 |
| 商品 | `/api/admin/spus` | ADMIN | SPU+SKU 同事务创建、分页、详情、上下架 |
| 文件上传 | `POST /api/admin/files/upload` | ADMIN | S3 兼容存储，PNG/JPG/GIF/WebP/SVG ≤5MB，魔数校验 |
| 买家公开 | `POST /api/mall/guest`、`/api/mall/categories`、`/api/mall/spus` | 放行 | 游客令牌、公开分类与上架商品（分类筛选含子分类） |
| 购物车 | `/api/cart`、`/api/cart/items`、`/api/cart/clear` | 登录（GUEST/MEMBER） | Redis Hash 存储，失效 SKU 自动清理 |
| 订单 | `/api/orders`、`/api/admin/orders/{id}/ship` | 登录 / ADMIN | 下单、查询、取消、确认收货、发货 |
| 支付 | `/api/payments`、`POST /api/payments/{payNo}/confirm`、`/api/payments/notify/{channel}` | 登录 / 回调放行 | 支付单、本人幂等确认、验签后的渠道回调 |
| 评价 | `/api/comments`、`/api/mall/spus/{id}/comments`、`/api/admin/comments` | 登录 / 放行 / ADMIN | 提交、公开列表与评分汇总、后台审核回复 |

## 关键约定

- **角色隔离**：`ADMIN` / `MEMBER` / `GUEST` 三类令牌；游客可调用购物车、订单、支付接口，但不能访问 `/api/admin/**`（返回 403）。
- **订单状态机**：`待支付(0) → 已支付(1) → 已发货(2) → 已完成(3)`；待支付可被用户取消或 30 分钟超时自动关闭为 `已取消(4)`。
- **库存三段式**：下单 `stock -= n, locked_stock += n`；支付 `locked_stock -= n`；取消 / 超时回补。
- **支付安全**：用户主动确认校验支付单归属，渠道回调无登录态但必须验签；MOCK 渠道签名覆盖 `payNo|amount|timestamp|nonce`，完整报文在 `payParams.notifyParams` / `notifyBody`，密钥可用 `MOCK_PAY_SIGN_SECRET` 覆盖；服务端还会校验金额一致、时间戳不超 5 分钟、`nonce` 不重复（Redis 去重）。
- **支付幂等**：确认时对支付单 `SELECT ... FOR UPDATE`，重复回调不会重复落账或重复扣减库存。
- **错误码**：`0` 成功，`400` 参数错误，`401` 未登录，`500` 系统繁忙，`1000` 通用业务错误。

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
