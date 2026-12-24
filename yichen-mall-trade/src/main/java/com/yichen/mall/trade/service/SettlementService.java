package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.SettlementCreateRequest;
import com.yichen.mall.trade.dto.SettlementView;
import com.yichen.mall.trade.entity.Settlement;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.RefundMapper;
import com.yichen.mall.trade.mapper.SettlementMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * 店铺结算对账（M51）。
 *
 * <p>三条硬口径：
 * <ol>
 *   <li>金额只调 {@code OrderMapper.sumPayAmountBetween} 与 {@code RefundMapper.sumRefundedBetween}，
 *       计数只调 {@code countPaidBetween} / {@code countRefundedBetween}——与运营看板同一批聚合，
 *       所以同区间的 {@code netGmv} 与看板净 GMV 必然相等，结算域禁止另写聚合 SQL；</li>
 *   <li>单子是快照：生成后只能确认或作废，金额不再随新订单/新退款变动；</li>
 *   <li>不建唯一键（作废后重生成同区间会撞键），唯一性由「同租户非作废且区间相交」现查保证。</li>
 * </ol>
 *
 * <p>区间一律左闭右开 {@code [periodStart 00:00, periodEnd 00:00)}，与 {@code DashboardRange} 一致。
 */
@Service
public class SettlementService {

    /** 0 待确认。 */
    public static final int STATUS_PENDING = 0;

    /** 1 已确认。 */
    public static final int STATUS_CONFIRMED = 1;

    /** 2 已作废。 */
    public static final int STATUS_VOID = 2;

    /** 单张结算单最长跨度（天），避免一次结算两年数据把库扫穿。 */
    private static final long MAX_SPAN_DAYS = 366;

    /** 佣金率上限：0.9999 已是「九成九九归平台」，再大没有业务含义。 */
    private static final BigDecimal MAX_RATE = new BigDecimal("0.9999");

    /** 金额保留两位。 */
    private static final int SCALE_AMOUNT = 2;

    /** 佣金率保留四位。 */
    private static final int SCALE_RATE = 4;

    private static final int REMARK_MAX = 200;

    private static final int DEFAULT_PAGE_SIZE = 20;

    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    private final SettlementMapper settlementMapper;
    private final OrderMapper orderMapper;
    private final RefundMapper refundMapper;
    private final BigDecimal commissionRate;

    public SettlementService(SettlementMapper settlementMapper,
                             OrderMapper orderMapper,
                             RefundMapper refundMapper,
                             @Value("${yichen.mall.settlement.commission-rate:0}") BigDecimal commissionRate) {
        this.settlementMapper = settlementMapper;
        this.orderMapper = orderMapper;
        this.refundMapper = refundMapper;
        this.commissionRate = normalizeRate(commissionRate);
    }

    /**
     * 生成结算单：校验区间 → 查重叠 → 聚合 → 落快照。
     *
     * <p>聚合与插入同一事务，避免「算出金额但插入失败」留下半张单。
     */
    @Transactional(rollbackFor = Exception.class)
    public SettlementView create(SettlementCreateRequest request) {
        LocalDate start = request.getPeriodStart();
        LocalDate end = request.getPeriodEnd();
        validatePeriod(start, end);
        String remark = trimToNull(request.getRemark());
        if (remark != null && remark.length() > REMARK_MAX) {
            throw new BizException("备注最多 " + REMARK_MAX + " 字");
        }
        rejectOverlap(start, end);

        LocalDateTime from = start.atStartOfDay();
        LocalDateTime to = end.atStartOfDay();
        BigDecimal gmv = money(orderMapper.sumPayAmountBetween(from, to));
        long orderCount = orderMapper.countPaidBetween(from, to);
        BigDecimal refundAmount = money(refundMapper.sumRefundedBetween(from, to));
        long refundCount = refundMapper.countRefundedBetween(from, to);

        BigDecimal netGmv = gmv.subtract(refundAmount).max(BigDecimal.ZERO)
                .setScale(SCALE_AMOUNT, RoundingMode.HALF_UP);
        BigDecimal commission = netGmv.multiply(commissionRate).setScale(SCALE_AMOUNT, RoundingMode.HALF_UP);
        BigDecimal settleAmount = netGmv.subtract(commission).setScale(SCALE_AMOUNT, RoundingMode.HALF_UP);

        Settlement settlement = new Settlement();
        settlement.setSettleNo(nextSettleNo());
        settlement.setPeriodStart(start);
        settlement.setPeriodEnd(end);
        settlement.setOrderCount((int) orderCount);
        settlement.setGmv(gmv);
        settlement.setRefundCount((int) refundCount);
        settlement.setRefundAmount(refundAmount);
        settlement.setNetGmv(netGmv);
        settlement.setCommissionRate(commissionRate);
        settlement.setCommissionAmount(commission);
        settlement.setSettleAmount(settleAmount);
        settlement.setStatus(STATUS_PENDING);
        settlement.setRemark(remark);
        settlementMapper.insert(settlement);
        return toView(settlement);
    }

    /** 管理端列表：按状态与「开始日期」区间筛选，最近的区间在前。 */
    public PageResult<SettlementView> page(Integer status, LocalDate from, LocalDate to,
                                           long pageNo, long pageSize) {
        LambdaQueryWrapper<Settlement> wrapper = new LambdaQueryWrapper<Settlement>()
                .eq(status != null, Settlement::getStatus, status)
                .ge(from != null, Settlement::getPeriodStart, from)
                .le(to != null, Settlement::getPeriodStart, to)
                .orderByDesc(Settlement::getPeriodStart)
                .orderByDesc(Settlement::getId);
        Page<Settlement> page = settlementMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)),
                wrapper);
        List<SettlementView> records = page.getRecords().stream().map(this::toView).toList();
        return PageResult.of(page.getTotal(), records);
    }

    public SettlementView detail(Long id) {
        return toView(require(id));
    }

    /** 确认：{@code 0 → 1} 条件更新，抢不到流转权就按现值报错。 */
    @Transactional(rollbackFor = Exception.class)
    public SettlementView confirm(Long id, String operator) {
        return transit(id, STATUS_CONFIRMED, operator, null, "确认");
    }

    /** 作废：{@code 0 → 2} 条件更新；已确认的单不能作废（要冲正就走线下流程，一期不做）。 */
    @Transactional(rollbackFor = Exception.class)
    public SettlementView voidOne(Long id, String operator, String remark) {
        String note = trimToNull(remark);
        if (note != null && note.length() > REMARK_MAX) {
            throw new BizException("备注最多 " + REMARK_MAX + " 字");
        }
        return transit(id, STATUS_VOID, operator, note, "作废");
    }

    private SettlementView transit(Long id, int target, String operator, String remark, String action) {
        Settlement current = require(id);
        if (!Integer.valueOf(STATUS_PENDING).equals(current.getStatus())) {
            throw new BizException("只有待确认的结算单可以" + action + "，当前状态："
                    + SettlementView.labelOf(current.getStatus()));
        }
        int rows = settlementMapper.update(null, new LambdaUpdateWrapper<Settlement>()
                .eq(Settlement::getId, id)
                .eq(Settlement::getStatus, STATUS_PENDING)
                .set(Settlement::getStatus, target)
                .set(Settlement::getSettledBy, operator)
                .set(Settlement::getSettledAt, LocalDateTime.now())
                .set(remark != null, Settlement::getRemark, remark));
        if (rows == 0) {
            Settlement latest = require(id);
            throw new BizException("结算单已被" + SettlementView.labelOf(latest.getStatus())
                    + "，请刷新后重试");
        }
        return toView(require(id));
    }

    private Settlement require(Long id) {
        Settlement settlement = id == null ? null : settlementMapper.selectById(id);
        if (settlement == null) {
            throw new BizException("结算单不存在");
        }
        return settlement;
    }

    private void validatePeriod(LocalDate start, LocalDate end) {
        if (start == null || end == null) {
            throw new BizException("结算区间不能为空");
        }
        if (!start.isBefore(end)) {
            throw new BizException("结算区间开始日期必须早于结束日期");
        }
        if (ChronoUnit.DAYS.between(start, end) > MAX_SPAN_DAYS) {
            throw new BizException("结算区间最长 " + MAX_SPAN_DAYS + " 天");
        }
        if (end.isAfter(LocalDate.now().plusDays(1))) {
            throw new BizException("结算区间结束日期不能晚于明天");
        }
    }

    private void rejectOverlap(LocalDate start, LocalDate end) {
        Settlement conflict = settlementMapper.selectOne(new LambdaQueryWrapper<Settlement>()
                .ne(Settlement::getStatus, STATUS_VOID)
                .lt(Settlement::getPeriodStart, end)
                .gt(Settlement::getPeriodEnd, start)
                .orderByAsc(Settlement::getId)
                .last("LIMIT 1"));
        if (conflict != null) {
            throw new BizException("结算区间与结算单 " + conflict.getSettleNo() + "（"
                    + conflict.getPeriodStart() + " ~ " + SettlementView.lastDay(conflict.getPeriodEnd())
                    + "）重叠，请先作废该单或换一个区间");
        }
    }

    /**
     * 单号：{@code ST + yyyyMMdd（生成日）+ 6 位当日序号}。
     *
     * <p>没有唯一键兜底，所以生成后再查一次占用情况，撞号就顺延（并发下也只是把序号往后排）。
     */
    private String nextSettleNo() {
        String prefix = "ST" + LocalDate.now().format(DAY);
        long seq = settlementMapper.selectCount(new LambdaQueryWrapper<Settlement>()
                .likeRight(Settlement::getSettleNo, prefix)) + 1;
        for (int i = 0; i < 5; i++) {
            String candidate = prefix + String.format("%06d", seq + i);
            long used = settlementMapper.selectCount(new LambdaQueryWrapper<Settlement>()
                    .eq(Settlement::getSettleNo, candidate));
            if (used == 0) {
                return candidate;
            }
        }
        throw new BizException("结算单号生成失败，请重试");
    }

    private SettlementView toView(Settlement settlement) {
        boolean partial = settlement.getPeriodEnd() != null
                && settlement.getPeriodEnd().isAfter(LocalDate.now());
        return SettlementView.of(settlement, partial);
    }

    private static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(SCALE_AMOUNT, RoundingMode.HALF_UP);
    }

    /** 佣金率归一：null / 负数 / 超过 0.9999 一律按 0 处理（不因一条错误配置让结算接口 500）。 */
    static BigDecimal normalizeRate(BigDecimal rate) {
        if (rate == null || rate.signum() < 0 || rate.compareTo(MAX_RATE) > 0) {
            return BigDecimal.ZERO.setScale(SCALE_RATE, RoundingMode.HALF_UP);
        }
        return rate.setScale(SCALE_RATE, RoundingMode.HALF_UP);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
