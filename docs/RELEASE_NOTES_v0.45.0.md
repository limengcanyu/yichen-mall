# 易宸商城 YiChen Mall v0.45.0 · 本地缓存统一与防击穿

## 一句话

M48-1/2/3 三个本地缓存收敛成一份 `LocalTtlCache`，并加上 single-flight：TTL 到期瞬间 50 个并发只查 1 次库（旧行为是 50 次），次数从「等于并发数」变成「等于 TTL 窗口数」。

## 做了什么

1. **新增 `framework/cache/LocalTtlCache<K, V>`** —— 把「TTL + 容量（超限先清过期、仍超限整体清空）+ `invalidate` + `peek`/`put` + `enabled`」收敛成一份实现，替掉三份复制粘贴。
2. **防击穿（single-flight）** —— 同一 key 用 per-key `ReentrantLock` + 双重检查：只有一个线程去加载，其余等待后直接读。不追求严格 single-flight（极端竞态最多多查一次），不引 Caffeine。
3. **失效与加载的竞态**（实现时补的一个真缺陷）——写路径 `invalidate()` 时，若另一个线程已经在加载旧数据，它会把旧结果写回缓存，新分类/新计数要等下一个 TTL 才可见。现在 `invalidate()` 递增一个失效代数，加载线程拿到结果后比对代数，不一致就不写回（调用方仍拿到本次结果）。代价是一个 `AtomicLong` 的两次读。
4. **三个缓存改成薄壳** —— `CatalogCountCache` / `FlashSaleCache` / `CategoryTreeCache` 保留各自的 Spring 组件、配置项与业务注释，内部换成一个 `LocalTtlCache`；**公开签名、配置项名、默认值一位不动**，业务代码零改动。

## 实测

验收口径是「击穿计数」而不是吞吐——要验的是确定性的「同一 key 并发 miss 只查一次库」，与宿主机 CPU 无关。
（本轮宿主机被并行任务占满，load 20~80、单进程 java 300~500%，k6 读数不可采信。）

清空 `performance_schema.events_statements_summary_by_digest` → 50 线程对 `GET /api/mall/categories` 连压 75 秒 → 回读 `pms_category`：

| 指标 | v0.43.0 | v0.45.0 |
|------|---------|---------|
| 总请求 | 2,151,339（3 分钟 k6） | 127,489（75 秒） |
| `pms_category` 次数 | 50（= VU 数） | **2（= TTL 窗口数）** |
| 单窗口次数 | 50 | **1** |

生产 1000 QPS 时，旧行为每次 TTL 到期会把约 1000 条全表查询同时放给 MySQL；现在是 1 条。

## 顺带收口（判定「不做」）

基线 §6 第 4 项「`pms_sku` 明细取数」评估后**不做**：那两次查询是取价的必要成本（列表按 `spu_id IN` 取本页 20 个 SPU 的全部启用规格，因为「最低成交价」要看每个 SKU 是否命中活动，只取最低原价那一行会算错）；合并进分页 SQL 会把 M31 的「唯一取价表达式」拆成两份、破坏 M48-1 的「计数不带排序」。收益（省一次 1 ms 的 IN 查询）与风险不匹配。至此基线 §6 的优化优先级只剩第 5 项（横向扩实例）。

## 附带修复：订单列表商品图坏图

v0.44.0（M47-1）给管理端「订单管理」的订单信息列加了 34px 商品缩略图，只处理了「没有图」，没处理「有图但取不到」：演示商品的 `mainImage` 是 H5 容器内的 `/goods/*.svg`，管理端站点没有该资源，nginx 的 SPA catch-all 会把请求回成 `index.html`（HTTP 200 但内容是 HTML），`<img>` 解码失败就是破图。

`Orders.vue` 补 `badThumbs`（按 URL 记忆）：加载失败即切首字占位，与评价页 `Comments.vue` 同一套做法——这条坑原本只在评价页解决过，订单页 M47-1 漏了。只改前端，管理端 307 例与 `npm run build`（含 `vue-tsc --noEmit`）全绿。

## 升级提示

- **无数据库变更**，无需迁移。
- 配置项零变化：`yichen.mall.catalog.count-cache-seconds` / `flash-sale.cache-seconds` / `category.tree-cache-seconds`（及对应 `*-size`）仍然有效，`<=0` 仍表示关闭缓存回到旧行为。
- 三个缓存的行为语义与 v0.43.0 完全一致，唯一差异是「TTL 到期时不再并发查库」。

## 测试

- 新增 `LocalTtlCacheTest` **12 例**，含「8 线程同时 miss → loader 只被调用 1 次」和「加载期间失效 → 旧值不写回」两个竞态用例。
- 三个旧缓存测试文件（9 + 7 + 7 例）**一行未改**仍然全绿——这是重构没动口径的直接证据。
- 后端单测 1095 → **1108**（+11 缓存单测 +1 失效竞态；另有对方 v0.44.0 的 1 例）；`mvn -B clean verify` BUILD SUCCESS，JaCoCo 门槛未破。

## 文档

- 设计：`docs/设计_M48-4-本地缓存防击穿.md`
- 性能：`docs/性能基线_2026-12-24.md` §10（含「为什么这轮没用 k6」的口径说明）
