-- M27 评价运营闭环：店铺级汇总与「待回复」筛选的读路径索引。
--
-- 1) idx_status_created：汇总要按 status 分组并统计近 7 天新增，列表支持 created_at 区间筛选。
--    现有 idx_spu_status 以 spu_id 打头，店铺级查询没有 spu_id 条件，用不上。
-- 2) idx_reply_status：待回复计数与「只看待回复」走 reply 判空。
--    reply 是 VARCHAR(500)，只做判空与非空，取 1 位前缀即可，避免长索引。
--
-- 空表/小表下优化器可能仍走 idx_status_created 做全扫，1 万行量级下需 EXPLAIN 复核（见设计稿 §4.4）。
ALTER TABLE `pms_comment`
    ADD KEY `idx_status_created` (`status`, `created_at`),
    ADD KEY `idx_reply_status` (`reply`(1), `status`);
