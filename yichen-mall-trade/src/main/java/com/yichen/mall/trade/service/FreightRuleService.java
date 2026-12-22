package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.FreightRuleRequest;
import com.yichen.mall.trade.entity.FreightRule;
import com.yichen.mall.trade.mapper.FreightRuleMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 运费服务（M29）：规则主数据 + 单笔运费的唯一算法。
 *
 * <p>口径固定为「按商品额判定」：商品额 = 订单明细金额之和，不含优惠、不含运费本身。
 * 下单与结算试算都必须调 {@link #freightOf(BigDecimal)}，禁止前端或别处再算一套。
 */
@Service
public class FreightRuleService {

    /** 排序缺省值：新规则排在最后 */
    private static final int DEFAULT_SORT_NO = 10;
    /** 金额显示的小数位 */
    private static final int SCALE = 2;
    private static final int ENABLED_YES = 1;
    private static final int ENABLED_NO = 0;

    private final FreightRuleMapper freightRuleMapper;

    public FreightRuleService(FreightRuleMapper freightRuleMapper) {
        this.freightRuleMapper = freightRuleMapper;
    }

    /**
     * 当前生效规则：{@code enabled=1} 中 {@code sort_no, id} 最小的那条。
     *
     * @return 没有启用规则时返回 {@code null}（语义是「全店免运费」，不阻断下单）
     */
    public FreightRule current() {
        return freightRuleMapper.selectOne(new LambdaQueryWrapper<FreightRule>()
                .eq(FreightRule::getEnabled, ENABLED_YES)
                .orderByAsc(FreightRule::getSortNo)
                .orderByAsc(FreightRule::getId)
                .last("LIMIT 1"));
    }

    /**
     * 单笔运费：商品额达到包邮门槛（且门槛 &gt; 0）免运费，否则收基础运费；无启用规则按 0 元。
     *
     * <p>{@code freeThreshold=0} 表示永久包邮，此时即便配了基础运费也不收——口径写在规则语义里，
     * 避免「0 元门槛」被理解成「所有订单都不达标」。
     */
    public BigDecimal freightOf(BigDecimal totalAmount) {
        FreightRule rule = current();
        if (rule == null) {
            return BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP);
        }
        BigDecimal total = totalAmount == null ? BigDecimal.ZERO : totalAmount;
        BigDecimal threshold = rule.getFreeThreshold() == null ? BigDecimal.ZERO : rule.getFreeThreshold();
        BigDecimal baseFee = rule.getBaseFee() == null ? BigDecimal.ZERO : rule.getBaseFee();
        boolean free = threshold.signum() <= 0 || total.compareTo(threshold) >= 0;
        return (free ? BigDecimal.ZERO : baseFee).setScale(SCALE, RoundingMode.HALF_UP);
    }

    /**
     * 运费展示信息：给结算试算与订单详情复用，保证文案与金额同源。
     *
     * <p>{@code freightText} 是买家可见的一句话，前端不再自己拼。
     */
    public Map<String, Object> described(BigDecimal totalAmount) {
        FreightRule rule = current();
        Map<String, Object> view = new LinkedHashMap<>();
        BigDecimal freight = freightOf(totalAmount);
        view.put("freightAmount", freight);
        if (rule == null) {
            view.put("name", null);
            view.put("freeThreshold", BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP));
            view.put("baseFee", BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP));
            view.put("freeShipping", true);
            view.put("freightText", "全店免运费");
            return view;
        }
        BigDecimal threshold = rule.getFreeThreshold() == null
                ? BigDecimal.ZERO : rule.getFreeThreshold().setScale(SCALE, RoundingMode.HALF_UP);
        BigDecimal baseFee = rule.getBaseFee() == null
                ? BigDecimal.ZERO : rule.getBaseFee().setScale(SCALE, RoundingMode.HALF_UP);
        boolean freeShipping = freight.signum() == 0;
        view.put("name", rule.getName());
        view.put("freeThreshold", threshold);
        view.put("baseFee", baseFee);
        view.put("freeShipping", freeShipping);
        view.put("freightText", freightTextOf(threshold, baseFee, freeShipping));
        return view;
    }

    /** 规则文案：三种形态（永久包邮 / 固定运费 / 满额包邮）各一句话，管理端预览与结算页共用口径。 */
    private String freightTextOf(BigDecimal threshold, BigDecimal baseFee, boolean freeShipping) {
        if (threshold.signum() <= 0) {
            return "全店免运费";
        }
        if (baseFee.signum() <= 0) {
            return "全店免运费";
        }
        if (freeShipping) {
            return "已满 " + plain(threshold) + " 元包邮";
        }
        return "满 " + plain(threshold) + " 元包邮，未满收 " + plain(baseFee) + " 元运费";
    }

    /** 管理端读取：返回当前规则（含停用项，便于重新启用）；没有记录时返回 {@code null}。 */
    public Map<String, Object> adminDetail() {
        FreightRule rule = first();
        if (rule == null) {
            return null;
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", rule.getId());
        view.put("name", rule.getName());
        view.put("freeThreshold", scale(rule.getFreeThreshold()));
        view.put("baseFee", scale(rule.getBaseFee()));
        view.put("sortNo", rule.getSortNo());
        view.put("enabled", rule.getEnabled());
        BigDecimal threshold = scale(rule.getFreeThreshold());
        BigDecimal baseFee = scale(rule.getBaseFee());
        // 与 freightTextOf 同口径：门槛为 0 或基础运费为 0 都算永久包邮，否则文案说免运费、
        // 标记却说不是永久包邮，管理端会出现自相矛盾的两处展示
        boolean permanentFree = threshold.signum() <= 0 || baseFee.signum() <= 0;
        view.put("permanentFree", permanentFree);
        view.put("previewText", freightTextOf(threshold, baseFee, permanentFree));
        view.put("updatedAt", rule.getUpdatedAt());
        return view;
    }

    /**
     * 保存规则（主数据式 upsert）：没有记录就新建一条，有记录就覆盖更新。
     *
     * <p>只影响之后的新订单——历史订单的 {@code freight_amount} 是下单快照，这里不做任何回刷。
     */
    @Transactional
    public Map<String, Object> adminSave(FreightRuleRequest request) {
        BigDecimal threshold = scale(request.getFreeThreshold());
        BigDecimal baseFee = scale(request.getBaseFee());
        if (threshold.compareTo(BigDecimal.ZERO) == 0 && baseFee.signum() > 0) {
            // 永久包邮语义下基础运费不生效，直接归零，避免界面出现「免运费但收 8 元」的矛盾配置
            baseFee = BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP);
        }
        FreightRule rule = first();
        boolean creating = rule == null;
        if (creating) {
            rule = new FreightRule();
            rule.setTenantId(TenantContext.getTenantId());
        }
        rule.setName(request.getName().trim());
        rule.setFreeThreshold(threshold);
        rule.setBaseFee(baseFee);
        rule.setEnabled(request.getEnabled() == null ? ENABLED_YES : request.getEnabled());
        rule.setSortNo(request.getSortNo() == null ? DEFAULT_SORT_NO : request.getSortNo());
        if (rule.getEnabled() != ENABLED_YES && rule.getEnabled() != ENABLED_NO) {
            throw new BizException("启用状态不正确");
        }
        if (creating) {
            freightRuleMapper.insert(rule);
        } else {
            freightRuleMapper.updateById(rule);
        }
        return adminDetail();
    }

    /** 第一条规则（含停用）：单店只有一条主数据，用于读写定位。 */
    private FreightRule first() {
        return freightRuleMapper.selectOne(new LambdaQueryWrapper<FreightRule>()
                .orderByAsc(FreightRule::getSortNo)
                .orderByAsc(FreightRule::getId)
                .last("LIMIT 1"));
    }

    private BigDecimal scale(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(SCALE, RoundingMode.HALF_UP);
    }

    /** 金额转「去尾零」文本：99.00 → 99、8.50 → 8.5，用于文案拼接。 */
    private String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
