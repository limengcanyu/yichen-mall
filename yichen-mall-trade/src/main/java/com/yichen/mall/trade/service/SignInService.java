package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.SignInRuleRequest;
import com.yichen.mall.trade.entity.MemberSignIn;
import com.yichen.mall.trade.entity.SignInRule;
import com.yichen.mall.trade.mapper.MemberSignInMapper;
import com.yichen.mall.trade.mapper.SignInRuleMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 会员签到服务（M34）：规则主数据 + 「一次签到发多少分」的唯一算法。
 *
 * <p>四条不变量：
 * <ol>
 *   <li>一天一人一行：唯一键 {@code uk_sign_in_member_date} 是唯一真相，并发重复由数据库拒绝；</li>
 *   <li>连续天数只认「昨天那一条」的快照，不扫描历史；断了就归 1；</li>
 *   <li>奖励 = {@code basePoints + (连续天数 % cycleDays == 0 ? cycleBonus : 0)}，只加余额不加成长值；</li>
 *   <li>签到日期统一按配置时区（默认 {@code Asia/Shanghai}）的自然日，不吃 JVM 默认时区。</li>
 * </ol>
 */
@Service
public class SignInService {

    private static final Logger log = LoggerFactory.getLogger(SignInService.class);

    private static final int DEFAULT_SORT_NO = 10;
    private static final int MAX_SORT_NO = 9999;
    private static final int DEFAULT_CYCLE_DAYS = 7;
    private static final int MAX_CYCLE_DAYS = 30;
    private static final int ENABLED_YES = 1;
    private static final int ENABLED_NO = 0;
    private static final int MAX_POINTS = 10000;
    private static final int NAME_MAX = 32;

    private final SignInRuleMapper ruleMapper;
    private final MemberSignInMapper signInMapper;
    private final PointService pointService;
    private final ZoneId zone;

    public SignInService(SignInRuleMapper ruleMapper, MemberSignInMapper signInMapper, PointService pointService,
                         @Value("${yichen.mall.sign-in.zone:Asia/Shanghai}") String zoneName) {
        this.ruleMapper = ruleMapper;
        this.signInMapper = signInMapper;
        this.pointService = pointService;
        this.zone = zoneOf(zoneName);
    }

    /**
     * 当前生效规则：{@code enabled=1} 中 {@code sort_no, id} 最小的那条。
     *
     * @return 没有启用规则时返回 {@code null}（语义是「签到活动关闭」）
     */
    public SignInRule current() {
        return ruleMapper.selectOne(new LambdaQueryWrapper<SignInRule>()
                .eq(SignInRule::getEnabled, ENABLED_YES)
                .orderByAsc(SignInRule::getSortNo)
                .orderByAsc(SignInRule::getId)
                .last("LIMIT 1"));
    }

    /**
     * 买家端规则提示：无启用规则时 {@code enabled=false}、数值全 0、文案为空串，前端据此隐藏签到入口。
     */
    public Map<String, Object> mallView() {
        SignInRule rule = current();
        boolean enabled = rule != null;
        int base = enabled ? nz(rule.getBasePoints()) : 0;
        int cycleDays = enabled ? nz(rule.getCycleDays()) : 0;
        int bonus = enabled ? nz(rule.getCycleBonus()) : 0;
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("enabled", enabled);
        view.put("basePoints", base);
        view.put("cycleDays", cycleDays);
        view.put("cycleBonus", bonus);
        view.put("maxDailyPoints", base + bonus);
        view.put("text", enabled ? textOf(base, cycleDays, bonus) : "");
        return view;
    }

    /**
     * 会员签到面板：规则、今日是否已签、当前连续天数、累计天数、本月日历、今天可拿/已拿与距下次周期奖励天数。
     *
     * <p>{@code continuousDays} 在「今天还没签」时取昨天的快照（即「已经连签了几天」），
     * 让 H5 不用自己猜；{@code nextPoints} 是「现在点一下能拿多少」。
     */
    public Map<String, Object> memberView(Long userId) {
        if (userId == null || userId <= 0) {
            throw new BizException("请先登录");
        }
        LocalDate today = LocalDate.now(zone);
        SignInRule rule = current();
        MemberSignIn todayRecord = signInMapper.selectByDate(userId, today);
        MemberSignIn yesterday = signInMapper.selectByDate(userId, today.minusDays(1));
        boolean todaySigned = todayRecord != null;
        int continuous = todaySigned ? Math.max(1, nz(todayRecord.getContinuousDays()))
                : (yesterday == null ? 0 : Math.max(1, nz(yesterday.getContinuousDays())));
        int afterToday = todaySigned ? continuous : continuous + 1;
        int nextPoints = todaySigned ? nz(todayRecord.getRewardPoints()) : rewardOf(afterToday, rule);
        List<String> monthDates = new ArrayList<>();
        for (LocalDate date : signInMapper.selectDates(userId, today.withDayOfMonth(1),
                today.withDayOfMonth(today.lengthOfMonth()))) {
            monthDates.add(date.toString());
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("rule", mallView());
        view.put("today", today.toString());
        view.put("todaySigned", todaySigned);
        view.put("continuousDays", continuous);
        view.put("totalDays", signInMapper.countByMember(userId));
        view.put("todayPoints", todaySigned ? nz(todayRecord.getRewardPoints()) : 0);
        view.put("nextPoints", nextPoints);
        view.put("nextBonusDays", nextBonusDays(afterToday, rule));
        view.put("monthSignedCount", monthDates.size());
        view.put("monthDates", monthDates);
        return view;
    }

    /**
     * 签到：算连续天数 → 先落记录（唯一键兜底）→ 再发积分 → 发放失败把快照收敛为 0。
     *
     * <p>不加事务注解：插入与发放各自独立提交，「记录已存在但积分没到账」的最坏情况是
     * 快照为 0 且可人工补，比「积分发了但记录回滚」可控。
     */
    public Map<String, Object> sign(Long userId) {
        if (userId == null || userId <= 0) {
            throw new BizException("请先登录");
        }
        SignInRule rule = current();
        if (rule == null) {
            throw new BizException("签到活动已关闭");
        }
        LocalDate today = LocalDate.now(zone);
        MemberSignIn yesterday = signInMapper.selectByDate(userId, today.minusDays(1));
        int continuous = yesterday == null ? 1 : Math.max(1, nz(yesterday.getContinuousDays())) + 1;
        int base = nz(rule.getBasePoints());
        int cycleDays = nz(rule.getCycleDays());
        int bonus = cycleDays > 0 && continuous % cycleDays == 0 ? nz(rule.getCycleBonus()) : 0;
        MemberSignIn record = new MemberSignIn();
        record.setTenantId(TenantContext.getTenantId());
        record.setMemberId(userId);
        record.setSignDate(today);
        record.setContinuousDays(continuous);
        record.setBasePoints(base);
        record.setBonusPoints(bonus);
        record.setRewardPoints(base + bonus);
        try {
            signInMapper.insert(record);
        } catch (DuplicateKeyException e) {
            throw new BizException("今天已经签到过了");
        }
        int points = pointService.grantSignInReward(userId, base + bonus, remarkOf(today, continuous, bonus));
        if (points == 0 && base + bonus > 0) {
            signInMapper.clearRewardPoints(record.getId());
            log.warn("会员 {} 签到 {} 积分发放失败，签到记录保留并收敛为 0", userId, base + bonus);
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("points", points);
        view.put("basePoints", base);
        view.put("bonusPoints", bonus);
        view.put("continuousDays", continuous);
        view.put("todaySigned", true);
        view.put("nextBonusDays", nextBonusDays(continuous, rule));
        view.put("totalDays", signInMapper.countByMember(userId));
        return view;
    }

    /** 管理端读取：返回当前规则（含停用项，便于重新启用）+ 今日签到人数；没有记录时返回 {@code null}。 */
    public Map<String, Object> adminDetail() {
        SignInRule rule = first();
        if (rule == null) {
            return null;
        }
        int base = nz(rule.getBasePoints());
        int cycleDays = nz(rule.getCycleDays());
        int bonus = nz(rule.getCycleBonus());
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", rule.getId());
        view.put("name", rule.getName());
        view.put("basePoints", base);
        view.put("cycleDays", cycleDays);
        view.put("cycleBonus", bonus);
        view.put("sortNo", rule.getSortNo());
        view.put("enabled", rule.getEnabled());
        view.put("maxDailyPoints", base + bonus);
        view.put("previewText", textOf(base, cycleDays, bonus));
        view.put("todayCount", signInMapper.countByDate(LocalDate.now(zone)));
        view.put("updatedAt", rule.getUpdatedAt());
        return view;
    }

    /**
     * 保存规则（主数据式 upsert）：没有记录就新建，有记录就覆盖更新并返回最新视图。
     *
     * <p>只影响之后的签到——已发放的积分记在 {@code ums_member_sign_in} 快照里，不回刷。
     */
    public Map<String, Object> adminSave(SignInRuleRequest request) {
        String name = request.getName() == null ? "" : request.getName().trim();
        if (name.isEmpty() || name.length() > NAME_MAX) {
            throw new BizException("规则名称需 1~" + NAME_MAX + " 字");
        }
        int base = request.getBasePoints() == null ? 0 : request.getBasePoints();
        int bonus = request.getCycleBonus() == null ? 0 : request.getCycleBonus();
        if (base < 0 || bonus < 0 || base > MAX_POINTS || bonus > MAX_POINTS) {
            throw new BizException("奖励积分需在 0~" + MAX_POINTS + " 之间");
        }
        if (base == 0 && bonus == 0) {
            throw new BizException("签到奖励至少一项需大于 0");
        }
        int cycleDays = request.getCycleDays() == null ? DEFAULT_CYCLE_DAYS : request.getCycleDays();
        if (cycleDays < 1 || cycleDays > MAX_CYCLE_DAYS) {
            throw new BizException("连签周期需在 1~" + MAX_CYCLE_DAYS + " 天之间");
        }
        int sortNo = request.getSortNo() == null ? DEFAULT_SORT_NO : request.getSortNo();
        if (sortNo < 0 || sortNo > MAX_SORT_NO) {
            throw new BizException("排序需在 0~" + MAX_SORT_NO + " 之间");
        }
        int enabled = request.getEnabled() == null ? ENABLED_YES : request.getEnabled();
        if (enabled != ENABLED_YES && enabled != ENABLED_NO) {
            throw new BizException("启停状态不合法");
        }
        SignInRule rule = first();
        boolean creating = rule == null;
        if (creating) {
            rule = new SignInRule();
            rule.setTenantId(TenantContext.getTenantId());
        }
        rule.setName(name);
        rule.setBasePoints(base);
        rule.setCycleBonus(bonus);
        rule.setCycleDays(cycleDays);
        rule.setSortNo(sortNo);
        rule.setEnabled(enabled);
        if (creating) {
            ruleMapper.insert(rule);
        } else {
            ruleMapper.updateById(rule);
        }
        return adminDetail();
    }

    /** 某次连续天数下应发积分：无启用规则时为 0。 */
    int rewardOf(int continuousDays, SignInRule rule) {
        if (rule == null) {
            return 0;
        }
        int base = nz(rule.getBasePoints());
        int cycleDays = nz(rule.getCycleDays());
        int bonus = cycleDays > 0 && continuousDays > 0 && continuousDays % cycleDays == 0
                ? nz(rule.getCycleBonus()) : 0;
        return base + bonus;
    }

    /** 距下一次周期奖励还差几天（已含今天）；无周期奖励时返回 0。 */
    int nextBonusDays(int continuousDays, SignInRule rule) {
        if (rule == null) {
            return 0;
        }
        int cycleDays = nz(rule.getCycleDays());
        int bonus = nz(rule.getCycleBonus());
        if (cycleDays <= 0 || bonus <= 0) {
            return 0;
        }
        int done = Math.max(1, continuousDays);
        return cycleDays - done % cycleDays;
    }

    /** 文案：三种形态（基础 + 周期 / 只有基础 / 只有周期），管理端预览与 H5 提示共用口径。 */
    String textOf(int base, int cycleDays, int bonus) {
        boolean hasCycle = cycleDays > 0 && bonus > 0;
        if (base > 0 && hasCycle) {
            return "每天签到 +" + base + " 积分，连签 " + cycleDays + " 天再 +" + bonus;
        }
        if (base > 0) {
            return "每天签到 +" + base + " 积分";
        }
        if (hasCycle) {
            return "连签 " + cycleDays + " 天可得 " + bonus + " 积分";
        }
        return "";
    }

    private String remarkOf(LocalDate today, int continuous, int bonus) {
        if (bonus > 0) {
            return today + " 签到（连签 " + continuous + " 天，含周期奖励 " + bonus + "）";
        }
        return today + " 签到（连签 " + continuous + " 天）";
    }

    /** 任意一条规则（含停用），管理端读取与保存用。 */
    private SignInRule first() {
        return ruleMapper.selectOne(new LambdaQueryWrapper<SignInRule>()
                .orderByAsc(SignInRule::getSortNo)
                .orderByAsc(SignInRule::getId)
                .last("LIMIT 1"));
    }

    private ZoneId zoneOf(String name) {
        try {
            return name == null || name.isBlank() ? ZoneId.of("Asia/Shanghai") : ZoneId.of(name.trim());
        } catch (RuntimeException e) {
            log.warn("签到时区 {} 无效，回落 Asia/Shanghai", name);
            return ZoneId.of("Asia/Shanghai");
        }
    }

    private int nz(Integer value) {
        return value == null ? 0 : value;
    }
}
