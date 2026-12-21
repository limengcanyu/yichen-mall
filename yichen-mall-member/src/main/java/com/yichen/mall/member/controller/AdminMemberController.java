package com.yichen.mall.member.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.member.dto.MemberInfo;
import com.yichen.mall.member.entity.Member;
import com.yichen.mall.member.mapper.MemberMapper;
import com.yichen.mall.trade.entity.MemberLevel;
import com.yichen.mall.trade.service.MemberLevelService;
import com.yichen.mall.trade.service.PointService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端 · 会员（M32）：列表与详情。
 *
 * <p>等级与积分账户在交易域（trade），会员资料在会员域（member），本控制器只做一次组合：
 * 等级按成长值现算，与管理端「会员等级」页同一算法，不存冗余等级字段。
 */
@RestController
@RequestMapping("/api/admin/members")
@Tag(name = "管理端-会员", description = "会员列表与详情（仅 ADMIN）")
public class AdminMemberController {

    private static final int RECENT_LOG_SIZE = 20;

    private final MemberMapper memberMapper;
    private final MemberLevelService memberLevelService;
    private final PointService pointService;

    public AdminMemberController(MemberMapper memberMapper, MemberLevelService memberLevelService,
                                PointService pointService) {
        this.memberMapper = memberMapper;
        this.memberLevelService = memberLevelService;
        this.pointService = pointService;
    }

    @Operation(summary = "会员列表",
            description = "keyword 同时模糊手机号与昵称（trim、≤32 字）；levelCode 按成长值区间过滤（取该等级门槛到下一档门槛）；"
                    + "每行带等级名、成长值、积分与冻结积分")
    @GetMapping
    public R<PageResult<Map<String, Object>>> page(
            @Parameter(description = "手机号或昵称关键词") @RequestParam(required = false) String keyword,
            @Parameter(description = "等级编码，如 SILVER") @RequestParam(required = false) String levelCode,
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") long page,
            @Parameter(description = "每页条数，默认 20") @RequestParam(defaultValue = "20") long size) {
        String kw = keyword == null ? null : keyword.trim();
        if (kw != null && kw.isEmpty()) {
            kw = null;
        }
        if (kw != null && kw.length() > 32) {
            throw new BizException("搜索关键词过长，最多 32 字");
        }
        long pageNo = Math.max(1, page);
        long pageSize = Math.min(Math.max(1, size), 100);
        Long growthMin = null;
        Long growthMax = null;
        String code = levelCode == null ? null : levelCode.trim().toUpperCase();
        if (code != null && !code.isEmpty()) {
            MemberLevel target = null;
            for (MemberLevel level : memberLevelService.enabledLevels()) {
                if (code.equals(level.getCode())) {
                    target = level;
                }
            }
            if (target == null) {
                throw new BizException("等级不存在或已停用：" + code);
            }
            growthMin = target.getGrowthMin();
            MemberLevel next = memberLevelService.nextLevelOf(target.getGrowthMin() == null
                    ? 0L : target.getGrowthMin());
            // nextLevelOf 按「大于该成长值」找，正好是上一档的边界；这里要的是本档的右开区间
            growthMax = next == null ? null : next.getGrowthMin();
        }
        long total = memberMapper.countMembers(kw, growthMin, growthMax);
        List<Map<String, Object>> rows = memberMapper.pageMembers(kw, growthMin, growthMax, pageSize,
                (pageNo - 1) * pageSize);
        List<Map<String, Object>> records = rows.stream().map(row -> {
            Map<String, Object> map = new LinkedHashMap<>(row);
            long growth = row.get("growth") == null ? 0L : ((Number) row.get("growth")).longValue();
            MemberLevel level = memberLevelService.levelOf(growth);
            map.put("levelCode", level == null ? null : level.getCode());
            map.put("levelName", level == null ? "普通会员" : level.getName());
            return map;
        }).toList();
        return R.ok(PageResult.of(total, records));
    }

    @Operation(summary = "会员详情",
            description = "资料 + 等级进度 + 积分账户 + 最近 20 条积分流水")
    @GetMapping("/{id}")
    public R<Map<String, Object>> detail(@PathVariable Long id) {
        Member member = memberMapper.selectById(id);
        if (member == null) {
            throw new BizException("会员不存在");
        }
        Map<String, Object> points = pointService.view(id);
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("profile", MemberInfo.of(member));
        map.put("points", points);
        map.put("logs", pointService.recentLogs(id, RECENT_LOG_SIZE));
        return R.ok(map);
    }
}
