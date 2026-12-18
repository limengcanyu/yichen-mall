-- 买家端列表读路径索引（M10-1 性能基线带来，证据见 docs/性能基线_2026-12-18.md）
--
-- 背景：首页「热销推荐」ORDER BY sold_count DESC, id DESC，
-- 改造前 EXPLAIN 为 type=ALL + Using filesort（5000 行全表扫 + 排序），
-- 慢查询排行第一（17.2ms/次、5 万次调用累计 876s）。
--
-- 索引设计：
--   (tenant_id, status, deleted) 是 MyBatis-Plus 租户插件与逻辑删除必然追加的三等值条件，放最左；
--   sold_count 承接排序，id 作为并列时的稳定次序（与 SELECT 的 ORDER BY 完全一致），
--   因此可以「反向索引扫描」直接取前 20 行，不需要 filesort；
--   同一个索引也覆盖分页 COUNT(*)，从「全表扫聚簇索引」降为「二级索引覆盖扫描」。
--
-- 不加的索引（避免无效写放大，理由见报告）：
--   pms_sku(spu_id, status, price) —— 实测 idx_spu 已命中，每次最多 3 行，filesort 代价可忽略；
--   pms_spu(tenant_id, status, deleted, category_id, id) —— 分类筛选实测走 idx_category + 主键回扫，
--   单分类 5000/12≈420 行，收益不抵一个额外索引的维护成本。
ALTER TABLE pms_spu
    ADD KEY idx_mall_sales (tenant_id, status, deleted, sold_count, id);
