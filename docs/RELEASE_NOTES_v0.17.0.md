# 易宸商城 YiChen Mall v0.17.0

> 收藏与浏览足迹：把「想买没买」的商品接回来。收藏幂等、足迹每人 200 条写时裁剪，价格与列表同口径，下架商品保留置灰不丢用户数据。

## 亮点

- **收藏是幂等的**：同一个会员重复点同一个商品不会报错也不会重复计数，靠唯一键 `uk_favorite_user_spu(user_id, spu_id, deleted)` 在并发下兜底，服务层吞掉 `DuplicateKeyException` 按「已收藏」返回；接口每次都回 `favorited` 与当前 `favoriteCount`，前端不需要自己维护计数。
- **唯一键带 `deleted`，取消后能重新收藏**：逻辑删除的行仍占着 `(user_id, spu_id, 1)`，重新收藏会插入新行 `(user_id, spu_id, 0)`，历史行为保留可追溯；这也是为什么 `upsert` 不能把老行 `deleted` 改回 0。
- **足迹是「留一条、刷时间」而不是流水账**：`ON DUPLICATE KEY UPDATE viewed_at = NOW(), view_count = view_count + 1`，一个人在同一个商品上永远只有一行，列表按最近浏览倒序，`viewCount > 1` 时才在页面上显示「看过 N 次」。
- **200 条上限在写入时裁剪，不引入定时任务**：每次上报后执行一条 `UPDATE ... id NOT IN (派生表取最近 200 条)`，MySQL 不允许 `DELETE` 子查询直接引用同表，所以派生表包了一层；按 `viewed_at DESC, id DESC` 兜底，同一秒内多条也裁得稳。
- **价格不另算一套**：收藏/足迹列表的 `price` 来自新增的 `SkuMapper.selectMinPrices`（`MIN(price) GROUP BY spu_id`），口径与 `SpuService.MIN_PRICE_SQL` 完全一致——列表页显示 3999，收藏里就不会冒出 3899。
- **下架与删除都保留，只置灰**：SPU 下架时列表照常返回并带 `onSale=false`；SPU 被逻辑删除时返回「商品已失效」占位行，前端仍能点「取消收藏」清掉。用户数据不因商家改状态而静默消失。
- **足迹只记上架商品**：`record` 遇到下架/不存在直接返回 `recorded=false`，不落库也不报错——前端是 fire-and-forget，翻到老链接不该弹错误。
- **只服务登录会员**：游客调用 7 个接口一律 `code 1000` 业务错误，H5 在游客态不发请求、直接给登录引导，避免 401 触发令牌降级提示。

## 接口

- `POST /api/favorites/{spuId}` —— 加入收藏（幂等），返回 `{spuId, favorited, favoriteCount}`
- `DELETE /api/favorites/{spuId}` —— 取消收藏，本来没收藏也返回成功
- `GET /api/favorites/status?spuId=` —— 详情页按钮点亮状态 + 收藏总数
- `GET /api/favorites?pageNo=&pageSize=` —— 我的收藏分页，按收藏时间倒序，带 `price/status/onSale/favoritedAt`
- `POST /api/footprints/{spuId}` —— 记录一次浏览，返回 `{spuId, recorded}`
- `GET /api/footprints?pageNo=&pageSize=` —— 我的足迹分页，按最近浏览倒序，带 `viewedAt/viewCount`
- `DELETE /api/footprints` —— 清空足迹，返回 `{cleared}`

## 前端

- 商品详情：底部操作栏最左加心形收藏按钮（会员进页查状态即点亮，点击切换并 toast；游客点击弹「登录后收藏 / 去登录」），进页后静默上报足迹。
- 详情页操作栏原为 `position: absolute`，长页要滚到底才看得到「加入购物车」，改为 `fixed` + 居中限宽（`max-width: 430px`），与手机框对齐。
- 新增「我的收藏」页：最低价、已售、已下架置灰与角标、取消收藏二次确认、加载更多、未登录态与空态。
- 新增「浏览足迹」页：按天分组（今天 / 昨天 / 12月18日 / 跨年带年份）、「看过 N 次」、清空二次确认并回落条数、头部提示「只保留最近 200 条」。
- 我的页在「全部订单」下方新增「我的收藏」「浏览足迹」两个入口；顺手修正页脚长期写死的 `v0.6.0` 版本号。

## 验证

- 后端 414 项单测（+13：收藏幂等/唯一键冲突/不存在商品/非法 ID/取消/状态/分页合并，足迹上架才记录/下架与删除跳过/非法 ID/分页/清空/裁剪上限），Spotless / Checkstyle 0。
- H5 136 项单测（新增 `favorite.spec.ts` 14 项：日期键补零与非法值、今天/昨天/同年/跨年分组、时间缺失不丢数据、收藏与足迹文案、下架判定），`vue-tsc` 与 lint 通过；管理端 62 项不受影响。
- 9 套 e2e 全绿，新增 `scripts/favorite_e2e.py` **47 项**：游客 7 个接口全被拒、收藏幂等与计数、列表倒序与最低价、取消后可重新收藏、会员之间隔离、足迹累加 `viewCount`、下架不记录但已记录保留置灰、清空不影响收藏、**SQL 直插 205 条后上报一次验证写时裁剪到 200 条且最新在首位**、库里 `deleted` 与 `view_count` 核对。
- 真实页面走查：详情页「已收藏 / 取消后 toast」两态、收藏列表（含下架置灰）、足迹按天分组、我的页两个新入口、游客态登录引导。

## 兼容性

- 新增迁移 `V18__favorite_footprint.sql`（两张新表，不改既有表），Flyway 启动自动执行。
- 7 个接口全部为新增，仅作用于当前登录会员自己的数据；`/api/admin/**` 与公开浏览接口不受影响。
- 不做：降价/到货提醒、收藏分组与分享、足迹筛选与报表、管理端收藏页、游客本地收藏、跨设备合并、ES 搜索。
- 版本接口 `/api/ping` 返回 `pong @ yichen-mall v0.17.0`。
