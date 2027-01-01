package com.yichen.mall.framework.job.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.framework.job.entity.JobState;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 任务状态 Mapper（M88）。
 *
 * <p>写入是「先 INSERT IGNORE 占位、再一条 UPDATE 原子自增」两步：不用 `REPLACE INTO`
 * （会重置 `created_at` 与累计计数），也不用「读-改-写」（并发下会丢计数）。
 * 两条 SQL 都不写 tenant 条件——租户插件会补。
 */
public interface JobStateMapper extends BaseMapper<JobState> {

    /** 首次执行时占位一行（累计计数为 0）；已有行时无副作用。 */
    @Insert("INSERT IGNORE INTO sys_job_state (tenant_id, task_code, task_name, last_trigger_type, "
            + "last_status, last_started_at, total_runs, failed_runs, consecutive_failures) "
            + "VALUES (#{tenantId}, #{taskCode}, #{taskName}, 1, 2, #{startedAt}, 0, 0, 0)")
    int insertIgnore(@Param("tenantId") Long tenantId,
                     @Param("taskCode") String taskCode,
                     @Param("taskName") String taskName,
                     @Param("startedAt") LocalDateTime startedAt);

    /**
     * 覆盖「最近一次快照」并累加计数。
     *
     * <p>`total_runs` 每次 +1；`failed_runs` 失败时 +1；`consecutive_failures` 失败递增、成功归零。
     * 0 行表示占位行不存在（极少见：并发首跑被另一线程抢先删除），调用方回查一次即可。
     */
    @Update("UPDATE sys_job_state SET task_name = #{taskName}, last_trigger_type = #{triggerType}, "
            + "last_status = #{status}, last_started_at = #{startedAt}, last_finished_at = #{finishedAt}, "
            + "last_duration_ms = #{durationMs}, last_tenant_count = #{tenantCount}, "
            + "last_affected_count = #{affectedCount}, last_detail = #{detail}, last_error = #{error}, "
            + "total_runs = total_runs + 1, failed_runs = failed_runs + #{failedInc}, "
            + "consecutive_failures = CASE WHEN #{failedInc} > 0 THEN consecutive_failures + 1 ELSE 0 END "
            + "WHERE task_code = #{taskCode} AND deleted = 0")
    int updateRun(@Param("taskCode") String taskCode,
                  @Param("taskName") String taskName,
                  @Param("triggerType") int triggerType,
                  @Param("status") int status,
                  @Param("startedAt") LocalDateTime startedAt,
                  @Param("finishedAt") LocalDateTime finishedAt,
                  @Param("durationMs") long durationMs,
                  @Param("tenantCount") int tenantCount,
                  @Param("affectedCount") int affectedCount,
                  @Param("detail") String detail,
                  @Param("error") String error,
                  @Param("failedInc") int failedInc);
}
