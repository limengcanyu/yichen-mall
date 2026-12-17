-- 首页运营位（Banner）
-- 只承载「首页展示什么」：文案 / 可选图片 / 点击去向 / 排序 / 上下架。
-- 不涉及券、满减、秒杀等交易规则，与规划里 v2 的营销活动无关。
CREATE TABLE sys_banner
(
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id   BIGINT       NOT NULL DEFAULT 0 COMMENT '租户 ID（0=平台自营）',
    title       VARCHAR(50)  NOT NULL COMMENT '主标题',
    subtitle    VARCHAR(80)  DEFAULT NULL COMMENT '副标题',
    image_url   VARCHAR(255) DEFAULT NULL COMMENT '配图 URL，空则前台用渐变底',
    link_type   VARCHAR(16)  NOT NULL DEFAULT 'NONE' COMMENT '跳转类型：NONE 不跳 / PRODUCT 商品 / CATEGORY 分类',
    link_target BIGINT       DEFAULT NULL COMMENT '跳转目标：商品 ID 或分类 ID',
    sort        INT          NOT NULL DEFAULT 0 COMMENT '排序，小的在前',
    status      TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1 上架 0 下架',
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted     TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_banner_status_sort (status, sort)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='首页运营位';
