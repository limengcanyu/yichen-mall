# ARCHITECTURE.md — 架构设计

## 总体路线

**模块化单体**（Modular Monolith），不使用微服务。模块边界即未来的拆分线；开源初期用户最看重"快速跑起来"。预留多租户但不实现。

## 技术栈

| 层次 | 选型 | 备注 |
|------|------|------|
| JDK | Java 17（`maven.compiler.release=17`） | 本机运行 JDK 25 |
| 框架 | Spring Boot 3.5.16 | 非 spring-boot-starter-parent，自定义 parent |
| ORM | MyBatis-Plus 3.5.19 | 分页需另引 `mybatis-plus-jsqlparser` |
| 数据库 | MySQL 8.4，库名 `yichen_mall` | utf8mb4；连接池 Hikari 显式配置 max 20 / min 5 / 建连 3s / 校验 2s（默认只有 10 连接、30s 超时，并发 e2e 与压测会排队） |
| 缓存 | Redis 7 | M2 购物车开始使用 |
| 认证 | JWT（jjwt 0.13.0）+ BCrypt（spring-security-crypto） | 无状态 |
| 前端 | Vue 3 + TS（已实现） | 管理后台 Element Plus、买家前台 H5 用 Vant 4 |

## 模块与依赖方向

```
yichen-mall-common  ←  yichen-mall-framework  ←  yichen-mall-system / yichen-mall-product / yichen-mall-trade / yichen-mall-payment / yichen-mall-member / yichen-mall-comment
yichen-mall-trade 依赖 yichen-mall-product（SKU 库存 SQL）；yichen-mall-payment 依赖 yichen-mall-trade（订单状态机与 Mapper）；yichen-mall-member 依赖 trade（游客数据迁移）；yichen-mall-comment 依赖 product/trade/member（评价校验与展示）。方向单向无循环。
                                            └────────────┬────────────┘
                                                      yichen-mall-server（启动聚合）
前端独立模块：yichen-mall-admin-ui（8082）、yichen-mall-app-ui（8083），经 nginx 反代 /api 到 app。
```

- `yichen-mall-common`：纯 Java 零依赖，禁止引入 Spring
- `yichen-mall-framework`：技术组件（安全、MyBatis-Plus、Web 配置），不含业务
- 业务模块：`entity / mapper / dto / service / controller` 分包
- `yichen-mall-server`：唯一入口，`application.yml` 在此模块

## 请求链路

```
HTTP → AuthInterceptor（JWT 校验，写 LoginContext）
     → Controller（参数校验 @Valid）→ Service（业务+事务）→ Mapper（MyBatis-Plus）
     → GlobalExceptionHandler（BizException → R.fail；未知异常降级"系统繁忙"，不泄堆栈）
```

## 统一响应

```json
{"code": 0, "msg": "成功", "data": {...}}
```

错误码段位：`0` 成功；`4xx` 客户端错误；`5xx` 系统错误；`1000+` 各业务域业务错误。分页统一 `PageResult{total, records}`。

## 鉴权设计

- 登录：`POST /api/auth/login`（公开）→ BCrypt 校验 → 签发 JWT（sub=userId，claim username/role，HMAC-SHA256，默认 120 分钟）；`PUT /api/auth/password` 支持管理员在线改密（校验原密码，`/api/auth/**` 登录之外仅 ADMIN）
- 其他 `/api/**` 请求带 `Authorization: Bearer <token>`，由 `AuthInterceptor` 校验并写入 `LoginContext`（ThreadLocal，afterCompletion 清理）
- 新增公开接口必须在 `WebMvcConfig#addInterceptors` 的 excludePathPatterns 放行
- JWT 必带 `role` 声明（ADMIN/MEMBER/GUEST）；**缺少 role 的令牌一律 401 拒绝**（不再默认当 ADMIN，避免权限提升），存量旧令牌早已过期
- 前端两个 UI 的登录态判断均解析 JWT `exp`：过期即清理本地令牌并视为未登录；解析失败保守放行、由后端 401 兜底
- JWT 密钥：配置项 `yichen.mall.jwt.secret`，支持环境变量 `JWT_SECRET` 覆盖

## 数据库表（schema：`yichen-mall-server/src/main/resources/db/migration/V1__init_schema.sql`，由 Flyway 迁移）

| 表 | 说明 | 关键字段 |
|----|------|----------|
| sys_user | 管理端用户 | username（uk + tenant_id）、password(BCrypt)、status、deleted |
| pms_category | 商品分类 | parent_id（树）、sort、status |
| pms_spu | 商品 SPU | category_id、name、sub_title、main_image、status(0 下架/1 上架)、sold_count（销量，已付款件数）、spu_no（业务编码，V32，可空、创建后不可改）；索引 `idx_category`、`idx_mall_sales(tenant_id,status,deleted,sold_count,id)`（V5）、`idx_spu_no(tenant_id,spu_no)`（V32，**非唯一**：逻辑删两次同名不撞键，唯一性由 `SpuNoService` 现查保证） |
| pms_sku | 商品 SKU | spu_id、price(DECIMAL 10,2)、stock/locked_stock（可用/锁定）、attributes(JSON)、sku_no（业务编码，V32，可空、以 `{spuNo}-` 为前缀）；索引 `idx_sku_no(tenant_id,sku_no)`（V32，非唯一，同上） |
| pms_spu_image | 商品图片（M49） | spu_id、url（`http(s)://` 或站内相对路径 `/`，≤512）、type(1 相册 2 详情图)、sort_no（同类型内从 0 升序，= 数组下标）；索引 `idx_spu_type_sort(spu_id,type,sort_no)`；**不建带 `deleted` 的唯一键**（删两张再插会撞键），`sort_no` 连续性由 `SpuImageService.replace` 保证；相册 ≤9、详情图 ≤20，读写只有 `SpuImageService`，列表接口不下发 |
| oms_order | 订单主表 | order_no(uk)、user_id、total/pay_amount、refunded_amount、status、pay/cancel/finish_time（finish_time 为确认收货时间，售后期限锚点）、ship_time（发货时间，自动确认收货起算点）、ship_company（承运商，≤32 字）、ship_no（运单号，去空白转大写 4–64 位）、freight_amount（运费快照，V23）、refunded_freight（已退运费，整单退款时条件更新置为运费额）、promotion_id / promotion_name / promotion_amount（活动快照，V24，历史单为空 / 0）、points_used / points_amount / earned_points（积分扣减与获得快照，V26，默认 0）；两列可空，与状态/ship_time 同一条 `shipOrder` UPDATE 原子写 |
| oms_order_item | 订单明细 | order_id、sku_id、SKU 名称/价格下单快照、quantity |
| oms_order_package | 发货包裹（M20） | order_id、order_no、package_no(uk，`{orderNo}-P{seq}`)、seq、company、tracking_no、item_count、ship_time、remark、operator；索引 `idx_order(order_id,seq)`；一单多包裹，首包裹与订单状态/`ship_time` 同事务写入，追加包裹不改订单 |
| oms_order_package_item | 包裹明细（M20） | package_id、order_id、order_item_id、sku_id、quantity + 审计列；索引 `idx_package(package_id)`、`idx_order_item(order_item_id)`；累计已发件数按本表按行汇总现算 |
| oms_refund | 退款单（M11 / v2 扩字段） | refund_no(uk)、order_id、order_no、user_id、refund_type(1仅退款/2退货退款/3换货)、amount、item_count、quantity_total、reason、status(0待审核/1已退款/2已拒绝/3已撤销/4待买家退货/5待商家收货/6待商家补发/7换货完成/8待买家补款)、order_status_before、reject_reason、channel、channel_refund_no、return_company、return_tracking_no、return_time、receive_time、receive_operator、reship_company、reship_tracking_no、reship_time、diff_amount、diff_refund_no、diff_refund_time、diff_direction(1退差价/2补收差价)、diff_pay_time、apply/audit/refund_time、operator；索引 `order_id`、`(user_id,status,id)`、`(status,id)`；退款流水直接落本表，不写 oms_pay_record |
| oms_refund_pay | 补款单（M18） | pay_no(uk，`{refundNo}P`)、refund_id、refund_no、order_id、order_no、user_id、channel(mock/offline/…)、amount、status(0待支付/1已支付/2已关闭)、payer_note、pay_time、callback_body；索引 `(refund_id,status)`；只服务换货补收差价，不改订单状态、不写 oms_pay_record |
| oms_refund_item | 售后明细（M12） | refund_id、order_item_id、sku_id、sku_name、sku_price、quantity、amount；`order_item_id` 用于累加已退件数，同单一次申请内按 SKU 去重；M16 加 `exchange_sku_id / exchange_sku_name / exchange_sku_price`（换货目标 SKU 快照，NULL = 原样换） |
| oms_pay_record | 支付记录（M3） | pay_no(uk)、order_id、channel(mock/wechat/alipay)、amount、status(0待支付/1成功/2失败/3已关闭)、pay_time、callback_body |

补充表：`sys_banner`（首页运营位，V4__sys_banner.sql，`title`/`subtitle`/`image_url`/`link_type`/`link_target`/`sort`/`status`，索引 `(status,sort)`；只决定首页展示什么，不含券/秒杀等交易规则）；`pms_stock_log`（库存流水，V3__stock_log_and_sold_count.sql，`sku_id`/`change_type`/`change_qty`/`locked_qty`/`stock_after`/`locked_stock_after`/`order_no`/`operator`/`remark`，索引 `(sku_id,id)`、`order_no`）；`ums_member` / `ums_member_address`（会员与地址簿，04_member.sql）、`mkt_freight_rule`（运费规则，V23__freight.sql，`name`/`free_threshold`/`base_fee`/`sort_no`/`enabled`，`uk_freight_rule_name(tenant_id,name,deleted)` + `idx_freight_rule_enabled`；单店一条主数据，生效规则取启用项中 `sort_no,id` 最小）、`mkt_coupon` / `mkt_user_coupon`（优惠券模板与用户券，V17__coupon.sql；V29__point_exchange.sql 给用户券加 `source`（1 领取 / 2 兑换）与 `exchange_points`（兑换花费积分快照））与 `mkt_point_exchange`（积分兑换配置，V29__point_exchange.sql，`coupon_id`/`points`/`sort_no`/`enabled`；只回答「多少分换哪张券」，券的面额/门槛/有效期/发行量仍由 `mkt_coupon` 管；同一张券只允许一条配置，唯一性由 Service 校验、不建带 `deleted` 的唯一键；每人每券 1 张沿用 `uk_user_coupon`，领取与兑换共享额度）、`mkt_flash_sale` / `mkt_flash_sale_item`（限时折扣活动与规格促销价，V25__flash_sale.sql；`enabled + 时间窗` 决定生效，成交价 = MIN(促销价, 原价)，同 SKU 同时只允许一条生效活动，唯一性由 Service 校验、不建带 `deleted` 的唯一键）、`mkt_promotion` / `mkt_promotion_tier`（店铺级阶梯满减与档位，V24__promotion.sql；`enabled + 时间窗` 决定是否生效，1~5 档，命中取「门槛不超过商品额的最高档」，一单只命中一条活动的一档；唯一性由 Service 校验，不建带 `deleted` 的唯一键）、`ums_member_level` / `ums_point_account` / `ums_point_log`（会员等级模板、积分账户与流水，V26__member_points.sql；等级按成长值现算不落会员表，账户一人一行 `uk_point_account_member`，下单只冻结 `locked_points`、支付成功才扣减并发放，流水 type 1 获取 / 2 抵扣 / 3 退回 / 4 扣回 / 5 评价奖励（M33 起） / 6 签到奖励（M34 起） / 7 积分兑换（M35 起））、`pms_comment`（商品评价，05_comment.sql，`order_item_id` 唯一约束、评分/图片/匿名/审核状态/商家回复；`reward_points` 记该条评价实际发放的积分快照，V27__comment_reward.sql，0 表示未奖励、历史不回填；SPU 的 `score`/`comment_count` 随审核实时重算）、`mkt_comment_reward_rule`（评价奖励规则，V27__comment_reward.sql，`name`/`base_points`/`image_points`/`sort_no`/`enabled`；单店一条主数据，生效规则取启用项中 `sort_no,id` 最小，奖励 = 文字 + 带图额外、只看有无图不看星级）、`mkt_sign_in_rule`（签到规则，V28__member_sign_in.sql，`name`/`base_points`/`cycle_days`/`cycle_bonus`/`sort_no`/`enabled`；单店一条主数据，生效规则取启用项中 `sort_no,id` 最小，奖励 = 基础 + 满一轮额外）与 `ums_member_sign_in`（签到记录，V28__member_sign_in.sql，`member_id`/`sign_date`/`continuous_days`/`base_points`/`bonus_points`/`reward_points`，`uk_sign_in_member_date(tenant_id,member_id,sign_date)` 保证「每人每天一行」、重复签到由数据库兜底；`sign_date` 为 `Asia/Shanghai` 自然日，连续天数只查昨天一条）、`oms_return_trace`（退货物流轨迹，V30__return_logistics.sql，`refund_id`/`refund_no`/`node_time`/`status_code`/`description`/`location`，`uk_return_trace_node(refund_id,node_time,status_code)` 让渠道重复节点 `INSERT IGNORE` 天然幂等、`idx_return_trace_refund(refund_id,node_time)` 供详情查询；同时给 `oms_refund` 加 `return_trace_synced_at` 作为节流锚点；**刻意不复用 `oms_ship_trace`**：那张表的唯一键与查询维度都绑 `package_id`（一单多包裹），退货是「一售后单一条退货物流」，物理隔离、口径共用；可查条件 = `refund_type ∈ (2,3)` 且 `return_tracking_no` 与 `return_time` 均非空，终态取 `receive_time` 非空（商家收货）而非 SIGNED 节点）。

通用约定：所有业务表带 `tenant_id BIGINT DEFAULT 0`（0=平台自营）、`created_at/updated_at`（DB 维护）、`deleted`（MyBatis-Plus `@TableLogic` 逻辑删除）。表名前缀：sys_ 系统、pms_ 商品、oms_ 订单、ums_ 会员。

**已知取舍：唯一索引不含 `deleted`。** `sys_user.username`、`ums_member.phone`、`pms_comment.order_item_id` 等唯一键都是「全表唯一」，删除一条记录后同名/同手机号/同订单明细不能再次写入。这是有意为之：账号与手机号永不复用的语义更安全，也避免 `(phone, deleted)` 这类复合键让「删除多条同手机号」失败。若将来业务确实需要复用（如商品编码），改法是把唯一键改成 `(业务键, deleted)` 并把 `deleted` 从 0/1 换成删除时间戳（0 表示未删除），需配套迁移脚本。

## 订单状态机（M2）

```
待支付(0) ──支付──→ 已支付(1) ──发货(管理端)──→ 已发货(2) ──确认收货──→ 已完成(3)
    └──用户取消/超时(默认30分钟,定时轮询)──→ 已取消(4)（回补库存）
```

校验规则集中在 `OrderStatus#checkTransitTo`，Service 层必须用订单实际状态做校验。落库一律走 `OrderMapper.transitStatus` 条件更新（`WHERE status = 原状态`）：受影响行数为 0 视为并发冲突（已被支付/取消抢先），禁止用 `updateById` 整行覆盖。订单号由 `OrderNoGenerator` 生成（`Y` + 毫秒时间 + 5 位自增序号），`uk_order_no` 冲突时换号重试最多 3 次。库存流转见 API.md「库存模型」。

## 支付设计（M3）

- **支付单独立于订单**：一次支付请求一条 `oms_pay_record`；同订单已有待支付记录则复用，避免重复支付单堆积
- **渠道策略**：`PaymentChannel` 接口（prepay/parseNotify），按 channel 字段路由到 Spring Bean（mock/wechat/alipay），新增渠道不改主流程
- **确认幂等**：已成功支付单重复确认直接返回成功，不重复扣库存；订单已取消/超时 → 支付单落「已关闭」并拒绝
- **支付单状态条件更新**：`oms_pay_record` 的状态只由 `PayRecordMapper.markSuccess` / `markClosed`（`SET status=? WHERE id=? AND status=0 AND deleted=0`）推进，禁止 `updateById` 整行覆盖。0 行时回查现值：已成功即幂等返回（`resultOf(fresh)`），其余抛 `IllegalStateException` 让事务连同订单状态一起回滚——与 `OrderMapper.transitStatus` 同一套抢权语义
- **支付成功驱动**：`PaymentService.doConfirm` 先以条件更新抢占订单状态（待支付 → 已支付），失败则关闭支付单；成功后 `locked_stock` 转正式扣减，扣减失败抛非业务异常回滚整个事务
- **webhook**：`POST /api/payments/notify/{channel}` 拦截器放行，验签在渠道实现内（MOCK 签名覆盖 `payNo|amount|timestamp|nonce`），服务层再做金额一致、时间戳 300 秒窗口与 `nonce` 去重（`NotifyReplayGuard`，Redis SETNX）

## 部署拓扑（M4）

`./scripts/dev.sh start`（= `docker compose up -d --build`）一键启动六个服务：

```
浏览器 → web(nginx:80, 宿主 8082) ─┬─ 静态资源：yichen-mall-admin-ui 构建产物
                                  └─ /api/* 反代 → app(Spring Boot:8081, 宿主 8081)
                                        ├─ mysql:3306（宿主 13306，Flyway 启动时迁移建表）
                                        └─ redis:6379（宿主 16380）
浏览器 → app-ui(nginx:80, 宿主 8083) ── 买家前台 H5 构建产物，/api 同样反代 app
app → s3(RustFS:9000, 宿主 9000/9001) ── 商品图片，S3 协议（可切 MinIO）
```

- **启停只有一套**：`scripts/dev.sh` 封装 docker compose（start / stop / down / restart / rebuild / status / logs / clean），不再有宿主机 java / vite 的第二套流程
- `Dockerfile`：Maven 多阶段构建后端；`Dockerfile.web` / `Dockerfile.app`：Node 构建 + Nginx 托管前端
- **app 容器非 root 运行**：入口脚本 `docker/entrypoint.sh` 以 root 起、把 `/app/uploads` 卷 chown 给 `mall`（uid/gid 10001）后用 `gosu` 降权，PID 1 为 `mall` 的 java 进程；compose 加了 `security_opt: no-new-privileges`。web / app-ui 沿用 `nginx:alpine`（master 绑 80 需 root，worker 已是 nginx，只发静态文件）
- app 通过 `/api/ping` 健康检查，web / app-ui 用 `depends_on: service_healthy` 等待，避免首屏 502
- demo 模式 MySQL/Redis 无密码、全部端口绑 127.0.0.1；生产需改绑地址+设密码+覆盖 JWT_SECRET
- 前端热更新（可选）：`yichen-mall-admin-ui` 内 `npm run dev`（5174，Vite 代理 /api → 8081），`yichen-mall-app-ui` 为 5175

## 购物车存储（M2）

Redis Hash：`yichen:cart:{userId}` → field=skuId，value=数量。加购累加数量；下单后移除已购项；列表时自动清理失效 SKU。每次读写都会刷新 30 天 TTL（滑动过期），长期不活跃的购物车由 Redis 自动回收。

## 多租户隔离（M39）

1. 业务表统一 `tenant_id BIGINT DEFAULT 0`（0=平台自营），`MybatisPlusConfig` 装 `TenantLineInnerInterceptor`，所有查询/更新/删除自动追加 `tenant_id = ?`，插入时自动补列（实体已显式 set 则跳过）；忽略表里有 `sys_tenant`（租户清单本身不属于任何租户）
2. 租户取值来自 `TenantContext`（ThreadLocal，默认 0，`call(id, supplier)` / `run(id, runnable)` 支持嵌套并复原进入前值）；**业务代码不再写 `DEFAULT_TENANT_ID` 常量，一律 `TenantContext.getTenantId()`**
3. 来源是 JWT 的 `tid` claim：`AuthInterceptor` / `OptionalAuthInterceptor` 解析后 set，请求结束 clear；老令牌没有 `tid` 时按 0 处理。登录失败限流 key 带租户维度 `yichen:login:fail:{tenantId}:{scope}:{account}:{ip}`
4. `sys_tenant`（V31）是店铺清单：`code` 全表唯一且统一小写，`id = 0` 固定为 `plat`「易宸商城（平台自营）」；`TenantDirectory`（framework，JdbcTemplate 直查绕开租户插件）负责 `requireEnabled(code)`（不存在与停用同一句「店铺不存在或已停用」）与 `enabledTenantIds()`
5. 登录入口（管理端与会员端）先按 `tenantCode` 解析租户，再 `TenantContext.call(tenantId, ...)` 执行账号校验与签发；`sys_user` / `ums_member` 的唯一键带 `tenant_id`，同一用户名/手机号可在不同店各注册一次
6. 定时任务（订单超时关闭、自动确认收货）遍历启用租户逐个执行，并在每个租户内 `TenantContext.call`，避免只跑平台自营
7. 店铺管理只对平台超管开放（`TenantService.requirePlatformAdmin()`：令牌 `tid != 0` 一律 403「仅平台超管可管理店铺」）；停用店**不撤已签发令牌**，按 2 小时有效期自然过期
8. 新店主数据由 `TenantBootstrapService` 幂等播种 7 类（分类/运费/等级/签到/评价奖励/售后原因/满减），走各业务服务写入入口而不是裸 SQL；`initialized` 以运费规则是否存在判定
9. 支付/订单服务面向接口编程，为拆分留缝；按店铺拆库/拆部署仍是 v2（见 RELEASE_NOTES_v0.32.0 的「明确不做」）

### 买家侧选店（M40）

10. **租户来源 = 令牌优先、请求头兜底**：`OptionalAuthInterceptor` 解析出可用令牌就直接 return（`tid` 即租户，请求头一律忽略，防跨店越权）；没有可用令牌才读 `X-Tenant-Code`，经 `TenantDirectory.requireEnabled` 校验后 set。`plat` 与不传等价，不存在/停用统一报「店铺不存在或已停用」，**不回退平台自营**。这样 `/api/mall/**` 全部公开接口一次性支持选店，商品/券/活动/积分等服务零改动
11. `TenantDirectory` 带本地缓存：编码 → 租户 60s（`CachedTenant` 的 info 可为 null，**缓存「不存在」防穿透**）、启用店铺列表 60s 独立缓存；`TenantService` 在新建/编辑/启停后 `invalidate()`，所以停用是立即生效的（e2e 用「停用后选店头立刻 400」锁住）
12. **购物车按店隔离**：Redis key 由 `yichen:cart:{userId}` 改为 `yichen:cart:{tenantId}:{userId}`；平台自营老 key 一次性迁移（`RENAMENX` 原子优先，新 key 已存在则逐条 `increment` 合并后删老 key），子店**不**回读老 key。游客 `clientId` 不按店签发——串车的根因是存储键而不是身份，同一设备仍是同一 `userId`
13. 会员是「店内会员」（`ums_member` 唯一键 `(phone, tenant_id)`），H5 换店强制弹确认并清会员态；店铺被停用时前端捕获业务码 → 清 `localStorage.yichen_shop` → 重拉列表重弹选店

### 平台超管跨店看板（M41）

14. **跨店聚合 = 逐店切换租户后复用单店算法**，不写 `GROUP BY tenant_id` 的大 SQL：`ShopDashboardService` 取全量店铺（含停用/到期），对每家店 `TenantContext.call(tid, ...)` 调 `DashboardService.metricsOf` + `statusCounts` + 退款/会员/在售商品计数。理由：① 租户条件由 `TenantLineInnerInterceptor` 追加，业务代码不出现手写租户过滤，将来租户模型改了不用回来改；② 每店数字与单店工作台**是同一段代码算出来的**，不是「口径对齐」；③ 代价是 N 次聚合，店铺量级是几十，可接受
15. **区间算术只有一份**：`DashboardRange`（`com.yichen.mall.dashboard` 包内 record）负责「左闭右开、只认 1/7/30、非法回落 7、`prevStart/prevEnd`」，单店与跨店共用；`DashboardService.label(days)` 是区间显示名唯一实现
16. **汇总行重算不平均**：`total.refundRate = 汇总退款额 / 汇总 GMV`、`total.aov = 汇总 GMV / 汇总付款单`；对各店比率求平均会得出假数字（一家大店零退款 + 一家小店退款率 50%）
17. 权限用 `TenantService.requirePlatformAdmin(String message)`（`tid != 0` → 403，文案可定制）；跨店看板**包含停用店铺**——「该不该恢复」本身要看它停用前的成交，所以停用只影响 `status` 字段
18. 排序在服务端固定 `GMV desc → 净 GMV desc → ID asc`，同额不因查询顺序抖动；管理端额外提供 GMV / 付款单 / 会员总数的本地重排，不再打接口

### 店铺生命周期（M42）

19. **到期判定只有一处**：`TenantDirectory.TenantInfo.active(now)` = `status == 1 && (expireAt == null || expireAt.isAfter(now))`。登录、`OptionalAuthInterceptor`（`X-Tenant-Code`）、`/api/mall/tenants`、`/api/mall/tenant` 全部复用它，Controller 与前端不得另写一套 `expireAt` 判断
20. **缓存事实、不缓存结论**：`codeCache` / `enabledCache` 里存的是「到期时间是几号」（事实），每次返回前用当前时钟过滤成「现在能不能用」（结论）。所以到期是**当刻生效**的——不用等 60s 缓存过期，也不依赖定时任务准点；`active()` 之所以是 record 上的方法而不是缓存里的布尔值，就是为了这一点
21. **巡检任务不是判据，只把事实写实**：`TenantExpireTask`（`yichen.mall.tenant.expire-check-ms`，默认 10 分钟）扫 `status = 1 AND id <> 0 AND expire_at <= now`，逐店 `UPDATE ... WHERE id = ? AND status = 1`；只有真改到行才 `invalidate()` 并 `log.info`，多实例并发下天然幂等。它的价值是让管理端列表与跨店看板上的 `status` 与真实一致，而不是拦住请求
22. **续期是唯一延长入口**：`POST /api/admin/tenants/{id}/renew` 起算 `max(now, 原到期)`、上限「现在 + 3650 天」、`enable` 默认 `false`（只延长不改状态）。不让人用编辑接口直接改 `expireAt` 冒充续期，是因为「续多久」与「要不要开门」是两个决定，混在一个字段里必然出现手滑恢复营业
23. **到期时间是运营字段**：`TenantView`（管理端）下发 `expireAt/expireDaysLeft/expiringSoon`，`ShopOptionView`（公开）只给 `code/name/platform`；`TenantExpiry`（`expired/daysLeft/expiringSoon`，阈值含等号）是「剩几天 / 是否临期」的唯一算法

### 隔离契约与静态门禁（M43）

M39~M42 把多租户铺开后，隔离正确性散落在几十个服务里。M43 把它收敛成 5 条硬契约，并做进 `yichen-mall-server` 的 `TenantIsolationRulesTest`（4 条静态规则，违反即 `mvn verify` 失败）：

24. **R1 租户条件只由插件追加**：业务 SQL/QueryWrapper 不写 `tenant_id`，也不写 `DEFAULT_TENANT_ID`，取值一律 `TenantContext.getTenantId()`。实测结论（M43 用 MySQL general log 抓过真实 SQL）：`TenantLineInnerInterceptor` 会改写语句里的**每一张表，包括相关子查询与 JOIN**，所以 M39 时代 SpuService 手拼 `AND i.tenant_id = ?` 是误判，只会让同一条件出现两次、并让契约失去单一来源。白名单只有 3 处：登录/选店链路（`AuthService`/`MemberAuthService`，需在上下文之外按租户定位账号）、跨店聚合（逐店 `TenantContext.call` 后走普通查询）、以及根本不在插件改写范围里的表达式
25. **R2 上下文生命周期成对**：请求入口 `set`、`afterCompletion` 里 `TenantContext.clear()` + `LoginContext.clear()`；**非请求线程**（定时任务、异步）必须 `TenantContext.call/run` 包住，且定时任务要遍历 `enabledTenantIds()` 逐店执行，不允许「只跑平台自营」
26. **R3 公开接口只读、只出非运营字段**：`/api/mall/**` 只做浏览与游客会话，跨店列表只对 `tid = 0` 开放，`expireAt` 这类运营字段在公开视图里一律不下发
27. **R4 平台级表极小化**：只有 `sys_tenant` 与 `flyway_schema_history` 进 `IGNORE_TABLES`；任何新业务表必须带 `tenant_id`（否则插件直接报未知列），新增平台级表必须显式登记忽略表并在 `TenantIsolationRulesTest` 里放行；禁止用 `@InterceptorIgnore` 单点关掉隔离
28. **R5 唯一键分两类**：「同店唯一」的键必须含 `tenant_id`（`sys_user`、`ums_member`、`uk_point_account_member`、`uk_sign_in_member_date` 等）；「全局唯一」的键（订单号、支付单号、售后单号）可不带租户，但生成器必须自带防撞（毫秒时间 + 进程内自增）并有插入重试


## 身份与登录安全

- **游客**：`POST /api/mall/guest` 下发 `clientId = 原始ID.HMAC-SHA256`（密钥复用 JWT secret），浏览器只持久化与回传；userId 由原始 ID 稳定哈希为负数。明文/被篡改的 clientId 一律当新游客，无法伪造他人购物车与订单。旧版明文 clientId 会在一次换发后自动升级
- **登录限流**：管理端与会员端按「scope + 账号 + IP」在 Redis 计数，连续失败 5 次锁 15 分钟（成功清零），超限返回 code 429；IP 取 `X-Forwarded-For` 首跳 → `X-Real-IP` → 直连地址。Redis 故障时放行，避免登录整体不可用

## 商品评价（M8）

- 订单状态为「已完成」后才可评价，评价挂在订单明细上（`order_item_id` 唯一约束 + 代码查重双保险），一条明细仅一次
- 昵称是提交时快照：会员显示昵称（缺省手机号脱敏）、`anonymous=true` 显示「匿名用户」、游客（负数 userId）显示「游客用户」
- 评分汇总只统计 `status=1`（显示中）：均分（1 位小数 HALF_UP）、各星级分布、好评率（≥4 星）、有图数；后台隐藏后实时重算并回写 `pms_spu.score`/`comment_count`
- 接口分层：`POST /api/comments` + `GET /api/comments/order/{orderId}`（登录）；`GET /api/mall/spus/{id}/comments` + `/comment-summary`（公开）；`GET /api/admin/comments` + `PUT /{id}/status|reply`（ADMIN）
- 图片经买家上传接口存对象存储，最多 3 张，前端 `accept=image/*` + 后端魔数校验双层防护

## 库存流水与销量（建议项 1）

- **流水是旁路**：`StockLogService.record` 在业务层调用（下单锁定、支付扣减、取消/超时回补、后台调库存），内部 try/catch + warn，写失败不回滚库存主流程——库存正确性靠 `pms_sku` 条件更新保证，流水只用于对账与追溯
- **快照口径**：每条流水记录变更量（`change_qty`/`locked_qty`）与变更后余量（`stock_after`/`locked_stock_after`），事后可直接还原任一时刻的库存状态，无需按时间累加
- **销量口径**：`pms_spu.sold_count` 只统计已付款件数，支付确认时按 SPU 聚合一次 `incrementSoldCount`；取消/超时不回退（销量表达「卖出去多少」，退货走售后不在 v1 范围）
- **查询**：`GET /api/admin/stock-logs` 按 SKU 或订单号倒序翻页；商品列表/详情统一输出 `soldCount`，前端只读取不计算

## 文件存储（M8）

- **抽象层**：`framework/storage/FileStorage` 接口 + `FileValidator` 公共校验，两套实现：
  - `MinioFileStorage`（默认，标准 S3 协议；compose 默认后端为 **RustFS**，亦可切 MinIO/OSS/COS）：`putObject` 上传，首次自动建桶并设公共读策略，返回 `public-url/bucket/object` 绝对地址；
  - `LocalDiskFileStorage`（零依赖回退）：落 `local-dir`，返回 `url-prefix/...` 相对地址，由 Spring 静态资源映射直出。
  切换只需改 `yichen.mall.storage.type`（local / minio），调用方无需改动。
- **上传接口**：`POST /api/admin/files/upload`（multipart，`file` + `subDir` 默认 goods，仅 ADMIN）用于商品图；`POST /api/files/upload`（任意登录角色，评价图 `subDir=comment`）用于买家评价图；配置见 `yichen.mall.storage.*`（type / local-dir / url-prefix / endpoint / public-url / access-key / secret-key / bucket / max-size-mb）。
- **安全**：扩展名白名单 + 文件头魔数校验（防改扩展名伪装）、UUID 重命名（防覆盖/路径穿越）、子目录字符清洗、5MB 上限。
- **前端接入**：管理后台「新增商品」主图用 Element Plus Upload 的 `http-request` 自定义上传，成功后把返回 URL 写入 `SpuCreateRequest.mainImage`。对象存储返回绝对 URL，前端 `<img>` 直接引用；local 模式下 Vite dev 与生产 Nginx 把 `/uploads` 代理到后端。
- **部署**：compose 增加中性的 `s3` 服务（默认镜像 `rustfs/rustfs:latest`，卷沿用历史名 `minio-data`）与 `app` 的 `STORAGE_*` 环境变量；`S3_IMAGE` / `S3_COMMAND` 可切换到 MinIO（`S3_IMAGE=minio/minio:latest S3_COMMAND='server /data --console-address :9001'`）；`STORAGE_PUBLIC_URL` 决定浏览器访问图片的域名，生产指向 CDN/自定义域名即可。

## 决策记录（ADR 摘要）

- **不用 Lombok**：本机 JDK 25 与 Lombok 兼容性风险，getter/setter 手写；后续如引入需全项目统一评估
- **不用微服务**：开源项目初期部署门槛要低
- **应用端口 8081**：8080 被本机另一项目 yichen-erp-admin 占用
- **支付主流程放 yichen-mall-payment**（依赖 yichen-mall-trade 单向）：M2 的 `OrderService.pay` 已迁移至此；`PUT /api/orders/{id}/pay` 保留为模拟支付快捷通道路由（实现在 PayController）
- **支付确认用 `@Transactional(noRollbackFor = BizException.class)`**：需在抛业务异常前持久化中间状态（如订单已取消时支付单落「已关闭」）时必须加，否则异常回滚会吞掉更新（M3 实测踩坑）
- **模拟支付先行**：真实支付依赖商户资质，M3 先用模拟支付跑通闭环
- **文件存储默认 RustFS（S3 兼容）、保留 local 回退**：对象存储是多实例/容器化部署的前提（图片不能依赖单机磁盘）。选 RustFS 而非 MinIO 作 compose 默认，是因为国内环境拉取 `minio/minio` 镜像经常受限，而 RustFS 同为 Apache-2.0、S3 兼容、镜像易获取；换 MinIO/OSS/COS 只改镜像与 endpoint 配置，后端代码零改动。`FileStorage` 双实现 + `FileValidator` 共用校验，避免规则漂移。选 minio 客户端 8.5.x 而非 9.x，API 稳定且与 Java 17 兼容性已验证
