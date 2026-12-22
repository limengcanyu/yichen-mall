package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.entity.MemberLevel;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.PointAccount;
import com.yichen.mall.trade.entity.PointLog;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.PointAccountMapper;
import com.yichen.mall.trade.mapper.PointLogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 会员积分服务（M32）：余额、抵扣、发放在这里的唯一实现。
 *
 * <p>四条不变量：
 * <ol>
 *   <li>可用积分 = {@code points − locked_points}，所有变动都是条件 UPDATE，只有影响行数 1 才算成功；</li>
 *   <li>下单只冻结，支付成功才从余额扣减（{@code settleDeduct} 一条 SQL 同时改两个字段）；</li>
 *   <li>发放按「实付 − 运费」× 当时等级倍率向下取整，成长值 1 元 = 1，退款整单时按快照扣回；</li>
 *   <li>积分抵扣金额 = {@code points_used / rate}，{@code points_used} 恒为 rate 的整数倍。</li>
 * </ol>
 */
@Service
public class PointService {

    private static final Logger log = LoggerFactory.getLogger(PointService.class);

    private static final int AMOUNT_SCALE = 2;
    private static final BigDecimal MIN_PAY = new BigDecimal("0.01");
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final PointAccountMapper accountMapper;
    private final PointLogMapper logMapper;
    private final OrderMapper orderMapper;
    private final MemberLevelService memberLevelService;

    /** 多少积分抵 1 元 */
    private final int rate;
    private final boolean enabled;

    public PointService(PointAccountMapper accountMapper, PointLogMapper logMapper, OrderMapper orderMapper,
                        MemberLevelService memberLevelService,
                        @Value("${yichen.mall.points.rate:100}") int rate,
                        @Value("${yichen.mall.points.enabled:true}") boolean enabled) {
        this.accountMapper = accountMapper;
        this.logMapper = logMapper;
        this.orderMapper = orderMapper;
        this.memberLevelService = memberLevelService;
        this.rate = rate <= 0 ? 100 : rate;
        this.enabled = enabled;
    }

    public boolean enabled() {
        return enabled;
    }

    public int rate() {
        return rate;
    }

    /** 可用积分（余额 − 冻结）；游客与未开通账户一律 0。 */
    public long available(Long userId) {
        if (!enabled || userId == null || userId <= 0) {
            return 0L;
        }
        PointAccount account = accountMapper.selectByMember(userId);
        return account == null ? 0L : nz(account.getPoints()) - nz(account.getLockedPoints());
    }

    /**
     * 会员积分总览：余额 / 冻结 / 可用 / 成长值 / 当前等级 / 下一等级与进度。
     *
     * <p>H5「我的」与「我的积分」两页共用，等级与进度都按当前模板现算，不读任何冗余等级字段。
     */
    public Map<String, Object> view(Long userId) {
        PointAccount account = userId == null || userId <= 0 ? null : accountMapper.selectByMember(userId);
        long points = account == null ? 0L : nz(account.getPoints());
        long locked = account == null ? 0L : nz(account.getLockedPoints());
        long growth = account == null ? 0L : nz(account.getGrowth());
        MemberLevel level = memberLevelService.levelOf(growth);
        MemberLevel next = memberLevelService.nextLevelOf(growth);
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("points", points);
        map.put("lockedPoints", locked);
        map.put("availablePoints", Math.max(0L, points - locked));
        map.put("growth", growth);
        map.put("rate", rate);
        map.put("enabled", enabled);
        map.put("levelCode", level == null ? null : level.getCode());
        map.put("levelName", level == null ? "普通会员" : level.getName());
        map.put("pointRate", level == null ? BigDecimal.ONE.setScale(2) : level.getPointRate());
        if (next == null) {
            map.put("nextLevelCode", null);
            map.put("nextLevelName", null);
            map.put("nextGrowthMin", null);
            map.put("growthGap", null);
            map.put("progress", 100);
        } else {
            long nextMin = next.getGrowthMin() == null ? 0L : next.getGrowthMin();
            long base = level == null || level.getGrowthMin() == null ? 0L : level.getGrowthMin();
            long span = Math.max(1L, nextMin - base);
            long done = Math.min(span, Math.max(0L, growth - base));
            map.put("nextLevelCode", next.getCode());
            map.put("nextLevelName", next.getName());
            map.put("nextGrowthMin", nextMin);
            map.put("growthGap", Math.max(0L, nextMin - growth));
            map.put("progress", (int) Math.round(done * 100.0 / span));
        }
        return map;
    }

    /**
     * 规整本次可用积分：游客或关闭开关时恒 0，超出上限/非整数倍一律向下收敛，并回写给调用方落快照。
     *
     * @param baseAmount 抵扣前的商品额（{@code total − promotion − coupon}）
     */
    public long normalizeUsed(Long userId, BigDecimal baseAmount, Integer requested) {
        if (requested == null || requested <= 0) {
            return 0L;
        }
        if (!enabled) {
            return 0L;
        }
        if (userId == null || userId <= 0) {
            throw new BizException("游客暂不支持积分抵扣，登录后即可使用");
        }
        long maxPoints = maxPoints(userId, baseAmount);
        long wanted = (requested / rate) * (long) rate;
        if (wanted <= 0) {
            return 0L;
        }
        return Math.min(wanted, maxPoints);
    }

    /** 当前商品额下最多可抵扣的积分（已收敛到 rate 的整数倍）。 */
    public long maxPoints(Long userId, BigDecimal baseAmount) {
        if (!enabled || baseAmount == null) {
            return 0L;
        }
        // 抵扣后实付至少 0.01：可抵扣金额上限 = base − 0.01，再按整元换算成积分
        BigDecimal cap = baseAmount.subtract(MIN_PAY).setScale(AMOUNT_SCALE, RoundingMode.DOWN);
        if (cap.signum() <= 0) {
            return 0L;
        }
        long maxYuan = cap.setScale(0, RoundingMode.DOWN).longValue();
        long byYuan = maxYuan * rate;
        // 余额也未必是 rate 的整数倍（历史上可能有零头），统一向下收敛，保证 points_used 恒为整数倍
        long usable = available(userId);
        return Math.max(0L, Math.min(byYuan, usable) / rate * rate);
    }

    /** 积分数量换算成抵扣金额。 */
    public BigDecimal amountOf(long usedPoints) {
        if (usedPoints <= 0) {
            return BigDecimal.ZERO.setScale(AMOUNT_SCALE);
        }
        return BigDecimal.valueOf(usedPoints)
                .divide(BigDecimal.valueOf(rate), AMOUNT_SCALE, RoundingMode.HALF_UP);
    }

    /** 下单冻结：可用不足直接报业务错误，由调用方回滚整单（订单/库存/券一起撤）。 */
    @Transactional
    public void freeze(Long userId, long usedPoints) {
        if (usedPoints <= 0) {
            return;
        }
        ensureAccount(userId);
        if (accountMapper.freeze(userId, usedPoints) == 0) {
            throw new BizException("积分可用额度不足，请刷新后重试");
        }
    }

    /** 取消/超时关单：释放冻结积分（不落流水，未真正扣减过）。 */
    @Transactional
    public void release(Order order) {
        long used = order == null || order.getPointsUsed() == null ? 0L : order.getPointsUsed();
        if (used <= 0 || order.getUserId() == null || order.getUserId() <= 0) {
            return;
        }
        accountMapper.release(order.getUserId(), used);
    }

    /**
     * 支付成功：冻结转扣减 → 按「实付 − 运费」发放积分与成长值 → 回写订单 {@code earnedPoints}。
     *
     * <p>积分发放失败只 warn 不阻断支付（与库存流水旁路同一取舍）：钱已经收了，
     * 不能因为积分账户异常把支付确认整单回滚。
     */
    @Transactional
    public void settle(Order order) {
        Long userId = order.getUserId();
        if (!enabled || userId == null || userId <= 0) {
            return;
        }
        long used = order.getPointsUsed() == null ? 0L : order.getPointsUsed();
        try {
            ensureAccount(userId);
            if (used > 0 && accountMapper.settleDeduct(userId, used) > 0) {
                writeLog(userId, PointLog.TYPE_USE, -used, order.getOrderNo(),
                        "订单抵扣 " + used + " 积分");
            }
            BigDecimal goods = order.goodsPayable();
            if (goods.signum() <= 0) {
                return;
            }
            PointAccount account = accountMapper.selectByMember(userId);
            long growthBefore = account == null ? 0L : nz(account.getGrowth());
            BigDecimal rateOfLevel = memberLevelService.rateOf(growthBefore);
            long growthGain = goods.setScale(0, RoundingMode.DOWN).longValue();
            long earned = goods.multiply(rateOfLevel).setScale(0, RoundingMode.DOWN).longValue();
            if (earned <= 0 && growthGain <= 0) {
                return;
            }
            accountMapper.earn(userId, earned, growthGain);
            writeLog(userId, PointLog.TYPE_EARN, earned, order.getOrderNo(),
                    "消费获得（" + memberLevelService.rateOf(growthBefore).stripTrailingZeros().toPlainString()
                            + " 倍积分）");
            order.setEarnedPoints((int) earned);
            orderMapper.markEarnedPoints(order.getId(), (int) earned);
        } catch (RuntimeException e) {
            log.warn("订单 {} 积分结算失败，支付结果不回滚：{}", order.getOrderNo(), e.getMessage());
        }
    }

    /**
     * 整单退款完成：退回本单抵扣的积分，扣回本单获得的积分与成长值（都不允许为负）。
     *
     * <p>部分退款与换货不动积分（与优惠券同口径），由调用方只在整单退款时调用。
     */
    @Transactional
    public void onFullRefund(Order order) {
        Long userId = order == null ? null : order.getUserId();
        if (!enabled || userId == null || userId <= 0) {
            return;
        }
        long used = order.getPointsUsed() == null ? 0L : order.getPointsUsed();
        long earned = order.getEarnedPoints() == null ? 0L : order.getEarnedPoints();
        if (used <= 0 && earned <= 0) {
            return;
        }
        try {
            ensureAccount(userId);
            if (earned > 0) {
                accountMapper.clawback(userId, earned, earned);
                writeLog(userId, PointLog.TYPE_CLAWBACK, -earned, order.getOrderNo(),
                        "整单退款扣回消费所得");
            }
            if (used > 0) {
                accountMapper.refundBack(userId, used);
                writeLog(userId, PointLog.TYPE_RETURN, used, order.getOrderNo(), "整单退款退回抵扣积分");
            }
        } catch (RuntimeException e) {
            log.warn("订单 {} 退款时积分回退失败，需人工核对：{}", order.getOrderNo(), e.getMessage());
        }
    }

    /**
     * 评价奖励发放（M33）：只加余额、不加成长值，流水 {@code type=5}。
     *
     * <p>返回实际发放的积分（0 = 没发：积分功能关闭 / 游客 / 奖励为 0 / 账户异常）。
     * 发放失败只 warn 不阻断评价提交——评价是买家行为，不能因为积分账户异常让评价 500
     * （与 {@link #settle(Order)} 同一取舍）。幂等由调用方保证（一条订单明细只允许一条评价）。
     */
    @Transactional
    public int grantCommentReward(Long userId, int points, String orderNo, String remark) {
        if (!enabled || userId == null || userId <= 0 || points <= 0) {
            return 0;
        }
        try {
            ensureAccount(userId);
            if (accountMapper.earn(userId, points, 0L) == 0) {
                return 0;
            }
            writeLog(userId, PointLog.TYPE_COMMENT, points, orderNo, remark);
            return points;
        } catch (RuntimeException e) {
            log.warn("会员 {} 评价奖励 {} 积分发放失败，评价不回滚：{}", userId, points, e.getMessage());
            return 0;
        }
    }

    /**
     * 签到奖励发放（M34）：只加余额、不加成长值，流水 {@code type=6}。
     *
     * <p>返回实际发放的积分（0 = 没发：积分功能关闭 / 游客 / 奖励为 0 / 账户异常）。
     * 发放失败只 warn：签到记录已落库，由调用方把 {@code reward_points} 快照收敛为 0，
     * 不能让积分账户异常把签到接口打成 500（与评价奖励同一取舍）。
     */
    @Transactional
    public int grantSignInReward(Long userId, int points, String remark) {
        if (!enabled || userId == null || userId <= 0 || points <= 0) {
            return 0;
        }
        try {
            ensureAccount(userId);
            if (accountMapper.earn(userId, points, 0L) == 0) {
                return 0;
            }
            writeLog(userId, PointLog.TYPE_SIGN_IN, points, null, remark);
            return points;
        } catch (RuntimeException e) {
            log.warn("会员 {} 签到奖励 {} 积分发放失败，签到记录保留：{}", userId, points, e.getMessage());
            return 0;
        }
    }

    /**
     * 积分兑换扣减（M35）：扣「可用余额」换券，流水 {@code type=7}，返回扣后可用积分。
     *
     * <p>与下单抵扣的区别：不冻结、不结算，一步扣到底；条件 UPDATE 同时要求余额够且
     * 扣完不低于冻结额度，下单中的冻结分不可被兑换侵占。失败抛 {@link BizException}，
     * 由调用方事务回滚已发的券。
     */
    @Transactional
    public long consume(Long userId, int points, String remark) {
        if (!enabled) {
            throw new BizException("积分功能未开启");
        }
        if (userId == null || userId <= 0) {
            throw new BizException("请先登录会员后再兑换");
        }
        if (points <= 0) {
            throw new BizException("兑换所需积分必须大于 0");
        }
        ensureAccount(userId);
        if (accountMapper.consume(userId, points) == 0) {
            long available = available(userId);
            throw new BizException("积分不足，还差 " + Math.max(0L, points - available) + " 分");
        }
        writeLog(userId, PointLog.TYPE_EXCHANGE, -points, null, remark);
        return available(userId);
    }

    /** 会员积分明细分页；{@code type} 非法或为空返回全部。 */
    public PageResult<Map<String, Object>> logs(Long userId, long pageNo, long pageSize, Integer type) {
        if (userId == null || userId <= 0) {
            throw new BizException("请先登录");
        }
        LambdaQueryWrapper<PointLog> wrapper = new LambdaQueryWrapper<PointLog>()
                .eq(PointLog::getMemberId, userId)
                .eq(type != null && type >= 1 && type <= 7, PointLog::getType, type)
                .orderByDesc(PointLog::getId);
        Page<PointLog> page = logMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)), wrapper);
        List<Map<String, Object>> records = page.getRecords().stream().map(item -> {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", item.getId());
            map.put("type", item.getType());
            map.put("typeText", typeText(item.getType()));
            map.put("points", item.getPoints());
            map.put("balanceAfter", item.getBalanceAfter());
            map.put("orderNo", item.getOrderNo());
            map.put("remark", item.getRemark());
            map.put("createdAt", item.getCreatedAt());
            return map;
        }).toList();
        return PageResult.of(page.getTotal(), records);
    }

    /** 管理端会员详情用：最近若干条流水（不分页）。 */
    public List<Map<String, Object>> recentLogs(Long userId, int limit) {
        int size = Math.min(Math.max(1, limit), MAX_PAGE_SIZE);
        return logs(userId, 1, size, null).getRecords();
    }

    private void ensureAccount(Long userId) {
        accountMapper.insertIgnore(userId);
    }

    private void writeLog(Long userId, int type, long points, String orderNo, String remark) {
        PointAccount account = accountMapper.selectByMember(userId);
        PointLog item = new PointLog();
        item.setTenantId(0L);
        item.setMemberId(userId);
        item.setType(type);
        item.setPoints(points);
        item.setBalanceAfter(account == null ? Math.max(0L, points) : nz(account.getPoints()));
        item.setOrderNo(orderNo);
        item.setRemark(remark);
        item.setCreatedAt(LocalDateTime.now());
        logMapper.insert(item);
    }

    private String typeText(Integer type) {
        if (type == null) {
            return "变动";
        }
        return switch (type) {
            case PointLog.TYPE_EARN -> "消费获得";
            case PointLog.TYPE_USE -> "下单抵扣";
            case PointLog.TYPE_RETURN -> "退款退回";
            case PointLog.TYPE_CLAWBACK -> "退款扣回";
            case PointLog.TYPE_COMMENT -> "评价奖励";
            case PointLog.TYPE_SIGN_IN -> "签到奖励";
            case PointLog.TYPE_EXCHANGE -> "积分兑换";
            default -> "变动";
        };
    }

    private long nz(Long value) {
        return value == null ? 0L : value;
    }
}
