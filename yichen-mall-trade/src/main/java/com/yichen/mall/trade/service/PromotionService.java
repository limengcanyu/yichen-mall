package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.PromotionRequest;
import com.yichen.mall.trade.entity.Promotion;
import com.yichen.mall.trade.entity.PromotionTier;
import com.yichen.mall.trade.mapper.PromotionMapper;
import com.yichen.mall.trade.mapper.PromotionTierMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 满减活动服务（M30）：阶梯满减的命中判定、买家可见列表、管理端维护。
 *
 * <p>三条不变量（下单、试算、管理端预览都只能走这里，禁止另算一套）：
 * <ol>
 *   <li>一单最多命中<b>一条活动的一档</b>：在候选里取减免额最大者，金额相同按 {@code sort_no, id} 兜底；</li>
 *   <li>门槛按<b>原始商品额</b>判定，活动减免再与券叠加（券门槛也不因活动而抬高）；</li>
 *   <li>减免额恒 {@code < 门槛} 且 {@code <= 商品额 - 0.01}，不会算出 0 元订单。</li>
 * </ol>
 */
@Service
public class PromotionService {

    private static final int MAX_NAME_LENGTH = 32;
    private static final int MAX_TIERS = 5;
    private static final int DEFAULT_SORT_NO = 10;
    /** 减免上限：商品额最少留 0.01 元，避免 0 元单把支付域带进边界分支。 */
    private static final BigDecimal MIN_PAY_AMOUNT = new BigDecimal("0.01");
    private static final int AMOUNT_SCALE = 2;

    public static final String STATE_RUNNING = "running";
    public static final String STATE_UPCOMING = "upcoming";
    public static final String STATE_ENDED = "ended";
    public static final String STATE_DISABLED = "disabled";

    private final PromotionMapper promotionMapper;
    private final PromotionTierMapper tierMapper;

    public PromotionService(PromotionMapper promotionMapper, PromotionTierMapper tierMapper) {
        this.promotionMapper = promotionMapper;
        this.tierMapper = tierMapper;
    }

    /** 命中结果：一条活动的最高命中档，{@code text} 供试算与前端直接展示。 */
    public record PromotionHit(Long promotionId, String name, BigDecimal tierThreshold,
                               BigDecimal discount, String text) {
    }

    // ---------- 算价 ----------

    /**
     * 按商品额命中活动：没有进行中的活动、或所有档位门槛都没到，返回 {@code null}。
     */
    public PromotionHit hit(BigDecimal totalAmount) {
        BigDecimal total = totalAmount == null ? BigDecimal.ZERO : totalAmount;
        if (total.signum() <= 0) {
            return null;
        }
        List<Promotion> actives = promotionMapper.selectList(activeQuery(LocalDateTime.now()));
        if (actives.isEmpty()) {
            return null;
        }
        Map<Long, List<PromotionTier>> tiers = tiersOf(actives.stream().map(Promotion::getId).toList());
        PromotionHit best = null;
        for (Promotion promotion : actives) {
            PromotionTier tier = bestTierOf(tiers.get(promotion.getId()), total);
            if (tier == null) {
                continue;
            }
            BigDecimal discount = tier.getDiscountAmount().min(total.subtract(MIN_PAY_AMOUNT));
            if (discount.signum() <= 0) {
                continue;
            }
            discount = discount.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
            // 只有「更大」才替换：金额相同保留先出现的那条（查询已按 sort_no, id 升序）
            if (best == null || discount.compareTo(best.discount()) > 0) {
                best = new PromotionHit(promotion.getId(), promotion.getName(),
                        scale(tier.getThresholdAmount()), discount,
                        tierText(tier.getThresholdAmount(), tier.getDiscountAmount()));
            }
        }
        return best;
    }

    // ---------- 买家 ----------

    /** 买家可见：只出进行中的活动（已停用、未开始、已结束都不出现）。 */
    public List<Map<String, Object>> mallList() {
        List<Promotion> actives = promotionMapper.selectList(activeQuery(LocalDateTime.now()));
        if (actives.isEmpty()) {
            return List.of();
        }
        Map<Long, List<PromotionTier>> tiers = tiersOf(actives.stream().map(Promotion::getId).toList());
        List<Map<String, Object>> result = new ArrayList<>();
        for (Promotion promotion : actives) {
            List<PromotionTier> list = tiers.getOrDefault(promotion.getId(), List.of());
            if (list.isEmpty()) {
                continue;
            }
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", promotion.getId());
            map.put("name", promotion.getName());
            map.put("startTime", promotion.getStartTime());
            map.put("endTime", promotion.getEndTime());
            map.put("previewText", previewTextOf(list));
            map.put("tiers", list.stream().map(this::tierView).toList());
            result.add(map);
        }
        return result;
    }

    // ---------- 管理端 ----------

    /** 活动列表：带档位、状态与「买家看到的文案」，编辑抽屉直接用行数据回填。 */
    public List<Map<String, Object>> adminList(Integer enabled, String state) {
        LambdaQueryWrapper<Promotion> wrapper = new LambdaQueryWrapper<Promotion>()
                .eq(enabled != null, Promotion::getEnabled, enabled)
                .orderByAsc(Promotion::getSortNo)
                .orderByDesc(Promotion::getId);
        List<Promotion> promotions = promotionMapper.selectList(wrapper);
        if (promotions.isEmpty()) {
            return List.of();
        }
        Map<Long, List<PromotionTier>> tiers = tiersOf(promotions.stream().map(Promotion::getId).toList());
        LocalDateTime now = LocalDateTime.now();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Promotion promotion : promotions) {
            String current = stateOf(promotion, now);
            if (state != null && !state.isBlank() && !state.equals(current)) {
                continue;
            }
            result.add(adminView(promotion, tiers.getOrDefault(promotion.getId(), List.of()), current));
        }
        return result;
    }

    @Transactional
    public Long create(PromotionRequest request) {
        validate(request, null);
        Promotion promotion = new Promotion();
        apply(promotion, request);
        promotion.setTenantId(TenantContext.getTenantId());
        promotionMapper.insert(promotion);
        insertTiers(promotion.getId(), request.getTiers());
        return promotion.getId();
    }

    @Transactional
    public void update(Long id, PromotionRequest request) {
        Promotion promotion = promotionMapper.selectById(id);
        if (promotion == null) {
            throw new BizException("活动不存在");
        }
        validate(request, id);
        apply(promotion, request);
        promotionMapper.updateById(promotion);
        // 档位整组覆盖：先逻辑删旧档位再插新档位，历史订单金额是快照，不受影响
        tierMapper.delete(new LambdaQueryWrapper<PromotionTier>().eq(PromotionTier::getPromotionId, id));
        insertTiers(id, request.getTiers());
    }

    @Transactional
    public void updateStatus(Long id, Integer enabled) {
        if (enabled == null || (enabled != 0 && enabled != 1)) {
            throw new BizException("启停状态不合法");
        }
        Promotion promotion = promotionMapper.selectById(id);
        if (promotion == null) {
            throw new BizException("活动不存在");
        }
        promotion.setEnabled(enabled);
        promotionMapper.updateById(promotion);
    }

    // ---------- 内部 ----------

    private LambdaQueryWrapper<Promotion> activeQuery(LocalDateTime now) {
        return new LambdaQueryWrapper<Promotion>()
                .eq(Promotion::getEnabled, 1)
                .le(Promotion::getStartTime, now)
                .gt(Promotion::getEndTime, now)
                .orderByAsc(Promotion::getSortNo)
                .orderByAsc(Promotion::getId);
    }

    private Map<Long, List<PromotionTier>> tiersOf(List<Long> promotionIds) {
        if (promotionIds == null || promotionIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<PromotionTier>> map = new LinkedHashMap<>();
        tierMapper.selectList(new LambdaQueryWrapper<PromotionTier>()
                        .in(PromotionTier::getPromotionId, promotionIds)
                        .orderByAsc(PromotionTier::getThresholdAmount)
                        .orderByAsc(PromotionTier::getId))
                .forEach(tier -> map.computeIfAbsent(tier.getPromotionId(), k -> new ArrayList<>()).add(tier));
        return map;
    }

    /** 命中档位 = 门槛不超过商品额的最高档；多档同时满足不累加。 */
    private PromotionTier bestTierOf(List<PromotionTier> tiers, BigDecimal total) {
        if (tiers == null || tiers.isEmpty()) {
            return null;
        }
        return tiers.stream()
                .filter(tier -> tier.getThresholdAmount() != null
                        && tier.getDiscountAmount() != null
                        && tier.getThresholdAmount().compareTo(total) <= 0)
                .max(Comparator.comparing(PromotionTier::getThresholdAmount)
                        .thenComparing(PromotionTier::getId))
                .orElse(null);
    }

    private void insertTiers(Long promotionId, List<PromotionRequest.Tier> tiers) {
        int sortNo = 1;
        for (PromotionRequest.Tier tier : tiers) {
            PromotionTier entity = new PromotionTier();
            entity.setTenantId(TenantContext.getTenantId());
            entity.setPromotionId(promotionId);
            entity.setThresholdAmount(scale(tier.getThresholdAmount()));
            entity.setDiscountAmount(scale(tier.getDiscountAmount()));
            entity.setSortNo(sortNo++);
            tierMapper.insert(entity);
        }
    }

    private void apply(Promotion promotion, PromotionRequest request) {
        promotion.setName(request.getName().trim());
        promotion.setStartTime(request.getStartTime());
        promotion.setEndTime(request.getEndTime());
        promotion.setEnabled(request.getEnabled() == null ? 1 : request.getEnabled());
        promotion.setSortNo(request.getSortNo() == null ? DEFAULT_SORT_NO : request.getSortNo());
    }

    private void validate(PromotionRequest request, Long excludeId) {
        String name = request.getName() == null ? "" : request.getName().trim();
        if (name.isEmpty() || name.length() > MAX_NAME_LENGTH) {
            throw new BizException("活动名称需为 1–" + MAX_NAME_LENGTH + " 个字");
        }
        if (request.getStartTime() == null || request.getEndTime() == null) {
            throw new BizException("请填写活动开始与结束时间");
        }
        if (!request.getStartTime().isBefore(request.getEndTime())) {
            throw new BizException("结束时间必须晚于开始时间");
        }
        if (!request.getEndTime().isAfter(LocalDateTime.now())) {
            throw new BizException("结束时间必须晚于当前时间");
        }
        if (request.getEnabled() != null && request.getEnabled() != 0 && request.getEnabled() != 1) {
            throw new BizException("启停状态不合法");
        }
        List<PromotionRequest.Tier> tiers = request.getTiers();
        if (tiers == null || tiers.isEmpty()) {
            throw new BizException("请至少配置一个档位");
        }
        if (tiers.size() > MAX_TIERS) {
            throw new BizException("最多配置 " + MAX_TIERS + " 个档位");
        }
        Set<BigDecimal> thresholds = new HashSet<>();
        for (PromotionRequest.Tier tier : tiers) {
            if (tier == null || tier.getThresholdAmount() == null || tier.getDiscountAmount() == null) {
                throw new BizException("档位门槛与减免额不能为空");
            }
            BigDecimal threshold = tier.getThresholdAmount().setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
            BigDecimal discount = tier.getDiscountAmount().setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
            if (threshold.signum() <= 0) {
                throw new BizException("档位门槛需大于 0");
            }
            if (discount.signum() <= 0) {
                throw new BizException("档位减免额需大于 0");
            }
            if (discount.compareTo(threshold.subtract(MIN_PAY_AMOUNT)) > 0) {
                throw new BizException("「满 " + plain(threshold) + "」的减免额需小于门槛");
            }
            if (!thresholds.add(threshold)) {
                throw new BizException("同一活动的档位门槛不能重复");
            }
        }
        boolean duplicated = promotionMapper.selectCount(new LambdaQueryWrapper<Promotion>()
                .eq(Promotion::getName, name)
                .ne(excludeId != null, Promotion::getId, excludeId)) > 0;
        if (duplicated) {
            throw new BizException("活动名称已存在");
        }
    }

    private Map<String, Object> adminView(Promotion promotion, List<PromotionTier> tiers, String state) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", promotion.getId());
        map.put("name", promotion.getName());
        map.put("startTime", promotion.getStartTime());
        map.put("endTime", promotion.getEndTime());
        map.put("enabled", promotion.getEnabled());
        map.put("sortNo", promotion.getSortNo());
        map.put("state", state);
        map.put("stateText", stateText(state));
        map.put("previewText", previewTextOf(tiers));
        map.put("tiers", tiers.stream().map(this::tierView).toList());
        map.put("createdAt", promotion.getCreatedAt());
        return map;
    }

    private Map<String, Object> tierView(PromotionTier tier) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("thresholdAmount", scale(tier.getThresholdAmount()));
        map.put("discountAmount", scale(tier.getDiscountAmount()));
        map.put("text", tierText(tier.getThresholdAmount(), tier.getDiscountAmount()));
        return map;
    }

    /** 买家可见文案，如「满 200 减 30」；试算、管理端、H5 共用。 */
    public String tierText(BigDecimal threshold, BigDecimal discount) {
        return "满 " + plain(threshold) + " 减 " + plain(discount);
    }

    /** 活动档位摘要，如「满 200 减 30 · 满 500 减 80」。 */
    public String previewTextOf(List<PromotionTier> tiers) {
        if (tiers == null || tiers.isEmpty()) {
            return "";
        }
        List<String> texts = tiers.stream()
                .sorted(Comparator.comparing(PromotionTier::getThresholdAmount))
                .map(tier -> tierText(tier.getThresholdAmount(), tier.getDiscountAmount()))
                .toList();
        return String.join(" · ", texts);
    }

    private String stateOf(Promotion promotion, LocalDateTime now) {
        if (promotion.getEnabled() == null || promotion.getEnabled() != 1) {
            return STATE_DISABLED;
        }
        if (now.isBefore(promotion.getStartTime())) {
            return STATE_UPCOMING;
        }
        if (!now.isBefore(promotion.getEndTime())) {
            return STATE_ENDED;
        }
        return STATE_RUNNING;
    }

    private String stateText(String state) {
        return switch (state) {
            case STATE_RUNNING -> "进行中";
            case STATE_UPCOMING -> "未开始";
            case STATE_ENDED -> "已结束";
            default -> "已停用";
        };
    }

    private BigDecimal scale(BigDecimal value) {
        return value == null ? null : value.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
    }

    private String plain(BigDecimal value) {
        if (value == null) {
            return "0";
        }
        return value.stripTrailingZeros().toPlainString();
    }
}
