package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.MemberLevelRequest;
import com.yichen.mall.trade.entity.MemberLevel;
import com.yichen.mall.trade.mapper.MemberLevelMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 会员等级模板服务（M32）。
 *
 * <p>等级<b>不落</b>会员表：会员的等级由「成长值 + 当前启用模板」现算，唯一算法是
 * {@link #levelOf(long)}（取 {@code enabled=1} 且 {@code growth_min <= growth} 中门槛最高的一档）。
 * 运营改门槛后全部会员立即按新口径生效，不会出现历史 level_id 与规则不一致。
 */
@Service
public class MemberLevelService {

    private static final int MAX_NAME_LENGTH = 32;
    private static final int DEFAULT_SORT_NO = 10;
    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z0-9_]{1,32}$");
    private static final BigDecimal MAX_RATE = new BigDecimal("10.00");

    private final MemberLevelMapper levelMapper;

    public MemberLevelService(MemberLevelMapper levelMapper) {
        this.levelMapper = levelMapper;
    }

    /** 启用中的档位，按排序升序（买家侧展示与等级判定共用）。 */
    public List<MemberLevel> enabledLevels() {
        return levelMapper.selectList(new LambdaQueryWrapper<MemberLevel>()
                .eq(MemberLevel::getEnabled, 1)
                .orderByAsc(MemberLevel::getGrowthMin)
                .orderByAsc(MemberLevel::getSortNo)
                .orderByAsc(MemberLevel::getId));
    }

    /** 唯一等级判定：成长值命中门槛最高的一档；没有任何启用档位时返回 {@code null}。 */
    public MemberLevel levelOf(long growth) {
        List<MemberLevel> levels = enabledLevels();
        MemberLevel hit = null;
        for (MemberLevel level : levels) {
            long min = level.getGrowthMin() == null ? 0L : level.getGrowthMin();
            if (growth >= min) {
                hit = level;
            }
        }
        return hit;
    }

    /** 积分倍率：未命中任何档位时按 1 倍。 */
    public BigDecimal rateOf(long growth) {
        MemberLevel level = levelOf(growth);
        if (level == null || level.getPointRate() == null) {
            return BigDecimal.ONE;
        }
        return level.getPointRate();
    }

    /** 下一个待升级的档位：门槛比当前等级更大的最低一档；已是最高档返回 {@code null}。 */
    public MemberLevel nextLevelOf(long growth) {
        List<MemberLevel> levels = enabledLevels();
        for (MemberLevel level : levels) {
            long min = level.getGrowthMin() == null ? 0L : level.getGrowthMin();
            if (min > growth) {
                return level;
            }
        }
        return null;
    }

    /** 买家侧权益列表（只出启用档位）。 */
    public List<Map<String, Object>> mallList() {
        return enabledLevels().stream().map(level -> {
            Map<String, Object> map = new java.util.LinkedHashMap<>();
            map.put("code", level.getCode());
            map.put("name", level.getName());
            map.put("growthMin", level.getGrowthMin());
            map.put("pointRate", rateText(level.getPointRate()));
            map.put("text", level.getGrowthMin() != null && level.getGrowthMin() <= 0
                    ? "注册即可享受 · " + rateText(level.getPointRate()) + " 倍积分"
                    : "成长值满 " + level.getGrowthMin() + " · " + rateText(level.getPointRate()) + " 倍积分");
            return map;
        }).toList();
    }

    /** 管理端列表：含停用项，按门槛升序。 */
    public List<Map<String, Object>> adminList() {
        List<MemberLevel> levels = levelMapper.selectList(new LambdaQueryWrapper<MemberLevel>()
                .orderByAsc(MemberLevel::getGrowthMin)
                .orderByAsc(MemberLevel::getSortNo)
                .orderByAsc(MemberLevel::getId));
        return levels.stream().map(level -> {
            Map<String, Object> map = new java.util.LinkedHashMap<>();
            map.put("id", level.getId());
            map.put("code", level.getCode());
            map.put("name", level.getName());
            map.put("growthMin", level.getGrowthMin());
            map.put("pointRate", rateText(level.getPointRate()));
            map.put("sortNo", level.getSortNo());
            map.put("enabled", level.getEnabled());
            map.put("text", level.getGrowthMin() != null && level.getGrowthMin() <= 0
                    ? "默认档位 · " + rateText(level.getPointRate()) + " 倍积分"
                    : "成长值满 " + level.getGrowthMin() + " · " + rateText(level.getPointRate()) + " 倍积分");
            map.put("createdAt", level.getCreatedAt());
            return map;
        }).toList();
    }

    @Transactional
    public Long create(MemberLevelRequest request) {
        String code = normalizeCode(request.getCode());
        String name = trimToNull(request.getName());
        long growthMin = request.getGrowthMin() == null ? 0L : request.getGrowthMin();
        BigDecimal rate = normalizeRate(request.getPointRate());
        validateName(name);
        validateGrowthMin(growthMin, null);
        assertCodeFree(code, null);
        MemberLevel level = new MemberLevel();
        level.setTenantId(TenantContext.getTenantId());
        level.setCode(code);
        level.setName(name);
        level.setGrowthMin(growthMin);
        level.setPointRate(rate);
        level.setSortNo(request.getSortNo() == null ? DEFAULT_SORT_NO : request.getSortNo());
        level.setEnabled(1);
        levelMapper.insert(level);
        return level.getId();
    }

    @Transactional
    public void update(Long id, MemberLevelRequest request) {
        MemberLevel level = requireLevel(id);
        String code = normalizeCode(request.getCode());
        String name = trimToNull(request.getName());
        long growthMin = request.getGrowthMin() == null ? 0L : request.getGrowthMin();
        BigDecimal rate = normalizeRate(request.getPointRate());
        validateName(name);
        validateGrowthMin(growthMin, id);
        assertCodeFree(code, id);
        level.setCode(code);
        level.setName(name);
        level.setGrowthMin(growthMin);
        level.setPointRate(rate);
        level.setSortNo(request.getSortNo() == null ? level.getSortNo() : request.getSortNo());
        levelMapper.updateById(level);
    }

    @Transactional
    public void updateStatus(Long id, Integer enabled) {
        if (enabled == null || (enabled != 0 && enabled != 1)) {
            throw new BizException("启停状态不合法");
        }
        MemberLevel level = requireLevel(id);
        if (enabled == 0 && level.getEnabled() != null && level.getEnabled() == 1) {
            long remain = enabledLevels().stream().filter(it -> !it.getId().equals(id)).count();
            if (remain == 0) {
                throw new BizException("请至少保留一个启用中的等级");
            }
        }
        level.setEnabled(enabled);
        levelMapper.updateById(level);
    }

    private MemberLevel requireLevel(Long id) {
        MemberLevel level = id == null ? null : levelMapper.selectById(id);
        if (level == null) {
            throw new BizException("等级不存在");
        }
        return level;
    }

    private void validateName(String name) {
        if (name == null) {
            throw new BizException("请填写等级名称");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw new BizException("等级名称最多 " + MAX_NAME_LENGTH + " 字");
        }
    }

    private void validateGrowthMin(long growthMin, Long excludeId) {
        if (growthMin < 0) {
            throw new BizException("成长值门槛不能为负数");
        }
        Long same = levelMapper.selectCount(new LambdaQueryWrapper<MemberLevel>()
                .eq(MemberLevel::getGrowthMin, growthMin)
                .ne(excludeId != null, MemberLevel::getId, excludeId));
        if (same != null && same > 0) {
            throw new BizException("成长值门槛 " + growthMin + " 已被其它等级占用");
        }
    }

    private void assertCodeFree(String code, Long excludeId) {
        Long same = levelMapper.selectCount(new LambdaQueryWrapper<MemberLevel>()
                .eq(MemberLevel::getCode, code)
                .ne(excludeId != null, MemberLevel::getId, excludeId));
        if (same != null && same > 0) {
            throw new BizException("等级编码已存在：" + code);
        }
    }

    private String normalizeCode(String code) {
        String value = trimToNull(code);
        if (value == null) {
            throw new BizException("请填写等级编码");
        }
        String upper = value.toUpperCase();
        if (!CODE_PATTERN.matcher(upper).matches()) {
            throw new BizException("等级编码只能包含大写字母、数字与下划线，最多 32 位");
        }
        return upper;
    }

    private BigDecimal normalizeRate(BigDecimal rate) {
        BigDecimal value = rate == null ? BigDecimal.ONE : rate;
        if (value.signum() <= 0 || value.compareTo(MAX_RATE) > 0) {
            throw new BizException("积分倍率需大于 0 且不超过 10");
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private String rateText(BigDecimal rate) {
        if (rate == null) {
            return "1.0";
        }
        return rate.stripTrailingZeros().toPlainString();
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
