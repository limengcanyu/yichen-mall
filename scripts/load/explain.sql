-- M10-1 读路径索引复核：逐条 EXPLAIN，把「用没用索引 / 扫多少行」变成证据
-- 用法：docker compose exec -T mysql mysql -uroot -D yichen_mall_perf < scripts/load/explain.sql
--
-- 注意：MyBatis-Plus 租户插件会自动追加 tenant_id=0、逻辑删除自动追加 deleted=0，
-- 所以下面的 SQL 与真实执行时一致，可以直接用 EXPLAIN 结论。

-- 1) 首页默认排序（上新）：买家端列表，等价 mallPage(sort=null)
EXPLAIN SELECT id, category_id, name, main_image, sold_count
FROM pms_spu
WHERE tenant_id = 0 AND deleted = 0 AND status = 1
ORDER BY id DESC
LIMIT 20;

-- 2) 首页热销：M9 新增路径，sort=sales
EXPLAIN SELECT id, category_id, name, main_image, sold_count
FROM pms_spu
WHERE tenant_id = 0 AND deleted = 0 AND status = 1
ORDER BY sold_count DESC, id DESC
LIMIT 20;

-- 3) 分类筛选 + 默认排序（按分类及其后代）
EXPLAIN SELECT id, category_id, name, main_image, sold_count
FROM pms_spu
WHERE tenant_id = 0 AND deleted = 0 AND status = 1
  AND category_id IN (9001, 9101, 9102, 9103, 9104)
ORDER BY id DESC
LIMIT 20;

-- 4) 深分页：第 200 页（offset 3980），已知 O(offset)
EXPLAIN SELECT id, name FROM pms_spu
WHERE tenant_id = 0 AND deleted = 0 AND status = 1
ORDER BY id DESC
LIMIT 3980, 20;

-- 5) 关键字搜索：前导通配，预期全表扫（记录，不优化）
EXPLAIN SELECT id, name FROM pms_spu
WHERE tenant_id = 0 AND deleted = 0 AND status = 1
  AND name LIKE '%保温杯%'
ORDER BY id DESC
LIMIT 20;

-- 6) 详情：SPU 主键查询
EXPLAIN SELECT * FROM pms_spu WHERE id = 100001 AND deleted = 0;

-- 7) 详情：SKU 列表（按价格升序）
EXPLAIN SELECT * FROM pms_sku
WHERE tenant_id = 0 AND deleted = 0 AND spu_id = 100001 AND status = 1
ORDER BY price ASC;

-- 8) 列表页最低价：一次 IN 查 20 个 SPU 的 SKU
EXPLAIN SELECT * FROM pms_sku
WHERE tenant_id = 0 AND deleted = 0 AND status = 1
  AND spu_id IN (100001,100002,100003,100004,100005,100006,100007,100008,100009,100010,
                 100011,100012,100013,100014,100015,100016,100017,100018,100019,100020);

-- 9) 分类树：全量加载分类
EXPLAIN SELECT * FROM pms_category WHERE tenant_id = 0 AND deleted = 0;

-- 10) 下单时的库存条件更新（写路径，看是否主键命中）
EXPLAIN UPDATE pms_sku SET stock = stock - 1, locked_stock = locked_stock + 1
WHERE id = 200001 AND stock >= 1 AND deleted = 0;
