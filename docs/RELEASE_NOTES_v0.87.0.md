# v0.87.0 · 写接口幂等键（连点两下只有一单，超时重试不再造第二张）

> 版本：v0.87.0 ｜ 里程碑：M90 ｜ 日期：2027-01-01 ｜ 构建：2250 单测 / 64 套 e2e / H5 314 例

## 一句话

给四个「一点就出单据」的写接口加上协议级幂等键：同一个键只执行一次，第二次要么拿到**一模一样的响应**，要么明确告诉你「正在处理 / 这个键已被别的请求用了」。

## 为什么做

此前防重复提交**全在业务内部**：支付单 `markSuccess` 条件更新、券 `lockToOrder` 0→1、收藏状态、盘点提交、支付回调 nonce 去重。这些各管一段，共同的问题是：

| 真实故障形态 | 旧行为 | 后果 |
|---|---|---|
| 用户连点「提交订单」 | 两次请求都进 Service | 两张待支付单、两份锁库存、券被绑两次 |
| 超时后客户端重试 | 同上 | 用户以为失败，其实成功过；同一件商品占两份库存 |
| 响应在半路丢了 | 客户端不知道成没成 | 只能靠人翻订单列表猜 |

业务内条件更新救不了「第一次根本还没写库」。要治这个，得在**协议层**给客户端一个可重复提交的凭据。

## 怎么用

```http
POST /api/orders
Idempotency-Key: 7d3f9a2c-4b1e-4f6a-9c2d-1a2b3c4d5e6f
Content-Type: application/json

{"skuIds": [101, 102]}
```

键的要求：**16–64 位，`[A-Za-z0-9_-]`**，UUID 就够用。不带键 = 老行为（完全兼容）。

| 场景 | HTTP | 响应 | 附加头 |
|---|---|---|---|
| 首次请求 | 200 | 正常业务响应（同时落库） | `Idempotent-Replayed: false` |
| 同键同体、首次已成功 | 200 | **逐字节回放**首次响应 | `Idempotent-Replayed: true` |
| 同键同体、仍在处理 | 409 | 「同一幂等键的请求正在处理中，请稍后重试」 | `Idempotent-In-Flight: true` |
| 同键不同体 | 409 | 「该幂等键已被不同的请求使用，请换一个新键」 | — |
| 键格式非法 | 400 | 「Idempotency-Key 必须是 16~64 位字母、数字、下划线或中划线」 | — |
| 首次响应 > 32KB | 200 | 回放时给「响应过大，未缓存」 | `Idempotent-Truncated: true` |

覆盖端点（第一期四个，配置在白名单里，加一行即可扩）：`POST /api/orders`、`POST /api/orders/*/refunds`、`POST /api/payments`、`POST /api/coupons/*/claim`。

**业务失败不占键**：库存不足、券已领完这类失败会**物理删掉占位**，客户端改完东西用同一个键重试仍然成功——用户视角是「刚才那次没成，这次成了」。

## 表与实现

`V66` 单表 `sys_idempotency`：`key_hash = SHA-256(tenant|userId|path|键)` 做唯一键 `uk_idem_key_hash(tenant_id, key_hash)`，`idem_key` 留原文排障，`request_hash` 抓「同键不同体」，`path` 把数字段归一成 `*`（键的作用域是接口，资源 id 差异交给 `request_hash`）。TTL 24 小时，过期行在同键重新占用时物理删后重插，**不做定时清理任务**。

三段式，各自职责不重叠：

```
IdempotencyFilter      → 包装请求/响应（自己存 byte[]，可重复供流）+ finally 收尾
IdempotencyInterceptor → 校验头 / 归一化 path / 查-占位-回放（租户与登录态此时已写好）
IdempotencyService     → 表操作唯一实现：tryAcquire / complete / release
```

为什么不能只用一个 AOP 切面：回放要**逐字节**返回首次响应，只有缓存 wrapper 拿得到原始字节；而切面拿不到「响应写完」这个时机。

## 顺手修掉的一个真坑

首跑 e2e 时**所有带 body 的写接口全 500**（`Required request body is missing`）：一开始用 Spring 的 `ContentCachingRequestWrapper` 在 `preHandle` 里读 body，它**只记录不重放**，下游 `@RequestBody` 拿到空体。改成自己实现的 `CachedBodyRequestWrapper`（存 `byte[]`、每次重新供给流、重写 `getContentLength`），并加单测反向证明「先读哈希再读流，两次都完整」。

第二个坑更隐蔽：`application.yml` 里全局配了 `logic-delete-field: deleted`，`delete(wrapper)` 被改写成 `UPDATE ... SET deleted = 1`——行没消失、`status` 仍是 0，`selectOne` 又自动补 `deleted = 0` 查不到。于是「插入撞唯一键」与「回查为空」同时成立，同一行永久卡在 `status=0`。**本表的物理删只走 `@Delete` 注解方法**，并加单测 `releaseNeverUsesLogicalDeleteWrapper` 守门。

## H5 侧

`src/utils/idempotency.ts` 把「一次用户意图」钉成同一个键：`order:checkout` / `pay:{id}` / `refund:{id}` / `coupon:claim:{id}` 各自复用，10 分钟过期换新；`api.ts` 的 `postIdempotent` 统一带键，四种结局分别处理——

- 成功、业务失败 → **作废键**（下次点击是新操作）
- 409（进行中 / 键复用）、网络错误 → **保留键**（重试仍是同一次操作）

下单 / 支付 / 申请售后 / 领券四个入口全部改用，页面不再自己拼 header。

## 验收

| 层 | 结果 |
|---|---|
| 后端单测 | **2250** 全绿（幂等 46 例）；JaCoCo 门槛过 |
| 定向幂等单测 | Keys 12 / Service 12 / Interceptor 9 / Filter 7 / WebMvcConfig 6 = **46** |
| 第 64 套 e2e | `scripts/idempotency_e2e.py` **65 项全通过** |
| 全量回归 | `ci-e2e.sh` **64 套** |
| H5 | lint / `vue-tsc` / vitest **314** / build 全绿 |
| 管理端 | 本期无页面改动，四项照跑防误伤 |
| 真机 | H5 下单实测：库里落一行 `status=1`、`http_status=200`、回放体 233 字节，只生成 1 张订单 |

## 不做（记在案）

- 幂等键的管理端查询页（排障直接查表更快）；
- 与限流联动（同键高频在前置层掐掉）；
- 响应体 > 32KB 的压缩存储；
- 幂等键用于异步任务（M88 的任务台账是另一套）。

## 升级注意

- `V66` 只建一张表、无回填；老客户端不带键，行为一行不变。
- 幂等表故障时**放行**（只 warn）：辅助表绝不能阻塞交易。
- 24 小时 TTL 后同键可重新占用；要手工清理就 `DELETE FROM sys_idempotency WHERE expire_at < NOW() - INTERVAL 7 DAY`。
