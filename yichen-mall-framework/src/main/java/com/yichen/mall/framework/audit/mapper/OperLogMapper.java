package com.yichen.mall.framework.audit.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.framework.audit.entity.OperLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 操作审计 Mapper（M89）。查询侧的聚合走 {@code OperLogQueryService} 的 wrapper，不另写 XML。
 */
@Mapper
public interface OperLogMapper extends BaseMapper<OperLog> {
}
