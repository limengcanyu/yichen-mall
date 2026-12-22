package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.PointExchangeRequest;
import com.yichen.mall.trade.entity.Coupon;
import com.yichen.mall.trade.entity.PointExchange;
import com.yichen.mall.trade.entity.UserCoupon;
import com.yichen.mall.trade.mapper.CouponMapper;
import com.yichen.mall.trade.mapper.PointExchangeMapper;
import com.yichen.mall.trade.mapper.UserCouponMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 积分兑换优惠券（M35）：把「攒下的积分」换成店铺券，给积分第二个出口。
 *
 * <p>三条硬口径：
 * <ul>
 *   <li>配置与券分离：本服务只决定「多少分换这张券」，面额/门槛/有效期/发放量全由 {@code mkt_coupon} 决定；</li>
 *   <li>每人每券 1 张：由 {@code uk_user_coupon(user_id, coupon_id)} 兜底，与领券中心共享额度；</li>
 *   <li>先发券后扣分，同一事务：券侧冲突（已持有 / 已领完）在动积分前暴露，扣分失败整单回滚（含库存自增）。</li>
 * </ul>
 */
@Service
public class PointExchangeService {

    private static final int MAX_POINTS = 100000;
    private static final int MAX_SORT_NO = 9999;
    private static final int DEFAULT_SORT_NO = 10;
    private static final String FALLBACK_NAME = "优惠券";

    private final PointExchangeMapper exchangeMapper;
    private final CouponMapper couponMapper;
    private final UserCouponMapper userCouponMapper;
    private final CouponService couponService;
    private final PointService pointService;

    public PointExchangeService(PointExchangeMapper exchangeMapper, CouponMapper couponMapper,
                                UserCouponMapper userCouponMapper, CouponService couponService,
                                PointService pointService) {
        this.exchangeMapper = exchangeMapper;
        this.couponMapper = couponMapper;
        this.userCouponMapper = userCouponMapper;
        this.couponService = couponService;
        this.pointService = pointService;
    }

    // ---------- 买家 ----------

    /**
     * 兑换列表（公开）：只出启用配置 + 在发放期内的启用券；登录后附带 {@code owned}（是否已持有该券）。
     *
     * <p>已领完的券仍然返回，用 {@code soldOut=true} 让前端置灰——比直接消失更好解释。
     */
    public List<Map<String, Object>> mallList(Long userId) {
        LocalDateTime now = LocalDateTime.now();
        List<PointExchange> configs = exchangeMapper.selectList(new LambdaQueryWrapper<PointExchange>()
                .eq(PointExchange::getEnabled, PointExchange.STATUS_ENABLED)
                .orderByAsc(PointExchange::getSortNo)
                .orderByAsc(PointExchange::getId));
        if (configs.isEmpty()) {
            return List.of();
        }
        Map<Long, Coupon> coupons = couponsOf(configs);
        Set<Long> owned = ownedCouponIds(userId, coupons.keySet());
        List<Map<String, Object>> list = new ArrayList<>();
        for (PointExchange config : configs) {
            Coupon coupon = coupons.get(config.getCouponId());
            if (!issuing(coupon, now)) {
                continue;
            }
            Map<String, Object> map = row(config, coupon);
            map.put("owned", owned.contains(coupon.getId()));
            map.put("soldOut", remaining(coupon) <= 0);
            list.add(map);
        }
        return list;
    }

    /**
     * 兑换：校验配置与券 → 发券（唯一键/库存兜底）→ 扣可用积分（条件 UPDATE）。
     *
     * <p>任何一步失败整单回滚，券记录、库存自增与积分余额回到兑换前。
     */
    @Transactional
    public Map<String, Object> exchange(Long userId, Long id) {
        PointExchange config = id == null ? null : exchangeMapper.selectById(id);
        if (config == null) {
            throw new BizException("兑换活动不存在");
        }
        if (config.getEnabled() == null || config.getEnabled() != PointExchange.STATUS_ENABLED) {
            throw new BizException("兑换活动已关闭");
        }
        Coupon coupon = couponMapper.selectById(config.getCouponId());
        if (coupon == null) {
            throw new BizException("优惠券不存在");
        }
        Map<String, Object> issued = couponService.issue(
                userId, config.getCouponId(), UserCoupon.SOURCE_EXCHANGE, config.getPoints());
        long balance = pointService.consume(
                userId, config.getPoints(), "兑换「" + (coupon.getName() == null ? FALLBACK_NAME : coupon.getName()) + "」");
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("points", config.getPoints());
        map.put("balance", balance);
        map.put("couponId", coupon.getId());
        map.put("couponName", coupon.getName());
        map.put("faceText", issued.get("faceText"));
        map.put("ruleText", issued.get("ruleText"));
        map.put("userCouponId", issued.get("userCouponId"));
        map.put("expireAt", issued.get("expireAt"));
        return map;
    }

    // ---------- 管理端 ----------

    /** 管理端列表：含停用配置；券被删或停用时标记 {@code couponInvalid}，运营据此下架。 */
    public List<Map<String, Object>> adminList() {
        List<PointExchange> configs = exchangeMapper.selectList(new LambdaQueryWrapper<PointExchange>()
                .orderByAsc(PointExchange::getSortNo)
                .orderByAsc(PointExchange::getId));
        if (configs.isEmpty()) {
            return List.of();
        }
        Map<Long, Coupon> coupons = couponsOf(configs);
        LocalDateTime now = LocalDateTime.now();
        List<Map<String, Object>> list = new ArrayList<>();
        for (PointExchange config : configs) {
            Coupon coupon = coupons.get(config.getCouponId());
            Map<String, Object> map = row(config, coupon);
            map.put("couponInvalid", !issuing(coupon, now));
            map.put("id", config.getId());
            list.add(map);
        }
        return list;
    }

    /** 新建：同一张券只允许一条有效配置（逻辑删掉的不算）。 */
    @Transactional
    public Map<String, Object> adminCreate(PointExchangeRequest request) {
        if (request == null || request.getCouponId() == null) {
            throw new BizException("请选择要兑换的优惠券");
        }
        Coupon coupon = couponMapper.selectById(request.getCouponId());
        if (coupon == null) {
            throw new BizException("优惠券不存在");
        }
        int points = requirePoints(request.getPoints());
        long exists = exchangeMapper.selectCount(new LambdaQueryWrapper<PointExchange>()
                .eq(PointExchange::getCouponId, request.getCouponId()));
        if (exists > 0) {
            throw new BizException("该券已配置兑换");
        }
        PointExchange config = new PointExchange();
        config.setCouponId(request.getCouponId());
        config.setPoints(points);
        config.setSortNo(requireSortNo(request.getSortNo()));
        config.setEnabled(request.getEnabled() == null ? PointExchange.STATUS_ENABLED : request.getEnabled());
        config.setTenantId(TenantContext.getTenantId());
        exchangeMapper.insert(config);
        Map<String, Object> map = row(config, coupon);
        map.put("couponInvalid", false);
        return map;
    }

    /** 编辑：只改积分 / 排序 / 启停，不允许换券（换券请删了重建，避免已兑换记录口径漂移）。 */
    @Transactional
    public Map<String, Object> adminUpdate(Long id, PointExchangeRequest request) {
        PointExchange config = requireConfig(id);
        if (request == null) {
            throw new BizException("请填写兑换配置");
        }
        if (request.getCouponId() != null && !request.getCouponId().equals(config.getCouponId())) {
            throw new BizException("不支持更换优惠券，请删除后重新创建");
        }
        if (request.getPoints() != null) {
            config.setPoints(requirePoints(request.getPoints()));
        }
        if (request.getSortNo() != null) {
            config.setSortNo(requireSortNo(request.getSortNo()));
        }
        if (request.getEnabled() != null) {
            config.setEnabled(requireEnabled(request.getEnabled()));
        }
        exchangeMapper.updateById(config);
        return row(config, couponMapper.selectById(config.getCouponId()));
    }

    /** 启停：0/1。 */
    @Transactional
    public Map<String, Object> adminStatus(Long id, Integer enabled) {
        PointExchange config = requireConfig(id);
        config.setEnabled(requireEnabled(enabled));
        exchangeMapper.updateById(config);
        return row(config, couponMapper.selectById(config.getCouponId()));
    }

    // ---------- 内部 ----------

    private PointExchange requireConfig(Long id) {
        PointExchange config = id == null ? null : exchangeMapper.selectById(id);
        if (config == null) {
            throw new BizException("兑换活动不存在");
        }
        return config;
    }

    private int requirePoints(Integer points) {
        if (points == null || points <= 0 || points > MAX_POINTS) {
            throw new BizException("所需积分需在 1–" + MAX_POINTS + " 之间");
        }
        return points;
    }

    private int requireSortNo(Integer sortNo) {
        if (sortNo == null) {
            return DEFAULT_SORT_NO;
        }
        if (sortNo < 0 || sortNo > MAX_SORT_NO) {
            throw new BizException("排序需在 0–" + MAX_SORT_NO + " 之间");
        }
        return sortNo;
    }

    private int requireEnabled(Integer enabled) {
        if (enabled == null || (enabled != PointExchange.STATUS_ENABLED && enabled != PointExchange.STATUS_DISABLED)) {
            throw new BizException("启用状态只能是 0 或 1");
        }
        return enabled;
    }

    /** 券是否可兑换：存在、启用、处在发放期内。 */
    private boolean issuing(Coupon coupon, LocalDateTime now) {
        return coupon != null
                && coupon.getStatus() != null
                && coupon.getStatus() == Coupon.STATUS_ENABLED
                && coupon.getStartTime() != null
                && coupon.getEndTime() != null
                && !now.isBefore(coupon.getStartTime())
                && now.isBefore(coupon.getEndTime());
    }

    private int remaining(Coupon coupon) {
        if (coupon == null || coupon.getTotalCount() == null) {
            return 0;
        }
        int issued = coupon.getIssuedCount() == null ? 0 : coupon.getIssuedCount();
        return Math.max(0, coupon.getTotalCount() - issued);
    }

    private Map<Long, Coupon> couponsOf(List<PointExchange> configs) {
        List<Long> ids = configs.stream().map(PointExchange::getCouponId).distinct().toList();
        Map<Long, Coupon> map = new LinkedHashMap<>();
        if (ids.isEmpty()) {
            return map;
        }
        couponMapper.selectBatchIds(ids).forEach(coupon -> map.put(coupon.getId(), coupon));
        return map;
    }

    private Set<Long> ownedCouponIds(Long userId, Set<Long> couponIds) {
        Set<Long> owned = new HashSet<>();
        if (userId == null || userId <= 0 || couponIds.isEmpty()) {
            return owned;
        }
        userCouponMapper.selectList(new LambdaQueryWrapper<UserCoupon>()
                        .eq(UserCoupon::getUserId, userId)
                        .in(UserCoupon::getCouponId, couponIds))
                .forEach(uc -> owned.add(uc.getCouponId()));
        return owned;
    }

    /** 列表行：券面口径全部复用 {@link CouponService#viewOf}，前端只需 faceText / ruleText 两个文案。 */
    private Map<String, Object> row(PointExchange config, Coupon coupon) {
        Map<String, Object> map = coupon == null ? new LinkedHashMap<>() : couponService.viewOf(coupon);
        map.put("id", config.getId());
        map.put("couponId", config.getCouponId());
        map.put("couponName", coupon == null ? FALLBACK_NAME : coupon.getName());
        map.putIfAbsent("name", FALLBACK_NAME);
        map.put("points", config.getPoints());
        map.put("sortNo", config.getSortNo());
        map.put("enabled", config.getEnabled());
        map.put("remaining", remaining(coupon));
        map.put("expireAt", coupon == null ? null : coupon.getEndTime());
        map.put("updatedAt", config.getUpdatedAt());
        return map;
    }
}
