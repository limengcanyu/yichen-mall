package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.audit.AuditAction;
import com.yichen.mall.framework.audit.AuditContext;
import com.yichen.mall.framework.audit.OperModules;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.CouponCreateRequest;
import com.yichen.mall.trade.dto.CouponUpdateRequest;
import com.yichen.mall.trade.entity.Coupon;
import com.yichen.mall.trade.entity.UserCoupon;
import com.yichen.mall.trade.mapper.CouponMapper;
import com.yichen.mall.trade.mapper.UserCouponMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 优惠券服务（M22）：领券中心、我的券、结算可用券、下单锁券与退券、管理端模板维护。
 *
 * <p>金额口径：{@code oms_order.coupon_amount} 为优惠额，{@code pay_amount = total_amount - coupon_amount}，
 * 优惠最多减到实付 0.01 元；券状态全部走条件更新，禁止整行覆盖。
 */
@Service
public class CouponService {

    /** 优惠后最低实付：避免 0 元订单把支付域带进边界分支。 */
    private static final BigDecimal MIN_PAY_AMOUNT = new BigDecimal("0.01");
    private static final int MAX_TOTAL_COUNT = 100000;
    private static final int MAX_NAME_LENGTH = 32;
    private static final long DEFAULT_PAGE_SIZE = 10L;
    private static final String FALLBACK_NAME = "优惠券";

    private final CouponMapper couponMapper;
    private final UserCouponMapper userCouponMapper;

    public CouponService(CouponMapper couponMapper, UserCouponMapper userCouponMapper) {
        this.couponMapper = couponMapper;
        this.userCouponMapper = userCouponMapper;
    }

    /** 下单时算出的券与优惠，供订单落库使用。 */
    public record CouponUse(Long couponId, Long userCouponId, String couponName, BigDecimal discount) {
    }

    // ---------- 买家 ----------

    /** 领券中心：启用且处在发放期内的模板，带「是否已领」与余量。 */
    public List<Map<String, Object>> mallList(Long userId) {
        LocalDateTime now = LocalDateTime.now();
        List<Coupon> coupons = couponMapper.selectList(new LambdaQueryWrapper<Coupon>()
                .eq(Coupon::getStatus, Coupon.STATUS_ENABLED)
                .le(Coupon::getStartTime, now)
                .gt(Coupon::getEndTime, now)
                .orderByAsc(Coupon::getThresholdAmount)
                .orderByDesc(Coupon::getId));
        Set<Long> claimed = new HashSet<>();
        if (userId != null && !coupons.isEmpty()) {
            List<Long> ids = coupons.stream().map(Coupon::getId).toList();
            userCouponMapper.selectList(new LambdaQueryWrapper<UserCoupon>()
                            .eq(UserCoupon::getUserId, userId)
                            .in(UserCoupon::getCouponId, ids))
                    .forEach(uc -> claimed.add(uc.getCouponId()));
        }
        return coupons.stream().map(c -> {
            Map<String, Object> map = view(c);
            map.put("claimed", claimed.contains(c.getId()));
            map.put("remaining", Math.max(0, c.getTotalCount() - c.getIssuedCount()));
            return map;
        }).toList();
    }

    /** 领取：启用、未开始/已过期、领完、重复领取都在这里拦掉。 */
    @Transactional
    public Map<String, Object> claim(Long userId, Long couponId) {
        return issue(userId, couponId, UserCoupon.SOURCE_CLAIM, 0);
    }

    /**
     * 发券主流程（M35 抽取）：领券中心与积分兑换共用同一套校验与发券。
     *
     * <p>校验顺序固定为「模板存在 → 启用 → 未开始 → 已过期 → 已持有 → 领完」，
     * 拿到库存后插入失败一律按「已领取」翻译（唯一键兜底并发双击）。
     *
     * @param source         来源：{@link UserCoupon#SOURCE_CLAIM} / {@link UserCoupon#SOURCE_EXCHANGE}
     * @param exchangePoints 兑换消耗积分快照，领取传 0
     */
    @Transactional
    public Map<String, Object> issue(Long userId, Long couponId, int source, int exchangePoints) {
        Coupon coupon = couponMapper.selectById(couponId);
        if (coupon == null || coupon.getStatus() == null) {
            throw new BizException("优惠券不存在");
        }
        LocalDateTime now = LocalDateTime.now();
        if (coupon.getStatus() != Coupon.STATUS_ENABLED) {
            throw new BizException("优惠券已停止发放");
        }
        if (now.isBefore(coupon.getStartTime())) {
            throw new BizException("优惠券尚未开始发放");
        }
        if (!now.isBefore(coupon.getEndTime())) {
            throw new BizException("优惠券已过期");
        }
        long owned = userCouponMapper.selectCount(new LambdaQueryWrapper<UserCoupon>()
                .eq(UserCoupon::getUserId, userId)
                .eq(UserCoupon::getCouponId, couponId));
        if (owned > 0) {
            throw new BizException("该优惠券已领取");
        }
        if (couponMapper.claimStock(couponId, TenantContext.getTenantId()) == 0) {
            throw new BizException("优惠券已领完");
        }
        UserCoupon userCoupon = new UserCoupon();
        userCoupon.setCouponId(couponId);
        userCoupon.setUserId(userId);
        userCoupon.setStatus(UserCoupon.STATUS_UNUSED);
        userCoupon.setSource(source);
        userCoupon.setExchangePoints(Math.max(0, exchangePoints));
        userCoupon.setExpireAt(coupon.getEndTime());
        userCoupon.setReceivedAt(now);
        userCoupon.setTenantId(TenantContext.getTenantId());
        try {
            userCouponMapper.insert(userCoupon);
        } catch (DuplicateKeyException e) {
            throw new BizException("该优惠券已领取");
        }
        Map<String, Object> map = view(coupon);
        map.put("userCouponId", userCoupon.getId());
        map.put("expireAt", userCoupon.getExpireAt());
        return map;
    }

    /** 我的券：先懒过期，再按状态过滤。 */
    public List<Map<String, Object>> mine(Long userId, Integer status) {
        LocalDateTime now = LocalDateTime.now();
        userCouponMapper.expireUnused(userId, now);
        List<UserCoupon> list = userCouponMapper.selectList(new LambdaQueryWrapper<UserCoupon>()
                .eq(UserCoupon::getUserId, userId)
                .eq(status != null, UserCoupon::getStatus, status)
                .orderByAsc(UserCoupon::getStatus)
                .orderByAsc(UserCoupon::getExpireAt)
                .orderByDesc(UserCoupon::getId));
        Map<Long, Coupon> coupons = couponsOf(list);
        return list.stream().map(uc -> ownerView(uc, coupons.get(uc.getCouponId()))).toList();
    }

    /**
     * 结算页可用券：返回该用户所有未使用未过期的券，附 {@code usable}、{@code reason} 与算好的 {@code discount}。
     */
    public List<Map<String, Object>> usable(Long userId, BigDecimal amount) {
        return usable(userId, amount, BigDecimal.ZERO);
    }

    /** {@link #usable(Long, BigDecimal)} 的活动版：折扣额按「商品额 − 活动减免」封顶（M30）。 */
    public List<Map<String, Object>> usable(Long userId, BigDecimal amount, BigDecimal promotionAmount) {
        LocalDateTime now = LocalDateTime.now();
        userCouponMapper.expireUnused(userId, now);
        List<UserCoupon> list = userCouponMapper.selectList(new LambdaQueryWrapper<UserCoupon>()
                .eq(UserCoupon::getUserId, userId)
                .eq(UserCoupon::getStatus, UserCoupon.STATUS_UNUSED)
                .gt(UserCoupon::getExpireAt, now)
                .orderByAsc(UserCoupon::getExpireAt)
                .orderByDesc(UserCoupon::getId));
        Map<Long, Coupon> coupons = couponsOf(list);
        BigDecimal total = amount == null ? BigDecimal.ZERO : amount;
        List<Map<String, Object>> result = new java.util.ArrayList<>();
        for (UserCoupon uc : list) {
            Coupon coupon = coupons.get(uc.getCouponId());
            if (coupon == null) {
                continue;
            }
            Map<String, Object> map = ownerView(uc, coupon);
            BigDecimal threshold = thresholdOf(coupon);
            boolean usable = total.compareTo(threshold) >= 0;
            map.put("usable", usable);
            map.put("reason", usable ? "" : "订单满 ¥" + plain(threshold) + " 可用");
            map.put("discount", usable ? discountOf(coupon, total, promotionAmount) : BigDecimal.ZERO);
            result.add(map);
        }
        return result;
    }

    // ---------- 订单联动 ----------

    /** 下单前准备：校验归属/状态/有效期/门槛并算出优惠额（不锁券，锁券在订单落库后做）。 */
    public CouponUse prepare(Long userId, Long userCouponId, BigDecimal totalAmount) {
        return prepare(userId, userCouponId, totalAmount, BigDecimal.ZERO);
    }

    /** {@link #prepare(Long, Long, BigDecimal)} 的活动版：券额封顶会扣掉已命中的满减减免（M30）。 */
    public CouponUse prepare(Long userId, Long userCouponId, BigDecimal totalAmount, BigDecimal promotionAmount) {
        UserCoupon userCoupon = userCouponMapper.selectById(userCouponId);
        if (userCoupon == null || !userCoupon.getUserId().equals(userId)) {
            throw new BizException("优惠券不存在或不属于当前用户");
        }
        if (userCoupon.getStatus() != UserCoupon.STATUS_UNUSED) {
            throw new BizException("优惠券已被使用或已过期");
        }
        if (!userCoupon.getExpireAt().isAfter(LocalDateTime.now())) {
            throw new BizException("优惠券已过期");
        }
        Coupon coupon = couponMapper.selectById(userCoupon.getCouponId());
        if (coupon == null) {
            throw new BizException("优惠券不存在");
        }
        BigDecimal discount = discountOf(coupon, totalAmount, promotionAmount);
        return new CouponUse(coupon.getId(), userCoupon.getId(), coupon.getName(), discount);
    }

    /** 下单锁券：未使用 → 已使用并绑定订单，失败整单回滚。 */
    public void lockToOrder(Long userId, Long userCouponId, Long orderId) {
        if (userCouponMapper.lockForOrder(userCouponId, userId, orderId, LocalDateTime.now()) == 0) {
            throw new BizException("优惠券已被使用或已过期");
        }
    }

    /** 取消/超时/整单退款退券：已使用 → 未使用（已过期置过期）。 */
    public void releaseByOrder(Long orderId) {
        if (orderId == null) {
            return;
        }
        List<UserCoupon> used = userCouponMapper.selectList(new LambdaQueryWrapper<UserCoupon>()
                .eq(UserCoupon::getOrderId, orderId)
                .eq(UserCoupon::getStatus, UserCoupon.STATUS_USED));
        LocalDateTime now = LocalDateTime.now();
        for (UserCoupon uc : used) {
            userCouponMapper.release(uc.getId(), now);
        }
    }

    /**
     * 按券面规则计算减免额：满减取固定额；折扣按商品总额打折（可封顶）；
     * 最后统一收敛到「实付不少于 0.01 元」。
     *
     * <p>门槛只看原始商品额（活动减免不抬高门槛）；封顶要扣掉活动减免（M30），
     * 否则「满 200 减 30 + 7 折券」会把商品额减成负数。
     */
    public BigDecimal discountOf(Coupon coupon, BigDecimal totalAmount) {
        return discountOf(coupon, totalAmount, BigDecimal.ZERO);
    }

    /** {@link #discountOf(Coupon, BigDecimal)} 的活动版：{@code promotionAmount} 为已命中的满减减免额。 */
    public BigDecimal discountOf(Coupon coupon, BigDecimal totalAmount, BigDecimal promotionAmount) {
        BigDecimal total = totalAmount == null ? BigDecimal.ZERO : totalAmount;
        BigDecimal threshold = thresholdOf(coupon);
        if (total.compareTo(threshold) < 0) {
            throw new BizException("订单满 ¥" + plain(threshold) + " 才可使用该优惠券");
        }
        BigDecimal discount;
        if (coupon.getType() == Coupon.TYPE_RATE) {
            BigDecimal rate = coupon.getDiscountRate();
            BigDecimal payable = total.multiply(rate).setScale(2, RoundingMode.HALF_UP);
            discount = total.subtract(payable);
            if (coupon.getDiscountCap() != null) {
                discount = discount.min(coupon.getDiscountCap());
            }
        } else {
            discount = coupon.getDiscountAmount();
        }
        BigDecimal promotion = promotionAmount == null ? BigDecimal.ZERO : promotionAmount;
        BigDecimal maxDiscount = total.subtract(promotion).subtract(MIN_PAY_AMOUNT);
        if (maxDiscount.signum() < 0) {
            maxDiscount = BigDecimal.ZERO;
        }
        if (discount.compareTo(maxDiscount) > 0) {
            discount = maxDiscount;
        }
        return discount.max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    // ---------- 管理端 ----------

    public PageResult<Map<String, Object>> adminPage(long pageNo, long pageSize, Integer status, String keyword) {
        LambdaQueryWrapper<Coupon> wrapper = new LambdaQueryWrapper<Coupon>()
                .eq(status != null, Coupon::getStatus, status)
                .like(keyword != null && !keyword.isBlank(), Coupon::getName, keyword == null ? null : keyword.trim())
                .orderByDesc(Coupon::getId);
        Page<Coupon> page = couponMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)), wrapper);
        List<Map<String, Object>> records = page.getRecords().stream().map(c -> {
            Map<String, Object> map = view(c);
            map.put("remaining", Math.max(0, c.getTotalCount() - c.getIssuedCount()));
            return map;
        }).toList();
        return PageResult.of(page.getTotal(), records);
    }

    @Transactional
    public Long create(CouponCreateRequest request) {
        validate(request.getName(), request.getType(), request.getThresholdAmount(),
                request.getDiscountAmount(), request.getDiscountRate(), request.getDiscountCap(),
                request.getTotalCount(), request.getStartTime(), request.getEndTime());
        Coupon coupon = new Coupon();
        coupon.setName(request.getName().trim());
        coupon.setType(request.getType());
        coupon.setThresholdAmount(zeroIfNull(request.getThresholdAmount()));
        coupon.setDiscountAmount(request.getDiscountAmount());
        coupon.setDiscountRate(request.getDiscountRate());
        coupon.setDiscountCap(request.getDiscountCap());
        coupon.setTotalCount(request.getTotalCount());
        coupon.setIssuedCount(0);
        coupon.setPerUserLimit(1);
        coupon.setStartTime(request.getStartTime());
        coupon.setEndTime(request.getEndTime());
        coupon.setStatus(Coupon.STATUS_ENABLED);
        coupon.setTenantId(TenantContext.getTenantId());
        couponMapper.insert(coupon);
        return coupon.getId();
    }

    @Transactional
    public void update(Long id, CouponUpdateRequest request) {
        Coupon coupon = couponMapper.selectById(id);
        if (coupon == null) {
            throw new BizException("优惠券不存在");
        }
        if (request.getTotalCount() != null && request.getTotalCount() < coupon.getIssuedCount()) {
            throw new BizException("发放总量不能小于已领取数 " + coupon.getIssuedCount());
        }
        validate(request.getName(), coupon.getType(), request.getThresholdAmount(),
                request.getDiscountAmount(), request.getDiscountRate(), request.getDiscountCap(),
                request.getTotalCount(), request.getStartTime(), request.getEndTime());
        coupon.setName(request.getName().trim());
        coupon.setThresholdAmount(zeroIfNull(request.getThresholdAmount()));
        coupon.setDiscountAmount(request.getDiscountAmount());
        coupon.setDiscountRate(request.getDiscountRate());
        coupon.setDiscountCap(request.getDiscountCap());
        coupon.setTotalCount(request.getTotalCount());
        coupon.setStartTime(request.getStartTime());
        coupon.setEndTime(request.getEndTime());
        couponMapper.updateById(coupon);
    }

    @Transactional
    @AuditAction(module = OperModules.MARKETING, action = "coupon.status", name = "优惠券启停",
            targetType = "coupon")
    public void updateStatus(Long id, Integer status) {
        if (status == null || (status != Coupon.STATUS_ENABLED && status != Coupon.STATUS_DISABLED)) {
            throw new BizException("状态不合法");
        }
        Coupon coupon = couponMapper.selectById(id);
        if (coupon == null) {
            throw new BizException("优惠券不存在");
        }
        coupon.setStatus(status);
        couponMapper.updateById(coupon);
        AuditContext.summary("把优惠券「" + coupon.getName() + "」"
                + (status == Coupon.STATUS_ENABLED ? "启用" : "停用"));
        AuditContext.target(id, coupon.getName());
        AuditContext.detail("couponId", id);
        AuditContext.detail("statusAfter", status == Coupon.STATUS_ENABLED ? "启用" : "停用");
    }

    // ---------- 内部 ----------

    /** 批量取券名称：订单列表/详情展示「优惠券 -¥50（双十二满减券）」用，避免逐单查询。 */
    public Map<Long, String> namesOf(java.util.Collection<Long> couponIds) {
        if (couponIds == null || couponIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> names = new HashMap<>();
        couponMapper.selectBatchIds(couponIds).forEach(c -> names.put(c.getId(), c.getName()));
        return names;
    }

    private Map<Long, Coupon> couponsOf(List<UserCoupon> list) {
        if (list.isEmpty()) {
            return Map.of();
        }
        Set<Long> ids = new HashSet<>();
        list.forEach(uc -> ids.add(uc.getCouponId()));
        Map<Long, Coupon> map = new LinkedHashMap<>();
        couponMapper.selectBatchIds(ids).forEach(c -> map.put(c.getId(), c));
        return map;
    }

    /** 券模板视图（M35 供积分兑换复用，口径与领券中心一致：面额/门槛文案同一实现）。 */
    public Map<String, Object> viewOf(Coupon coupon) {
        return view(coupon);
    }

    private Map<String, Object> view(Coupon coupon) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", coupon.getId());
        map.put("name", coupon.getName());
        map.put("type", coupon.getType());
        map.put("thresholdAmount", coupon.getThresholdAmount());
        map.put("discountAmount", coupon.getDiscountAmount());
        map.put("discountRate", coupon.getDiscountRate());
        map.put("discountCap", coupon.getDiscountCap());
        map.put("totalCount", coupon.getTotalCount());
        map.put("issuedCount", coupon.getIssuedCount());
        map.put("startTime", coupon.getStartTime());
        map.put("endTime", coupon.getEndTime());
        map.put("status", coupon.getStatus());
        map.put("faceText", faceText(coupon));
        map.put("ruleText", ruleText(coupon));
        return map;
    }

    private Map<String, Object> ownerView(UserCoupon userCoupon, Coupon coupon) {
        Map<String, Object> map = coupon == null ? new HashMap<>() : view(coupon);
        map.put("userCouponId", userCoupon.getId());
        map.put("couponId", userCoupon.getCouponId());
        map.put("userStatus", userCoupon.getStatus());
        map.put("source", userCoupon.getSource() == null ? UserCoupon.SOURCE_CLAIM : userCoupon.getSource());
        map.put("exchangePoints", userCoupon.getExchangePoints() == null ? 0 : userCoupon.getExchangePoints());
        map.put("expireAt", userCoupon.getExpireAt());
        map.put("orderId", userCoupon.getOrderId());
        map.put("usedAt", userCoupon.getUsedAt());
        map.putIfAbsent("name", FALLBACK_NAME);
        return map;
    }

    private String faceText(Coupon coupon) {
        if (coupon.getType() == Coupon.TYPE_RATE) {
            BigDecimal rate = coupon.getDiscountRate() == null ? BigDecimal.ONE : coupon.getDiscountRate();
            return plain(rate.multiply(BigDecimal.TEN)) + "折";
        }
        return "¥" + plain(coupon.getDiscountAmount());
    }

    private String ruleText(Coupon coupon) {
        BigDecimal threshold = thresholdOf(coupon);
        if (threshold.signum() <= 0) {
            return "无门槛";
        }
        return "满 ¥" + plain(threshold) + " 可用";
    }

    private BigDecimal thresholdOf(Coupon coupon) {
        return coupon.getThresholdAmount() == null ? BigDecimal.ZERO : coupon.getThresholdAmount();
    }

    private BigDecimal zeroIfNull(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private String plain(BigDecimal value) {
        if (value == null) {
            return "0";
        }
        return value.stripTrailingZeros().toPlainString();
    }

    private void validate(String name, Integer type, BigDecimal thresholdAmount, BigDecimal discountAmount,
                          BigDecimal discountRate, BigDecimal discountCap, Integer totalCount,
                          LocalDateTime startTime, LocalDateTime endTime) {
        if (name == null || name.trim().isEmpty() || name.trim().length() > MAX_NAME_LENGTH) {
            throw new BizException("券名称需为 1–" + MAX_NAME_LENGTH + " 个字");
        }
        if (type == null || (type != Coupon.TYPE_AMOUNT && type != Coupon.TYPE_RATE)) {
            throw new BizException("券类型不合法");
        }
        BigDecimal threshold = zeroIfNull(thresholdAmount);
        if (threshold.signum() < 0) {
            throw new BizException("使用门槛不能为负数");
        }
        if (type == Coupon.TYPE_AMOUNT) {
            if (discountAmount == null || discountAmount.signum() <= 0) {
                throw new BizException("满减金额必须大于 0");
            }
            if (threshold.signum() > 0 && discountAmount.compareTo(threshold) > 0) {
                throw new BizException("满减金额不能高于使用门槛");
            }
        } else {
            if (discountRate == null || discountRate.signum() <= 0 || discountRate.compareTo(BigDecimal.ONE) >= 0) {
                throw new BizException("折扣率需在 0 到 1 之间（如 0.85 表示 85 折）");
            }
            if (discountCap != null && discountCap.signum() <= 0) {
                throw new BizException("最高减免必须大于 0");
            }
        }
        if (totalCount == null || totalCount <= 0 || totalCount > MAX_TOTAL_COUNT) {
            throw new BizException("发放总量需在 1–" + MAX_TOTAL_COUNT + " 之间");
        }
        if (startTime == null || endTime == null || !endTime.isAfter(startTime)) {
            throw new BizException("有效期结束时间必须晚于开始时间");
        }
    }
}
