package com.yichen.mall.framework.job.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.framework.job.entity.JobRun;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

/**
 * 任务流水 Mapper（M88）：写入与分页都用 BaseMapper，只有区间聚合走一条只读 SQL。
 */
public interface JobRunMapper extends BaseMapper<JobRun> {

    /**
     * 区间内的流水统计。
     *
     * <p>映射字段全部用包装类型并给 {@code SUM} 加 {@code COALESCE}：空集时 MySQL 返回 NULL，
     * 往基本类型塞 null 会抛 {@code ReflectionException} 让接口 500（M68 的干净卷教训）。
     */
    @Select("SELECT COUNT(*) AS runs, "
            + "COALESCE(SUM(CASE WHEN status = 3 THEN 1 ELSE 0 END), 0) AS failures, "
            + "COALESCE(SUM(affected_count), 0) AS affected "
            + "FROM sys_job_run WHERE deleted = 0 AND started_at >= #{from}")
    StatsRow statsSince(@Param("from") LocalDateTime from);

    /** 区间聚合行（包装类型，禁止改成基本类型）。 */
    record StatsRow(Long runs, Long failures, Long affected) {
    }
}
