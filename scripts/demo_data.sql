SET NAMES utf8mb4;

-- 易宸商城 · 买家前台演示数据
-- 说明：
--   1) 回归/巡检/临时测试产生的分类与商品统一「下架/禁用」，前台不展示但后台仍可追溯；
--   2) 插入一批真实感演示分类与商品（显式 ID 从 100/1000 起，避免与自增数据冲突）；
--   3) 幂等：重复执行会先删除同 ID 的演示数据再插入。
USE yichen_mall;

-- ---------- 1. 隐藏测试遗留数据 ----------
UPDATE pms_category SET status = 0 WHERE name LIKE '%回归%' OR name LIKE '%巡检%' OR name LIKE '%测试%' OR name LIKE '%临时%';
UPDATE pms_spu SET status = 0 WHERE name LIKE '%回归%' OR name LIKE '%巡检%' OR name LIKE '%测试%' OR name LIKE '%临时%';

-- ---------- 2. 清理旧演示数据（幂等） ----------
DELETE FROM pms_spu_image WHERE spu_id BETWEEN 100 AND 199;
DELETE FROM pms_sku WHERE id BETWEEN 1000 AND 1999;
DELETE FROM pms_spu WHERE id BETWEEN 100 AND 199;
DELETE FROM pms_category WHERE id BETWEEN 100 AND 199;

-- ---------- 3. 演示分类 ----------
INSERT INTO pms_category (id, parent_id, name, sort, status, tenant_id) VALUES
  (100, 0, '数码电子', 1, 1, 0),
  (101, 100, '手机通讯', 1, 1, 0),
  (102, 100, '平板电脑', 2, 1, 0),
  (103, 100, '智能穿戴', 3, 1, 0),
  (110, 0, '电脑办公', 2, 1, 0),
  (111, 110, '笔记本', 1, 1, 0),
  (112, 110, '外设配件', 2, 1, 0),
  (120, 0, '服饰鞋包', 3, 1, 0),
  (121, 120, '男装', 1, 1, 0),
  (122, 120, '鞋靴', 2, 1, 0),
  (130, 0, '家居生活', 4, 1, 0),
  (131, 130, '香薰摆件', 1, 1, 0),
  (132, 130, '餐厨杯具', 2, 1, 0),
  (140, 0, '食品生鲜', 5, 1, 0),
  (141, 140, '咖啡冲饮', 1, 1, 0),
  (142, 140, '休闲零食', 2, 1, 0);

-- ---------- 4. 演示商品 SPU ----------
INSERT INTO pms_spu (id, category_id, name, sub_title, main_image, status, tenant_id) VALUES
  (100, 101, '星辰 X5 Pro 5G 手机', '2 亿像素影像 · 100W 闪充', '/goods/phone-x5.svg', 1, 0),
  (101, 101, '星辰 A3 青春版', '长续航 · 轻巧手感', '/goods/phone-a3.svg', 1, 0),
  (102, 102, '极光 Pad Air 平板', '11 英寸 2.5K 护眼屏', '/goods/pad-air.svg', 1, 0),
  (103, 103, '声浪 Buds 无线耳机', '主动降噪 · 40 小时续航', '/goods/buds.svg', 1, 0),
  (110, 111, '轻风 14 轻薄本', '2.8K OLED · 全金属机身', '/goods/laptop14.svg', 1, 0),
  (111, 112, '机械键盘 K87', '三模连接 · 热插拔轴体', '/goods/keyboard.svg', 1, 0),
  (120, 121, '云柔 纯棉基础 T 恤', '260g 精梳棉 · 不缩水', '/goods/tshirt.svg', 1, 0),
  (121, 122, '行者 轻量跑鞋', '回弹中底 · 透气网面', '/goods/shoes.svg', 1, 0),
  (130, 131, '森语 香薰蜡烛礼盒', '天然大豆蜡 · 三款香型', '/goods/candle.svg', 1, 0),
  (131, 132, '简白 陶瓷马克杯', '手作釉面 · 微波炉适用', '/goods/mug.svg', 1, 0),
  (140, 141, '山野 云南小粒咖啡豆', '中深烘焙 · 现磨风味', '/goods/coffee.svg', 1, 0),
  (141, 142, '蜜语 新疆灰枣', '皮薄肉厚 · 自然晾晒', '/goods/dates.svg', 1, 0);

-- 演示销量（口径同 sold_count：已付款件数；只为让「热销推荐」排序看得出来）
UPDATE pms_spu
SET sold_count = CASE id
    WHEN 100 THEN 328 WHEN 140 THEN 196 WHEN 103 THEN 152 WHEN 121 THEN 118
    WHEN 102 THEN 96 WHEN 131 THEN 74 WHEN 111 THEN 63 WHEN 101 THEN 51
    WHEN 141 THEN 44 WHEN 120 THEN 32 WHEN 130 THEN 27 WHEN 110 THEN 19
    ELSE 0 END
WHERE id BETWEEN 100 AND 199;


-- ---------- 4.1 演示商品相册与图文详情（M49）----------
-- 只给「星辰 X5 Pro」配齐：3 张相册 + 2 张详情图，用于演示详情页轮播与竖排长图。
INSERT INTO pms_spu_image (spu_id, url, type, sort_no, tenant_id) VALUES
  (100, '/goods/phone-x5.svg', 1, 0, 0),
  (100, '/goods/phone-x5-silver.svg', 1, 1, 0),
  (100, '/goods/phone-x5-back.svg', 1, 2, 0),
  (100, '/goods/phone-x5-detail-1.svg', 2, 0, 0),
  (100, '/goods/phone-x5-detail-2.svg', 2, 1, 0);

-- ---------- 5. 演示商品 SKU ----------
INSERT INTO pms_sku (id, spu_id, name, price, stock, locked_stock, status, tenant_id) VALUES
  (1000, 100, '曜石黑 8GB+256GB', 3999.00, 120, 0, 1, 0),
  (1001, 100, '星河银 12GB+512GB', 4599.00, 80, 0, 1, 0),
  (1002, 101, '晴空蓝 8GB+128GB', 1499.00, 200, 0, 1, 0),
  (1003, 101, '午夜黑 8GB+256GB', 1699.00, 150, 0, 1, 0),
  (1004, 102, '深空灰 8GB+128GB', 2499.00, 90, 0, 1, 0),
  (1005, 102, '冰川蓝 8GB+256GB', 2899.00, 60, 0, 1, 0),
  (1006, 103, '标准版 云白', 399.00, 300, 0, 1, 0),
  (1007, 103, '降噪版 曜石黑', 599.00, 180, 0, 1, 0),
  (1008, 110, 'i5 16G 512G', 5299.00, 50, 0, 1, 0),
  (1009, 110, 'i7 16G 1T', 6499.00, 30, 0, 1, 0),
  (1010, 111, '青轴 白光', 329.00, 260, 0, 1, 0),
  (1011, 111, '红轴 无光', 299.00, 240, 0, 1, 0),
  (1012, 120, '白色 M', 89.00, 500, 0, 1, 0),
  (1013, 120, '黑色 L', 89.00, 480, 0, 1, 0),
  (1014, 120, '灰色 XL', 89.00, 460, 0, 1, 0),
  (1015, 121, '白蓝 42 码', 459.00, 120, 0, 1, 0),
  (1016, 121, '黑橙 43 码', 459.00, 110, 0, 1, 0),
  (1017, 130, '雪松 200g', 129.00, 200, 0, 1, 0),
  (1018, 130, '白茶 200g', 129.00, 190, 0, 1, 0),
  (1019, 131, '哑光白 350ml', 59.00, 400, 0, 1, 0),
  (1020, 131, '燕麦色 500ml', 69.00, 360, 0, 1, 0),
  (1021, 140, '中深烘焙 250g', 68.00, 300, 0, 1, 0),
  (1022, 140, '中深烘焙 500g', 128.00, 220, 0, 1, 0),
  (1023, 141, '500g 装', 39.00, 600, 0, 1, 0),
  (1024, 141, '1kg 装', 69.00, 400, 0, 1, 0);

-- 4.3 演示 SKU 的主供应商（M57）：数码/平板挂华东、穿戴/电脑配件挂深圳优选、
-- 服饰家居挂云栖自营；咖啡与灰枣（1021~1024）**故意不设**，用来演示补货单里的
-- 「未指定供应商」分组。供应商由 V38 播种，这里按编码 JOIN 取 id（VALUES 里不支持子查询）。
UPDATE pms_sku s
    JOIN pms_supplier p ON p.deleted = 0 AND p.code = CASE
        WHEN s.id IN (1000, 1001, 1002, 1003, 1004, 1005) THEN 'SUP0001'
        WHEN s.id IN (1006, 1007, 1008, 1009, 1010, 1011) THEN 'SUP0002'
        WHEN s.id BETWEEN 1012 AND 1020 THEN 'SUP0003'
        ELSE NULL END
SET s.supplier_id = p.id
WHERE s.id BETWEEN 1000 AND 1024;

-- ---------- 6. 演示评价 ----------
-- 说明：这些是「展示用」评价，不绑定真实订单——
--   order_id / order_item_id 用负数占位（真实订单与明细都是自增正数），
--   member_id = 0 表示非真实会员，nickname 直接给脱敏后的展示名。
-- 目的只是让前台商品详情有评分与买家秀可看；真实评价仍必须走
-- 「已完成订单 → 提交评价」链路（见 CommentService）。
DELETE FROM pms_comment WHERE id BETWEEN 500 AND 599;

INSERT INTO pms_comment (id, spu_id, sku_id, order_id, order_item_id, member_id, member_nickname,
                         score, content, images, is_anonymous, status, tenant_id) VALUES
  (500, 100, 1001, -1, -1001, 0, '林**', 5, '拍照真的强，夜景也稳。100W 充电半小时满，出差带着很省心。', NULL, 0, 1, 0),
  (501, 100, 1000, -2, -1002, 0, '陈**', 4, '手感不错，系统流畅。就是有点压手，长时间单手用略累。', NULL, 0, 1, 0),
  (502, 100, 1001, -3, -1003, 0, '匿名用户', 5, '第二次回购了，家里人都换这个型号。', NULL, 1, 1, 0),
  (503, 101, 1002, -4, -1004, 0, '王**', 5, '给爸妈买的，字大图标大，续航够用两天。', NULL, 0, 1, 0),
  (504, 103, 1007, -5, -1005, 0, '赵**', 4, '降噪比预期好，地铁里基本听不到报站。耳塞偏硬，换了小号才舒服。', NULL, 0, 1, 0),
  (505, 111, 1010, -6, -1006, 0, '周**', 5, '青轴段落感很清脆，热插拔换轴很方便，办公室慎用会吵到同事。', NULL, 0, 1, 0),
  (506, 120, 1012, -7, -1007, 0, '吴**', 5, '面料厚实不透，洗了三次没变形，版型偏宽松。', NULL, 0, 1, 0),
  (507, 130, 1017, -8, -1008, 0, '郑**', 4, '雪松味道很干净，燃烧时间比标注的略短一点。', NULL, 0, 1, 0),
  (508, 131, 1019, -9, -1009, 0, '孙**', 5, '杯壁厚，握着不烫手，釉面有细微手作痕迹反而好看。', NULL, 0, 1, 0),
  (509, 140, 1021, -10, -1010, 0, '钱**', 5, '豆子是新鲜的，手冲出来果酸明显，性价比很高。', NULL, 0, 1, 0),
  (510, 140, 1022, -11, -1011, 0, '冯**', 4, '口粮豆首选，大包装更划算，就是开封后要尽快喝完。', NULL, 0, 1, 0),
  (511, 141, 1023, -12, -1012, 0, '褚**', 5, '枣子个头均匀，甜而不齁，办公室囤了一箱。', NULL, 0, 1, 0);

-- 回写演示商品的评分与评价数（与 CommentService 的聚合口径一致：只统计 status=1）
UPDATE pms_spu s
    JOIN (SELECT spu_id, ROUND(AVG(score), 1) AS avg_score, COUNT(*) AS cnt
          FROM pms_comment
          WHERE status = 1 AND deleted = 0
          GROUP BY spu_id) c ON c.spu_id = s.id
SET s.score = c.avg_score,
    s.comment_count = c.cnt
WHERE s.id BETWEEN 100 AND 199;

-- ---------- 7. 首页运营位 ----------
-- 无配图，前台用渐变底（真实图请到管理端「首页运营位」上传后填写）
DELETE FROM sys_banner WHERE id BETWEEN 1 AND 9;
INSERT INTO sys_banner (id, title, subtitle, image_url, link_type, link_target, sort, status, tenant_id)
VALUES (1, '易用的电商底座', '简易 · 变易 · 不易', NULL, 'NONE', NULL, 1, 1, 0),
       (2, '新品上架', '星辰 X5 Pro 首发', NULL, 'PRODUCT', 100, 2, 1, 0),
       (3, '数码电子', '手机 · 平板 · 智能穿戴', NULL, 'CATEGORY', 100, 3, 1, 0);

-- ---------- 8. 优惠券（M22） ----------
-- 有效期用相对时间，保证任何时间导入的演示库都能领；issued_count 与实际发放同步
DELETE FROM mkt_user_coupon WHERE coupon_id BETWEEN 1 AND 9;
DELETE FROM mkt_coupon WHERE id BETWEEN 1 AND 9;
INSERT INTO mkt_coupon (id, name, type, threshold_amount, discount_amount, discount_rate, discount_cap,
                        total_count, issued_count, per_user_limit, start_time, end_time, status, tenant_id)
VALUES (1, '新人无门槛券', 1, 0.00, 5.00, NULL, NULL, 200, 0, 1,
        DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_ADD(NOW(), INTERVAL 60 DAY), 1, 0),
       (2, '满 100 减 10', 1, 100.00, 10.00, NULL, NULL, 100, 0, 1,
        DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_ADD(NOW(), INTERVAL 60 DAY), 1, 0),
       (3, '全场 85 折（最高减 100）', 2, 0.00, NULL, 0.85, 100.00, 50, 0, 1,
        DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_ADD(NOW(), INTERVAL 30 DAY), 1, 0);

SELECT '演示数据已就绪' AS msg,
       (SELECT COUNT(*) FROM pms_spu WHERE id BETWEEN 100 AND 199) AS demo_spu,
       (SELECT COUNT(*) FROM pms_sku WHERE id BETWEEN 1000 AND 1999) AS demo_sku,
       (SELECT COUNT(*) FROM pms_category WHERE id BETWEEN 100 AND 199) AS demo_cat,
       (SELECT COUNT(*) FROM pms_comment WHERE id BETWEEN 500 AND 599) AS demo_comment,
       (SELECT COUNT(*) FROM sys_banner WHERE id BETWEEN 1 AND 9) AS demo_banner,
       (SELECT COUNT(*) FROM mkt_coupon WHERE id BETWEEN 1 AND 9) AS demo_coupon,
       (SELECT COUNT(*) FROM pms_spu_image WHERE spu_id BETWEEN 100 AND 199) AS demo_spu_image;
