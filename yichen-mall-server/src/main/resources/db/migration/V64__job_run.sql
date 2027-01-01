-- M88 定时任务运行台账：两张表，不碰任何业务表。
--
-- 为什么两张表：
--   1. sys_job_state —— 每个任务一行（四个任务 = 四行），每次执行 upsert，
--      存「最近一次完整快照」+「累计运行/失败次数」。读「最近一次」是主键级读取。
--   2. sys_job_run   —— 只记「有事的那几次」：手动触发 / 执行失败 / 影响数 > 0。
--      三个轮询任务每分钟各一轮，全量落库一天 4320 行、一年 158 万行，其中 99% 是空跑。
--
-- 关键口径：流水表不是全量执行日志，**不能用它的行数算执行成功率**；
-- 成功率来自 sys_job_state.total_runs / failed_runs（含空跑成功）。
--
-- 两条建表约定：
--   * uk_job_state_code(tenant_id, task_code) 是「一任务一行」的业务约束，state 行永不逻辑删；
--   * 索引前缀放 tenant_id，否则租户插件追加的 tenant_id = ? 用不上索引（M39/M43）。

CREATE TABLE IF NOT EXISTS `sys_job_state` (
  `id`                   BIGINT        NOT NULL AUTO_INCREMENT,
  `task_code`            VARCHAR(32)   NOT NULL COMMENT '任务编码：ORDER_TIMEOUT / AUTO_CONFIRM / REFUND_TIMEOUT / TENANT_EXPIRE',
  `task_name`            VARCHAR(64)   NOT NULL COMMENT '任务中文名快照',
  `last_trigger_type`    TINYINT       NOT NULL DEFAULT 1 COMMENT '最近一次触发：1 定时 / 2 手动',
  `last_status`          TINYINT       NOT NULL DEFAULT 2 COMMENT '最近一次结果：2 成功 / 3 失败',
  `last_started_at`      DATETIME      NOT NULL COMMENT '最近一次开始时间（应用时钟）',
  `last_finished_at`     DATETIME      DEFAULT NULL,
  `last_duration_ms`     INT           DEFAULT NULL COMMENT '耗时（System.nanoTime 差值）',
  `last_tenant_count`    INT           NOT NULL DEFAULT 0 COMMENT '覆盖店铺数（逐租户任务为遍历数，全局任务为 1）',
  `last_affected_count`  INT           NOT NULL DEFAULT 0 COMMENT '影响单数',
  `last_detail`          VARCHAR(200)  DEFAULT NULL COMMENT '一行摘要',
  `last_error`           VARCHAR(500)  DEFAULT NULL COMMENT '最近一次失败原因（成功后清空）',
  `total_runs`           BIGINT        NOT NULL DEFAULT 0 COMMENT '累计运行次数（含空跑成功）',
  `failed_runs`          BIGINT        NOT NULL DEFAULT 0 COMMENT '累计失败次数',
  `consecutive_failures` INT           NOT NULL DEFAULT 0 COMMENT '连续失败次数（成功后归零）',
  `tenant_id`            BIGINT        NOT NULL DEFAULT 0,
  `created_at`           DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`           DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted`              TINYINT       NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_job_state_code` (`tenant_id`, `task_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='定时任务最近一次执行状态';

CREATE TABLE IF NOT EXISTS `sys_job_run` (
  `id`             BIGINT       NOT NULL AUTO_INCREMENT,
  `task_code`      VARCHAR(32)  NOT NULL,
  `task_name`      VARCHAR(64)  NOT NULL,
  `trigger_type`   TINYINT      NOT NULL COMMENT '1 定时 / 2 手动',
  `status`         TINYINT      NOT NULL COMMENT '2 成功 / 3 失败（运行中不落库）',
  `started_at`     DATETIME     NOT NULL,
  `finished_at`    DATETIME     NOT NULL,
  `duration_ms`    INT          NOT NULL DEFAULT 0,
  `tenant_count`   INT          NOT NULL DEFAULT 0,
  `affected_count` INT          NOT NULL DEFAULT 0,
  `detail`         VARCHAR(200) DEFAULT NULL,
  `error`          VARCHAR(500) DEFAULT NULL,
  `operator`       VARCHAR(64)  NOT NULL DEFAULT 'system' COMMENT '触发人：定时为 system，手动为登录用户名',
  `tenant_id`      BIGINT       NOT NULL DEFAULT 0,
  `created_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `deleted`        TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  KEY `idx_job_run_code_started` (`tenant_id`, `task_code`, `started_at`),
  KEY `idx_job_run_started` (`tenant_id`, `started_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='定时任务有事流水（手动 / 失败 / 有影响）';
