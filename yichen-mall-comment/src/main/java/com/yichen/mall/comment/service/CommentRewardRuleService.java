package com.yichen.mall.comment.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.comment.dto.CommentRewardRuleRequest;
import com.yichen.mall.comment.entity.CommentRewardRule;
import com.yichen.mall.comment.mapper.CommentRewardRuleMapper;
import com.yichen.mall.common.exception.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 评价奖励规则服务（M33）：规则主数据 + 「一次评价发多少分」的唯一算法。
 *
 * <p>口径固定为「只按是否带图算，不看星级」：奖励 = {@code basePoints + (带图 ? imagePoints : 0)}。
 * 发出去的积分数由 {@code pms_comment.reward_points} 落快照，改规则不回刷历史评价。
 */
@Service
public class CommentRewardRuleService {

    private static final int DEFAULT_SORT_NO = 10;
    private static final int MAX_SORT_NO = 9999;
    private static final int ENABLED_YES = 1;
    private static final int ENABLED_NO = 0;
    private static final int MAX_POINTS = 10000;
    private static final int NAME_MAX = 32;

    private final CommentRewardRuleMapper ruleMapper;

    public CommentRewardRuleService(CommentRewardRuleMapper ruleMapper) {
        this.ruleMapper = ruleMapper;
    }

    /**
     * 当前生效规则：{@code enabled=1} 中 {@code sort_no, id} 最小的那条。
     *
     * @return 没有启用规则时返回 {@code null}（语义是「不发评价奖励」，不阻断评价提交）
     */
    public CommentRewardRule current() {
        return ruleMapper.selectOne(new LambdaQueryWrapper<CommentRewardRule>()
                .eq(CommentRewardRule::getEnabled, ENABLED_YES)
                .orderByAsc(CommentRewardRule::getSortNo)
                .orderByAsc(CommentRewardRule::getId)
                .last("LIMIT 1"));
    }

    /**
     * 一次评价的奖励积分：无启用规则或奖励为 0 时返回 0。
     *
     * <p>只认「有没有图」，与评分、金额、件数都无关；调用方按返回值 0 判断「不需要发放」。
     */
    public int rewardOf(boolean withImage) {
        CommentRewardRule rule = current();
        if (rule == null) {
            return 0;
        }
        int base = nz(rule.getBasePoints());
        int image = withImage ? nz(rule.getImagePoints()) : 0;
        return base + image;
    }

    /**
     * 买家端提示：给评价页顶部文案。
     *
     * <p>无启用规则时 {@code enabled=false}、奖励全 0、文案为空串，前端据此隐藏提示条。
     */
    public Map<String, Object> mallView() {
        CommentRewardRule rule = current();
        Map<String, Object> view = new LinkedHashMap<>();
        boolean enabled = rule != null;
        int base = enabled ? nz(rule.getBasePoints()) : 0;
        int image = enabled ? nz(rule.getImagePoints()) : 0;
        view.put("enabled", enabled);
        view.put("basePoints", base);
        view.put("imagePoints", image);
        view.put("maxPoints", base + image);
        view.put("text", enabled ? textOf(base, image) : "");
        return view;
    }

    /** 管理端读取：返回当前规则（含停用项，便于重新启用）；没有记录时返回 {@code null}。 */
    public Map<String, Object> adminDetail() {
        CommentRewardRule rule = first();
        if (rule == null) {
            return null;
        }
        int base = nz(rule.getBasePoints());
        int image = nz(rule.getImagePoints());
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", rule.getId());
        view.put("name", rule.getName());
        view.put("basePoints", base);
        view.put("imagePoints", image);
        view.put("sortNo", rule.getSortNo());
        view.put("enabled", rule.getEnabled());
        view.put("maxPoints", base + image);
        view.put("previewText", textOf(base, image));
        view.put("updatedAt", rule.getUpdatedAt());
        return view;
    }

    /**
     * 保存规则（主数据式 upsert）：没有记录就新建一条，有记录就覆盖更新并返回最新视图。
     *
     * <p>只影响之后的新评价——已发放的积分记在 {@code pms_comment.reward_points} 快照里，不回刷。
     */
    @Transactional
    public Map<String, Object> adminSave(CommentRewardRuleRequest request) {
        String name = request.getName() == null ? "" : request.getName().trim();
        if (name.isEmpty() || name.length() > NAME_MAX) {
            throw new BizException("规则名称需 1~" + NAME_MAX + " 字");
        }
        int base = request.getBasePoints() == null ? 0 : request.getBasePoints();
        int image = request.getImagePoints() == null ? 0 : request.getImagePoints();
        if (base < 0 || image < 0 || base > MAX_POINTS || image > MAX_POINTS) {
            throw new BizException("奖励积分需在 0~" + MAX_POINTS + " 之间");
        }
        if (base == 0 && image == 0) {
            throw new BizException("奖励积分至少一项需大于 0");
        }
        int sortNo = request.getSortNo() == null ? DEFAULT_SORT_NO : request.getSortNo();
        if (sortNo < 0 || sortNo > MAX_SORT_NO) {
            throw new BizException("排序需在 0~" + MAX_SORT_NO + " 之间");
        }
        int enabled = request.getEnabled() == null ? ENABLED_YES : request.getEnabled();
        if (enabled != ENABLED_YES && enabled != ENABLED_NO) {
            throw new BizException("启停状态不合法");
        }
        CommentRewardRule rule = first();
        boolean creating = rule == null;
        if (creating) {
            rule = new CommentRewardRule();
            rule.setTenantId(TenantContext.getTenantId());
        }
        rule.setName(name);
        rule.setBasePoints(base);
        rule.setImagePoints(image);
        rule.setEnabled(enabled);
        rule.setSortNo(sortNo);
        if (creating) {
            ruleMapper.insert(rule);
        } else {
            ruleMapper.updateById(rule);
        }
        return adminDetail();
    }

    /** 文案：三种形态（双奖励 / 只文字 / 只带图）各一句话，管理端预览与 H5 提示共用口径。 */
    private String textOf(int base, int image) {
        if (base > 0 && image > 0) {
            return "评价可得 " + base + " 积分，带图再 +" + image;
        }
        if (base > 0) {
            return "评价可得 " + base + " 积分";
        }
        if (image > 0) {
            return "带图评价可得 " + image + " 积分";
        }
        return "";
    }

    /** 任意一条规则（含停用），管理端读取与保存用。 */
    private CommentRewardRule first() {
        return ruleMapper.selectOne(new LambdaQueryWrapper<CommentRewardRule>()
                .orderByAsc(CommentRewardRule::getSortNo)
                .orderByAsc(CommentRewardRule::getId)
                .last("LIMIT 1"));
    }

    private int nz(Integer value) {
        return value == null ? 0 : value;
    }
}
