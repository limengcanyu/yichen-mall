package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.notice.NoticeTemplates;
import com.yichen.mall.framework.notice.service.NoticeService;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.enums.StockLogType;
import com.yichen.mall.product.mapper.SpuMapper;
import com.yichen.mall.product.service.FlashSaleService;
import com.yichen.mall.product.service.StockLogService;
import com.yichen.mall.trade.dto.CartItemRequest;
import com.yichen.mall.trade.dto.OrderCreateRequest;
import com.yichen.mall.trade.dto.OrderEstimateRequest;
import com.yichen.mall.trade.dto.ShipContext;
import com.yichen.mall.trade.dto.ShipItemRequest;
import com.yichen.mall.trade.dto.ShipRequest;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.OrderItem;
import com.yichen.mall.trade.entity.OrderPackage;
import com.yichen.mall.trade.entity.OrderPackageItem;
import com.yichen.mall.trade.entity.Refund;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.enums.RefundStatus;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.OrderPackageItemMapper;
import com.yichen.mall.trade.mapper.OrderPackageMapper;
import com.yichen.mall.trade.mapper.RefundMapper;
import com.yichen.mall.trade.support.AfterSaleWindow;
import com.yichen.mall.trade.support.OrderNoGenerator;
import com.yichen.mall.trade.support.ShipRules;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 订单服务：下单（锁定库存）、支付、取消、发货、确认收货、超时关闭。
 */
@Service
public class OrderService {

    /** 订单号并发碰撞时的最大重试次数（跨实例同毫秒生成的兜底）。 */
    private static final int ORDER_NO_MAX_RETRY = 3;
    /** 单次结算的商品种类上限，防止超长事务与大批量行锁。 */
    private static final int MAX_SETTLE_SKUS = 100;
    private static final long DEFAULT_PAGE_SIZE = 10L;
    /** 超时关单每轮最多处理条数，避免积压时一个长事务锁太多行 */
    private static final int TIMEOUT_BATCH_SIZE = 200;
    /** 自动确认每轮最多处理条数，与超时关单同策略 */
    private static final int AUTO_CONFIRM_BATCH_SIZE = 200;
    /** 单订单包裹数上限，防止刷单式拆分 */
    private static final int MAX_PACKAGES = 20;
    /** 订单搜索关键词长度上限，与商品搜索口径一致 */
    private static final int MAX_KEYWORD_LENGTH = 32;
    /** 金额小数位：落库与返回统一 2 位 */
    private static final int AMOUNT_SCALE = 2;
    /** 订单列表下发的商品行上限（M47-0）：列表是浏览态，超过 3 行会挤掉操作按钮 */
    private static final int LIST_ITEM_PREVIEW = 3;

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final OrderPackageMapper orderPackageMapper;
    private final OrderPackageItemMapper orderPackageItemMapper;
    private final SkuMapper skuMapper;
    private final SpuMapper spuMapper;
    private final CartService cartService;
    private final StockLogService stockLogService;
    private final RefundMapper refundMapper;
    private final AfterSaleWindow afterSaleWindow;
    private final CouponService couponService;
    private final FreightRuleService freightRuleService;
    private final PromotionService promotionService;
    private final FlashSaleService flashSaleService;
    private final PointService pointService;
    /** 发货后自动确认收货天数：<=0 关闭自动确认 */
    private final int autoConfirmDays;
    /** 待支付订单超时分钟数：与 OrderTimeoutTask 同一个配置项，读接口据此算倒计时 */
    private final int timeoutMinutes;

    private final NoticeService noticeService;

    public OrderService(OrderMapper orderMapper, OrderItemMapper orderItemMapper,
                        OrderPackageMapper orderPackageMapper,
                        OrderPackageItemMapper orderPackageItemMapper,
                        SkuMapper skuMapper, SpuMapper spuMapper, CartService cartService,
                        StockLogService stockLogService, RefundMapper refundMapper,
                        AfterSaleWindow afterSaleWindow, CouponService couponService,
                        FreightRuleService freightRuleService, PromotionService promotionService,
                        FlashSaleService flashSaleService, PointService pointService,
                        @Value("${yichen.mall.order.auto-confirm-days:10}") int autoConfirmDays,
                        @Value("${yichen.mall.order.timeout-minutes:30}") int timeoutMinutes,
                        NoticeService noticeService) {
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.orderPackageMapper = orderPackageMapper;
        this.orderPackageItemMapper = orderPackageItemMapper;
        this.skuMapper = skuMapper;
        this.spuMapper = spuMapper;
        this.cartService = cartService;
        this.stockLogService = stockLogService;
        this.refundMapper = refundMapper;
        this.afterSaleWindow = afterSaleWindow;
        this.couponService = couponService;
        this.freightRuleService = freightRuleService;
        this.promotionService = promotionService;
        this.flashSaleService = flashSaleService;
        this.pointService = pointService;
        this.autoConfirmDays = autoConfirmDays;
        this.timeoutMinutes = timeoutMinutes;
        this.noticeService = noticeService;
    }

    /**
     * 购物车结算下单：校验并锁定库存 → 生成待支付订单 → 移除已购购物项。
     */
    @Transactional
    public Map<String, Object> create(Long userId, OrderCreateRequest request) {
        List<Long> skuIds = checkedSkuIds(request.getSkuIds());
        List<OrderItem> items = new ArrayList<>();
        BigDecimal totalAmount = BigDecimal.ZERO;
        // 按 skuId 升序加锁：两个请求买同一批 SKU 时加锁顺序一致，不会互相等待成环
        List<Long> lockOrder = new ArrayList<>(skuIds);
        lockOrder.sort(Long::compareTo);
        // 限时折扣（M31）：先一次性取全部 SKU 的成交价，循环里只查库存锁，不再逐个补价
        Map<Long, FlashSaleService.FlashPrice> flashPrices = flashPricesOf(skuIds);
        for (Long skuId : lockOrder) {
            int quantity = cartService.getQuantity(userId, skuId);
            Sku sku = skuMapper.selectById(skuId);
            if (sku == null || sku.getStatus() == null || sku.getStatus() != 1) {
                throw new BizException("商品不存在或已下架：" + skuId);
            }
            if (skuMapper.lockStock(skuId, quantity) == 0) {
                // 余量取自上面的 SKU 快照，仅作提示；真实判定由条件 UPDATE 决定（并发下可能偏大）
                throw new BizException("库存不足：「" + sku.getName() + "」仅剩 " + sku.getStock() + " 件");
            }
            FlashSaleService.FlashPrice flash = flashPrices.get(skuId);
            BigDecimal price = flash == null ? sku.getPrice() : flash.price();
            OrderItem item = new OrderItem();
            item.setSkuId(skuId);
            item.setSpuId(sku.getSpuId());
            item.setSkuName(sku.getName());
            item.setSkuPrice(price);
            item.setOriginPrice(sku.getPrice());
            if (flash != null && flash.active()) {
                item.setFlashSaleId(flash.saleId());
                item.setFlashSaleName(flash.saleName());
            }
            item.setQuantity(quantity);
            item.setTotalAmount(price.multiply(BigDecimal.valueOf(quantity)));
            items.add(item);
            totalAmount = totalAmount.add(item.getTotalAmount());
        }

        Order order = new Order();
        order.setUserId(userId);
        order.setTotalAmount(totalAmount);
        // 满减活动（M30）：按原始商品额命中一条活动的一档，命中结果落快照
        PromotionService.PromotionHit hit = promotionService.hit(totalAmount);
        order.setPromotionId(hit == null ? null : hit.promotionId());
        order.setPromotionName(hit == null ? null : hit.name());
        // 用券：先按购物车总额校验门槛并算优惠（券未锁，属于前置校验），落库后立刻锁券
        CouponService.CouponUse couponUse = request.getUserCouponId() == null ? null
                : couponService.prepare(userId, request.getUserCouponId(), totalAmount,
                        hit == null ? BigDecimal.ZERO : hit.discount());
        order.setCouponId(couponUse == null ? null : couponUse.couponId());
        order.setUserCouponId(couponUse == null ? null : couponUse.userCouponId());
        // 积分抵扣（M32）：插在券之后、运费之前，上限 = 商品额 − 活动 − 券 − 0.01，且必须是 rate 的整数倍
        BigDecimal pointBase = totalAmount
                .subtract(hit == null ? BigDecimal.ZERO : hit.discount())
                .subtract(couponUse == null ? BigDecimal.ZERO : couponUse.discount());
        long pointsUsed = pointService.normalizeUsed(userId, pointBase, request.getPointsUsed());
        BigDecimal pointsAmount = pointsUsed > 0 ? pointService.amountOf(pointsUsed) : BigDecimal.ZERO;
        // 金额口径（M29/M30/M32）：活动、券、积分都只打商品额，运费按商品额判定包邮后另加
        Amounts amounts = amounts(totalAmount, hit, couponUse, pointsAmount);
        order.setPromotionAmount(amounts.promotion());
        order.setCouponAmount(amounts.coupon());
        order.setPointsUsed((int) pointsUsed);
        order.setPointsAmount(amounts.points());
        order.setEarnedPoints(0);
        order.setFreightAmount(amounts.freight());
        order.setPayAmount(amounts.pay());
        order.setStatus(OrderStatus.UNPAID.getCode());
        order.setRemark(request.getRemark());
        order.setReceiverName(trimToNull(request.getReceiverName()));
        order.setReceiverPhone(trimToNull(request.getReceiverPhone()));
        order.setReceiverAddress(trimToNull(request.getReceiverAddress()));
        order.setTenantId(TenantContext.getTenantId());
        insertOrder(order);
        if (couponUse != null) {
            // 0→1 条件更新：并发下同一张券只会绑上一个订单，失败抛错让整单回滚（库存/订单/明细一起撤）
            couponService.lockToOrder(userId, couponUse.userCouponId(), order.getId());
        }
        if (pointsUsed > 0) {
            // 条件更新冻结：可用不足直接抛错，整单（库存/订单/明细/券）一起回滚
            pointService.freeze(userId, pointsUsed);
        }

        for (OrderItem item : items) {
            item.setOrderId(order.getId());
            item.setTenantId(TenantContext.getTenantId());
            orderItemMapper.insert(item);
            stockLogService.record(item.getSkuId(), StockLogType.LOCK, -item.getQuantity(),
                    item.getQuantity(), order.getOrderNo(), "user:" + userId, "下单锁定库存");
        }
        cartService.removeItems(userId, skuIds);

        Map<String, Object> result = new HashMap<>();
        result.put("orderId", order.getId());
        result.put("orderNo", order.getOrderNo());
        result.put("payAmount", order.getPayAmount());
        result.put("promotionAmount", order.getPromotionAmount() == null
                ? BigDecimal.ZERO : order.getPromotionAmount());
        result.put("couponAmount", order.getCouponAmount() == null ? BigDecimal.ZERO : order.getCouponAmount());
        result.put("pointsUsed", order.getPointsUsed() == null ? 0 : order.getPointsUsed());
        result.put("pointsAmount", order.getPointsAmount() == null
                ? BigDecimal.ZERO : order.getPointsAmount());
        result.put("freightAmount", order.getFreightAmount() == null ? BigDecimal.ZERO : order.getFreightAmount());
        result.put("discountAmount", discountOf(items));
        result.put("status", OrderStatus.UNPAID.getCode());
        return result;
    }

    /**
     * 结算试算（M29）：与下单同一套 SKU 校验与算价，只读——不锁库存、不落库、不锁券。
     *
     * <p>H5 结算页的商品额 / 优惠 / 运费 / 实付四行全部来自这里，前端不再有本地金额公式，
     * 避免「页面显示 8 元、后端算出 0 元」的错位。
     */
    public Map<String, Object> estimate(Long userId, OrderEstimateRequest request) {
        List<Long> skuIds = checkedSkuIds(request.getSkuIds());
        List<Long> sorted = new ArrayList<>(skuIds);
        sorted.sort(Long::compareTo);
        Map<Long, FlashSaleService.FlashPrice> flashPrices = flashPricesOf(skuIds);
        BigDecimal totalAmount = BigDecimal.ZERO;
        BigDecimal discountAmount = BigDecimal.ZERO;
        for (Long skuId : sorted) {
            int quantity = cartService.getQuantity(userId, skuId);
            Sku sku = skuMapper.selectById(skuId);
            if (sku == null || sku.getStatus() == null || sku.getStatus() != 1) {
                throw new BizException("商品不存在或已下架：" + skuId);
            }
            int stock = sku.getStock() == null ? 0 : sku.getStock();
            int locked = sku.getLockedStock() == null ? 0 : sku.getLockedStock();
            int available = Math.max(0, stock - locked);
            if (quantity > available) {
                throw new BizException("库存不足：「" + sku.getName() + "」仅剩 " + available + " 件");
            }
            FlashSaleService.FlashPrice flash = flashPrices.get(skuId);
            BigDecimal price = flash == null ? sku.getPrice() : flash.price();
            BigDecimal line = price.multiply(BigDecimal.valueOf(quantity));
            totalAmount = totalAmount.add(line);
            if (flash != null && flash.active()) {
                discountAmount = discountAmount.add(
                        sku.getPrice().subtract(price).multiply(BigDecimal.valueOf(quantity)));
            }
        }
        PromotionService.PromotionHit hit = promotionService.hit(totalAmount);
        CouponService.CouponUse couponUse = request.getUserCouponId() == null ? null
                : couponService.prepare(userId, request.getUserCouponId(), totalAmount,
                        hit == null ? BigDecimal.ZERO : hit.discount());
        BigDecimal pointBase = totalAmount
                .subtract(hit == null ? BigDecimal.ZERO : hit.discount())
                .subtract(couponUse == null ? BigDecimal.ZERO : couponUse.discount());
        long pointsUsed = pointService.normalizeUsed(userId, pointBase, request.getPointsUsed());
        BigDecimal pointsAmount = pointsUsed > 0 ? pointService.amountOf(pointsUsed) : BigDecimal.ZERO;
        Amounts amounts = amounts(totalAmount, hit, couponUse, pointsAmount);
        Map<String, Object> rule = freightRuleService.described(totalAmount);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("totalAmount", totalAmount.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP));
        result.put("discountAmount", discountAmount.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP));
        result.put("promotionId", hit == null ? null : hit.promotionId());
        result.put("promotionName", hit == null ? null : hit.name());
        result.put("promotionAmount", amounts.promotion());
        result.put("promotionRule", hit == null ? null : Map.of(
                "promotionId", hit.promotionId(),
                "name", hit.name(),
                "tierThreshold", hit.tierThreshold(),
                "discount", hit.discount(),
                "text", hit.text()));
        result.put("couponId", couponUse == null ? null : couponUse.couponId());
        result.put("userCouponId", couponUse == null ? null : couponUse.userCouponId());
        result.put("couponName", couponUse == null ? null : couponUse.couponName());
        result.put("couponAmount", amounts.coupon());
        // 与落库口径一致统一用 int，避免同一字段在试算/下单两侧一个是 Long 一个是 Integer
        result.put("pointsUsed", (int) pointsUsed);
        result.put("pointsAmount", amounts.points());
        result.put("availablePoints", (int) pointService.available(userId));
        result.put("maxPoints", (int) pointService.maxPoints(userId, pointBase));
        result.put("freightAmount", amounts.freight());
        result.put("payAmount", amounts.pay());
        result.put("freightRule", rule);
        return result;
    }

    /**
     * 下单与试算共用的金额组装：实付 = 商品额 − 活动减免 − 券额 + 运费（M30 先活动、后券）。
     */
    private Amounts amounts(BigDecimal totalAmount, PromotionService.PromotionHit hit,
                            CouponService.CouponUse couponUse, BigDecimal pointsAmount) {
        BigDecimal promotion = hit == null ? BigDecimal.ZERO.setScale(AMOUNT_SCALE)
                : hit.discount().setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
        BigDecimal coupon = couponUse == null ? BigDecimal.ZERO.setScale(AMOUNT_SCALE)
                : couponUse.discount().setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
        BigDecimal points = pointsAmount == null ? BigDecimal.ZERO.setScale(AMOUNT_SCALE)
                : pointsAmount.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
        BigDecimal freight = freightRuleService.freightOf(totalAmount);
        BigDecimal pay = totalAmount.subtract(promotion).subtract(coupon).subtract(points).add(freight)
                .setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
        return new Amounts(promotion, coupon, points, freight, pay);
    }

    /** 批量取生效价：入参 SKU 先取原价，再交给 {@code FlashSaleService}（唯一取价入口）。 */
    private Map<Long, FlashSaleService.FlashPrice> flashPricesOf(List<Long> skuIds) {
        if (skuIds == null || skuIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, BigDecimal> originPrices = new HashMap<>();
        skuMapper.selectBatchIds(skuIds).forEach(sku -> originPrices.put(sku.getId(), sku.getPrice()));
        return flashSaleService.pricesOf(originPrices);
    }

    /** 限时折扣省额：Σ (原价 − 成交价) × 件数，历史单（未落原价）按 0 处理。 */
    private BigDecimal discountOf(List<OrderItem> items) {
        BigDecimal discount = BigDecimal.ZERO;
        for (OrderItem item : items) {
            if (item.getSkuPrice() == null || item.getQuantity() == null) {
                continue;
            }
            BigDecimal origin = item.getOriginPrice() == null ? item.getSkuPrice() : item.getOriginPrice();
            BigDecimal line = origin.subtract(item.getSkuPrice()).multiply(BigDecimal.valueOf(item.getQuantity()));
            if (line.signum() > 0) {
                discount = discount.add(line);
            }
        }
        return discount.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
    }

    /** 金额四元组：活动减免 / 券额 / 运费 / 实付，同样出现在试算与落库两条路径。 */
    private record Amounts(BigDecimal promotion, BigDecimal coupon, BigDecimal points,
                           BigDecimal freight, BigDecimal pay) {
    }

    /** 结算商品参数校验：去重、上限、空值，下单与试算共用。 */
    private List<Long> checkedSkuIds(List<Long> raw) {
        List<Long> skuIds = raw == null ? new ArrayList<>() : new ArrayList<>(raw);
        if (new HashSet<>(skuIds).size() < skuIds.size()) {
            throw new BizException("结算商品不能重复");
        }
        if (skuIds.size() > MAX_SETTLE_SKUS) {
            throw new BizException("一次最多结算 " + MAX_SETTLE_SKUS + " 种商品");
        }
        if (skuIds.stream().anyMatch(Objects::isNull)) {
            throw new BizException("结算商品不能包含空值");
        }
        return skuIds;
    }

    /**
     * 用户取消：待支付 → 已取消，回补库存。
     * 支付相关流转已迁移至 yichen-mall-payment 的 PaymentService（M3 支付域）。
     */
    @Transactional
    public void cancel(Long userId, Long orderId) {
        cancelOrder(requireOwnedOrder(userId, orderId), "user:" + userId);
    }

    /** 管理端取消订单：不校验买家归属。含状态变更 + 库存回补，需事务保证原子性。 */
    @Transactional
    public void adminCancel(Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException("订单不存在");
        }
        cancelOrder(order, "admin");
    }

    /**
     * 取消订单：先按内存状态快速失败给出准确提示，再以条件更新抢流转权。
     * 条件更新失败说明状态已被支付/其它请求改变，此时绝不能回补库存。
     */
    private void cancelOrder(Order order, String operator) {
        OrderStatus current = OrderStatus.of(order.getStatus());
        current.checkTransitTo(OrderStatus.CANCELLED);
        int updated = orderMapper.transitStatus(order.getId(), current.getCode(),
                OrderStatus.CANCELLED.getCode(), null, LocalDateTime.now());
        if (updated == 0) {
            throw new BizException("订单状态已变更，请刷新后重试");
        }
        replenish(order, listItems(order.getId()), operator);
        // 订单作废退券：已用券回退为未使用（已过期则置过期），与库存回补同一事务
        couponService.releaseByOrder(order.getId());
        // 作废订单释放冻结积分（未支付过，只解冻不扣减，M32）
        pointService.release(order);
    }

    /**
     * 确认收货：已发货 → 已完成。
     */
    public void confirm(Long userId, Long orderId) {
        Order order = requireOwnedOrder(userId, orderId);
        OrderStatus current = OrderStatus.of(order.getStatus());
        current.checkTransitTo(OrderStatus.COMPLETED);
        if (orderMapper.confirmReceipt(order.getId(), current.getCode(),
                OrderStatus.COMPLETED.getCode(), LocalDateTime.now()) == 0) {
            throw new BizException("订单状态已变更，请刷新后重试");
        }
    }

    /**
     * 管理端发货：首包裹把订单从「已支付(1)」推到「已发货(2)」并写首包裹摘要；
     * 已发货订单可继续追加包裹，只落包裹表，不改状态、不改 {@code ship_time}。
     *
     * <p>{@code items} 省略时按「剩余未发全部」发货，与 M19 的一次性发完完全等价，
     * 旧脚本与旧前端无需改动。累计已发件数按包裹明细 SUM 现算，超出剩余件数即拒。
     */
    @Transactional
    public void ship(Long orderId, ShipRequest request) {
        Order order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException("订单不存在");
        }
        String company = normalizeCompany(request);
        String shipNo = normalizeTrackingNo(request);
        List<OrderItem> items = listItems(orderId);
        if (items.isEmpty()) {
            throw new BizException("订单没有可发货的明细");
        }
        Map<Long, Integer> requested = normalizeShipItems(request);
        OrderStatus current = OrderStatus.of(order.getStatus());
        if (current == OrderStatus.PAID) {
            Map<Long, Integer> plan = resolveShipPlan(items, Map.of(), requested);
            LocalDateTime now = LocalDateTime.now();
            if (orderMapper.shipOrder(order.getId(), current.getCode(),
                    OrderStatus.SHIPPED.getCode(), now, company, shipNo) == 0) {
                throw new BizException("订单状态已变更，请刷新后重试");
            }
            savePackage(order, 1, company, shipNo, plan, items, now);
            // 站内通知（M93）：只有首发发「已发货」，追加包裹不再重复打扰买家
            noticeService.publish(NoticeTemplates.shipped(order.getUserId(), order.getId(),
                    order.getOrderNo(), company, shipNo,
                    plan.values().stream().mapToInt(Integer::intValue).sum()));
            return;
        }
        if (current != OrderStatus.SHIPPED) {
            current.checkTransitTo(OrderStatus.SHIPPED);
            throw new BizException("订单当前状态不可发货");
        }
        // 追加包裹：先锁订单行再算剩余件数，避免两个请求同时把最后 1 件各发一次
        Order locked = orderMapper.selectByIdForUpdate(orderId);
        if (locked == null || !Objects.equals(locked.getStatus(), OrderStatus.SHIPPED.getCode())) {
            throw new BizException("订单状态已变更，请刷新后重试");
        }
        Map<Long, Integer> shipped = shippedQuantities(orderId);
        Map<Long, Integer> plan = resolveShipPlan(items, shipped, requested);
        long existing = orderPackageMapper.selectCount(new LambdaQueryWrapper<OrderPackage>()
                .eq(OrderPackage::getOrderId, orderId));
        int seq = (int) existing + 1;
        if (seq > MAX_PACKAGES) {
            throw new BizException("包裹数已达上限（" + MAX_PACKAGES + "），请合并发货");
        }
        savePackage(locked, seq, company, shipNo, plan, items, LocalDateTime.now());
    }

    /**
     * 批量发货前的只读上下文（M46）：订单号 → {id, status, 明细件数, 已发件数}。
     *
     * <p>只读、不锁行、不改状态，供 CSV 预览判断「这单能不能发」。一次批量查三张表
     * （订单、明细、包裹明细）而不是逐单查，500 行也只有 3 条 SQL。
     * 真正的发货仍逐单走 {@link #ship(Long, ShipRequest)}，副作用不在这里。
     *
     * @param orderNos 订单号集合（可含 null / 重复 / 空白，内部归一）
     * @return 仅包含库里真实存在的订单；不存在的订单号不出现在结果里
     */
    public Map<String, ShipContext> shipContexts(Collection<String> orderNos) {
        if (orderNos == null || orderNos.isEmpty()) {
            return Map.of();
        }
        List<String> nos = orderNos.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(no -> !no.isEmpty())
                .distinct()
                .toList();
        if (nos.isEmpty()) {
            return Map.of();
        }
        List<Order> orders = orderMapper.selectList(new LambdaQueryWrapper<Order>()
                .in(Order::getOrderNo, nos));
        if (orders.isEmpty()) {
            return Map.of();
        }
        List<Long> orderIds = orders.stream().map(Order::getId).toList();
        Map<Long, Integer> itemCounts = new HashMap<>();
        for (OrderItem item : orderItemMapper.selectList(new LambdaQueryWrapper<OrderItem>()
                .in(OrderItem::getOrderId, orderIds))) {
            int quantity = item.getQuantity() == null ? 0 : item.getQuantity();
            itemCounts.merge(item.getOrderId(), quantity, Integer::sum);
        }
        Map<Long, Integer> shippedCounts = new HashMap<>();
        for (OrderPackageItem row : orderPackageItemMapper.selectList(
                new LambdaQueryWrapper<OrderPackageItem>().in(OrderPackageItem::getOrderId, orderIds))) {
            int quantity = row.getQuantity() == null ? 0 : row.getQuantity();
            shippedCounts.merge(row.getOrderId(), quantity, Integer::sum);
        }
        Map<String, ShipContext> contexts = new HashMap<>();
        for (Order order : orders) {
            contexts.put(order.getOrderNo(), new ShipContext(order.getId(), order.getStatus(),
                    itemCounts.getOrDefault(order.getId(), 0),
                    shippedCounts.getOrDefault(order.getId(), 0)));
        }
        return contexts;
    }

    /** 校验并归一承运商：1–32 字。归一口径见 {@link ShipRules#company(String)}（批量发货共用）。 */
    private String normalizeCompany(ShipRequest request) {
        return ShipRules.company(request == null ? null : request.getCompany());
    }

    /** 校验并归一运单号：去空白、转大写、4–64 位、仅字母数字与短横线（规则见 {@link ShipRules}）。 */
    private String normalizeTrackingNo(ShipRequest request) {
        return ShipRules.trackingNo(request == null ? null : request.getTrackingNo());
    }

    /** 把请求明细归一为「明细 ID → 件数」，同一明细重复出现按件数合并。 */
    private Map<Long, Integer> normalizeShipItems(ShipRequest request) {
        Map<Long, Integer> merged = new LinkedHashMap<>();
        if (request == null || request.getItems() == null) {
            return merged;
        }
        for (ShipItemRequest row : request.getItems()) {
            if (row == null || row.getOrderItemId() == null) {
                throw new BizException("请选择发货明细");
            }
            if (row.getQuantity() == null || row.getQuantity() < 1) {
                throw new BizException("发货件数至少 1 件");
            }
            merged.merge(row.getOrderItemId(), row.getQuantity(), Integer::sum);
        }
        return merged;
    }

    /**
     * 计算本次发货计划：未指定明细时取全部剩余；指定时逐行校验剩余件数。
     *
     * @param shipped 历史包裹累计已发件数（明细 ID → 件数）
     */
    private Map<Long, Integer> resolveShipPlan(List<OrderItem> items, Map<Long, Integer> shipped,
                                              Map<Long, Integer> requested) {
        Map<Long, OrderItem> byId = items.stream()
                .collect(Collectors.toMap(OrderItem::getId, Function.identity()));
        Map<Long, Integer> plan = new LinkedHashMap<>();
        if (requested.isEmpty()) {
            for (OrderItem item : items) {
                int remain = item.getQuantity() - shipped.getOrDefault(item.getId(), 0);
                if (remain > 0) {
                    plan.put(item.getId(), remain);
                }
            }
            if (plan.isEmpty()) {
                throw new BizException("订单已全部发货");
            }
            return plan;
        }
        for (Map.Entry<Long, Integer> entry : requested.entrySet()) {
            OrderItem item = byId.get(entry.getKey());
            if (item == null) {
                throw new BizException("订单明细不存在：" + entry.getKey());
            }
            int sent = shipped.getOrDefault(item.getId(), 0);
            int remain = item.getQuantity() - sent;
            if (entry.getValue() > remain) {
                throw new BizException("明细「" + item.getSkuName() + "」已发 " + sent
                        + " 件，剩余 " + remain + " 件");
            }
            plan.put(item.getId(), entry.getValue());
        }
        return plan;
    }

    /** 历史包裹累计已发件数：明细 ID → 件数，按包裹明细现算。 */
    private Map<Long, Integer> shippedQuantities(Long orderId) {
        List<OrderPackageItem> rows = orderPackageItemMapper.selectList(
                new LambdaQueryWrapper<OrderPackageItem>().eq(OrderPackageItem::getOrderId, orderId));
        Map<Long, Integer> shipped = new HashMap<>();
        for (OrderPackageItem row : rows) {
            shipped.merge(row.getOrderItemId(), row.getQuantity(), Integer::sum);
        }
        return shipped;
    }

    /** 落一个包裹及其明细；itemCount 为本次件数合计，便于列表展示。 */
    private void savePackage(Order order, int seq, String company, String shipNo,
                             Map<Long, Integer> plan, List<OrderItem> items, LocalDateTime now) {
        Map<Long, OrderItem> byId = items.stream()
                .collect(Collectors.toMap(OrderItem::getId, Function.identity()));
        OrderPackage pack = new OrderPackage();
        pack.setOrderId(order.getId());
        pack.setOrderNo(order.getOrderNo());
        pack.setSeq(seq);
        pack.setPackageNo(order.getOrderNo() + "-P" + seq);
        pack.setCompany(company);
        pack.setTrackingNo(shipNo);
        pack.setItemCount(plan.values().stream().mapToInt(Integer::intValue).sum());
        pack.setShipTime(now);
        pack.setCreatedAt(now);
        pack.setUpdatedAt(now);
        orderPackageMapper.insert(pack);
        for (Map.Entry<Long, Integer> entry : plan.entrySet()) {
            OrderItem item = byId.get(entry.getKey());
            OrderPackageItem row = new OrderPackageItem();
            row.setPackageId(pack.getId());
            row.setOrderId(order.getId());
            row.setOrderItemId(item.getId());
            row.setSkuId(item.getSkuId());
            row.setQuantity(entry.getValue());
            row.setCreatedAt(now);
            row.setUpdatedAt(now);
            orderPackageItemMapper.insert(row);
        }
    }

    /**
     * 自动确认收货：已发货且发货满 {@code autoConfirmDays} 天仍未确认的订单批量转「已完成」。
     *
     * <p>与超时关单同一套路：不信任查询快照，以条件更新的受影响行数为准。
     * 命中才写入 {@code finish_time}，与买家手动确认并发时只有一次生效，
     * 售后期限也不会被重复计时。
     *
     * @param days 发货后多少天自动确认；{@code <=0} 表示关闭
     * @return 实际自动确认的订单数
     */
    @Transactional
    public int autoConfirmShippedOrders(int days) {
        if (days <= 0) {
            return 0;
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime cutoff = now.minusDays(days);
        List<Order> candidates = orderMapper.selectShippedBefore(
                OrderStatus.SHIPPED.getCode(), cutoff, AUTO_CONFIRM_BATCH_SIZE);
        int confirmed = 0;
        for (Order order : candidates) {
            int updated = orderMapper.autoConfirm(order.getId(), OrderStatus.SHIPPED.getCode(),
                    OrderStatus.COMPLETED.getCode(), cutoff, now);
            if (updated > 0) {
                confirmed++;
            }
        }
        return confirmed;
    }

    /**
     * 超时关闭：待支付且超时的订单批量取消并回补库存（定时任务调用）。
     *
     * <p>不信任查询时的状态快照：与支付确认、用户取消并发时，以条件更新的
     * 受影响行数为准。只有真正把订单从「待支付」改为「已取消」的那次执行才回补库存，
     * 多实例同时跑本任务也不会重复回补。
     *
     * @return 实际关闭的订单数（不包括因状态变化而跳过的）
     */
    @Transactional
    public int cancelTimeoutOrders(int timeoutMinutes) {
        List<Order> timeoutOrders = orderMapper.selectList(new LambdaQueryWrapper<Order>()
                .eq(Order::getStatus, OrderStatus.UNPAID.getCode())
                .lt(Order::getCreatedAt, LocalDateTime.now().minusMinutes(timeoutMinutes))
                .orderByAsc(Order::getId)
                .last("LIMIT " + TIMEOUT_BATCH_SIZE));
        int cancelled = 0;
        for (Order order : timeoutOrders) {
            int updated = orderMapper.transitStatus(order.getId(), OrderStatus.UNPAID.getCode(),
                    OrderStatus.CANCELLED.getCode(), null, LocalDateTime.now());
            if (updated == 0) {
                continue; // 已被支付或人工取消：跳过，不重复回补
            }
            replenish(order, listItems(order.getId()), "system:timeout");
            couponService.releaseByOrder(order.getId());
            pointService.release(order);
            cancelled++;
        }
        return cancelled;
    }

    /**
     * 买家订单分页。
     *
     * <p>{@code keyword} 同时匹配订单号与明细商品名（trim、≤32 字，超长报业务错误）。
     *
     * <p>{@code afterSale=true} 时只返回有售后记录（任意状态）的订单：部分退款不改订单状态，
     * 光按 status=5/6 过滤会把「退了一件、订单仍是待发货」的订单漏掉。
     */
    public PageResult<Map<String, Object>> page(Long userId, long pageNo, long pageSize, Integer status,
                                                boolean afterSale, String keyword) {
        String kw = trimToNull(keyword);
        if (kw != null && kw.length() > MAX_KEYWORD_LENGTH) {
            throw new BizException("搜索关键词过长，最多 " + MAX_KEYWORD_LENGTH + " 字");
        }
        LambdaQueryWrapper<Order> wrapper = new LambdaQueryWrapper<Order>()
                .eq(Order::getUserId, userId)
                .eq(status != null, Order::getStatus, status)
                .orderByDesc(Order::getId);
        if (kw != null) {
            // 订单号或明细商品名命中（EXISTS 走 oms_order_item.idx_order），三个条件 AND 叠加
            wrapper.and(w -> w.like(Order::getOrderNo, kw).or()
                    .apply("EXISTS (SELECT 1 FROM oms_order_item i WHERE i.order_id = oms_order.id"
                            + " AND i.sku_name LIKE CONCAT('%', {0}, '%'))", kw));
        }
        if (afterSale) {
            List<Long> orderIds = refundMapper.listOrderIdsByUser(userId);
            if (orderIds.isEmpty()) {
                return PageResult.empty();
            }
            wrapper.in(Order::getId, orderIds);
        }
        Page<Order> page = orderMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)), wrapper);
        List<Map<String, Object>> records = page.getRecords().stream().map(this::toMap)
                .collect(Collectors.toList());
        decorateItemsBrief(records);
        decorateAfterSale(records);
        decorateCouponName(records);
        return PageResult.of(page.getTotal(), records);
    }

    /**
     * 列表页补商品明细（M47-0）：一次批量查本页全部明细与 SPU 主图，不做逐单 N+1。
     *
     * <p>每条订单下发 {@code items}（最多 {@value #LIST_ITEM_PREVIEW} 行快照）、
     * {@code itemCount}（件数之和）与 {@code lineCount}（明细行数），
     * 前端据 {@code lineCount > items.length} 提示「等 N 种商品」。
     * 明细字段与详情接口同名（skuName / mainImage / skuPrice），两侧渲染可共用格式化逻辑。
     */
    private void decorateItemsBrief(List<Map<String, Object>> records) {
        if (records.isEmpty()) {
            return;
        }
        List<Long> orderIds = records.stream().map(row -> (Long) row.get("id")).toList();
        List<OrderItem> all = orderItemMapper.selectList(new LambdaQueryWrapper<OrderItem>()
                .in(OrderItem::getOrderId, orderIds)
                .orderByAsc(OrderItem::getId));
        Map<Long, Spu> spuMap = loadSpus(all.stream().map(OrderItem::getSpuId)
                .filter(Objects::nonNull).distinct().toList());
        Map<Long, List<OrderItem>> byOrder = all.stream()
                .collect(Collectors.groupingBy(OrderItem::getOrderId, LinkedHashMap::new, Collectors.toList()));
        for (Map<String, Object> row : records) {
            List<OrderItem> items = byOrder.getOrDefault((Long) row.get("id"), List.of());
            row.put("itemCount", items.stream().mapToInt(OrderItem::getQuantity).sum());
            row.put("lineCount", items.size());
            row.put("items", items.stream().limit(LIST_ITEM_PREVIEW).map(item -> {
                Map<String, Object> map = new LinkedHashMap<>();
                map.put("skuId", item.getSkuId());
                map.put("spuId", item.getSpuId());
                map.put("skuName", item.getSkuName());
                // spuId 为空（历史脏数据）时不查图，避免不可变 Map 的 get(null) 抛 NPE
                Spu spu = item.getSpuId() == null ? null : spuMap.get(item.getSpuId());
                map.put("mainImage", spu == null ? null : spu.getMainImage());
                map.put("quantity", item.getQuantity());
                map.put("skuPrice", item.getSkuPrice());
                return map;
            }).toList());
        }
    }

    /**
     * 列表页补售后聚合字段（一次批量查，不做逐单 N+1）：
     * {@code afterSaleInProgress} 是否有进行中售后、{@code afterSaleStatus} 最近一条售后状态、
     * {@code afterSaleQuantity} 累计售后件数（管理端「售后 N 件」标签用）。
     */
    private void decorateAfterSale(List<Map<String, Object>> records) {
        if (records.isEmpty()) {
            return;
        }
        List<Long> orderIds = records.stream().map(row -> (Long) row.get("id")).toList();
        Map<Long, List<Refund>> byOrder = refundMapper.listByOrderIds(orderIds).stream()
                .collect(Collectors.groupingBy(Refund::getOrderId));
        for (Map<String, Object> row : records) {
            List<Refund> refunds = byOrder.getOrDefault((Long) row.get("id"), List.of());
            boolean inProgress = refunds.stream()
                    .anyMatch(refund -> RefundStatus.of(refund.getStatus()).inProgress());
            int quantity = refunds.stream()
                    .map(Refund::getQuantityTotal)
                    .filter(Objects::nonNull)
                    .mapToInt(Integer::intValue)
                    .sum();
            row.put("afterSaleInProgress", inProgress);
            row.put("afterSaleStatus", refunds.isEmpty() ? null : refunds.get(0).getStatus());
            row.put("afterSaleQuantity", quantity);
            row.put("afterSaleCount", refunds.size());
        }
    }

    /** 管理端订单列表：全量，不按 userId 过滤，覆盖游客（负数）与会员订单。 */
    public PageResult<Map<String, Object>> adminPage(long pageNo, long pageSize, Integer status,
                                                     String orderNo) {
        LambdaQueryWrapper<Order> wrapper = new LambdaQueryWrapper<Order>()
                .eq(status != null, Order::getStatus, status)
                .like(orderNo != null && !orderNo.isBlank(), Order::getOrderNo, orderNo)
                .orderByDesc(Order::getId);
        Page<Order> page = orderMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)), wrapper);
        List<Map<String, Object>> records = page.getRecords().stream().map(this::toMap)
                .collect(Collectors.toList());
        // M47-1：商品明细先下发，decoratePackagesBrief 直接复用其中的 itemCount，不再重复查一次明细
        decorateItemsBrief(records);
        decorateAfterSale(records);
        decoratePackagesBrief(records);
        decorateCouponName(records);
        return PageResult.of(page.getTotal(), records);
    }

    /** 列表补券名称（一次批量查）：未用券的订单 couponName 为 null，前端据此决定是否显示优惠行。 */
    private void decorateCouponName(List<Map<String, Object>> records) {
        if (records.isEmpty()) {
            return;
        }
        List<Long> couponIds = records.stream()
                .map(row -> (Long) row.get("couponId"))
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, String> names = couponService.namesOf(couponIds);
        for (Map<String, Object> row : records) {
            Long couponId = (Long) row.get("couponId");
            row.put("couponName", couponId == null ? null : names.get(couponId));
        }
    }

    /**
     * 列表页补包裹摘要（一次批量查，不做逐单 N+1）：{@code packageCount} 包裹数、
     * {@code shippedItemCount} 已发件数、{@code itemCount} 订单总件数、{@code allShipped} 是否全部发完。
     *
     * <p>管理端据此判断「已发货但没发完」的订单还要显示「追加发货」，并给列表发「N 个包裹」标签。
     * 历史订单没有包裹行但有 {@code shipNo} 时按 M19 口径视为一个整单包裹、已全部发完。
     */
    private void decoratePackagesBrief(List<Map<String, Object>> records) {
        if (records.isEmpty()) {
            return;
        }
        List<Long> orderIds = records.stream().map(row -> (Long) row.get("id")).toList();
        Map<Long, Integer> packageCount = new HashMap<>();
        for (OrderPackage pack : orderPackageMapper.selectList(new LambdaQueryWrapper<OrderPackage>()
                .in(OrderPackage::getOrderId, orderIds))) {
            packageCount.merge(pack.getOrderId(), 1, Integer::sum);
        }
        Map<Long, Integer> shipped = new HashMap<>();
        for (OrderPackageItem row : orderPackageItemMapper.selectList(new LambdaQueryWrapper<OrderPackageItem>()
                .in(OrderPackageItem::getOrderId, orderIds))) {
            shipped.merge(row.getOrderId(), row.getQuantity(), Integer::sum);
        }
        // itemCount 已由 decorateItemsBrief 下发时直接复用，避免同一页明细查两次
        Map<Long, Integer> total = new HashMap<>();
        if (records.stream().anyMatch(row -> row.get("itemCount") == null)) {
            for (OrderItem item : orderItemMapper.selectList(new LambdaQueryWrapper<OrderItem>()
                    .in(OrderItem::getOrderId, orderIds))) {
                total.merge(item.getOrderId(), item.getQuantity(), Integer::sum);
            }
        }
        for (Map<String, Object> row : records) {
            Long orderId = (Long) row.get("id");
            int count = packageCount.getOrDefault(orderId, 0);
            Integer known = (Integer) row.get("itemCount");
            int totalCount = known != null ? known : total.getOrDefault(orderId, 0);
            int shippedCount = shipped.getOrDefault(orderId, 0);
            if (count == 0 && row.get("shipNo") != null) {
                // 历史订单：订单级单号即一个整单包裹
                count = 1;
                shippedCount = totalCount;
            }
            row.put("packageCount", count);
            row.put("shippedItemCount", shippedCount);
            row.put("itemCount", totalCount);
            row.put("allShipped", totalCount > 0 && shippedCount >= totalCount);
        }
    }

    /**
     * 再来一单：把订单明细逐行加回购物车。
     *
     * <p>逐行判定、能加就加：下架或可用库存（{@code stock - locked_stock}）为 0 的明细跳过并回报原因；
     * 原数量超过可用库存时按可用库存加入。只写购物车，不锁库存、不建单、不用券。
     *
     * @return {@code added} 成功加入的 SKU 数、{@code addedQty} 加入的件数、{@code skipped} 跳过明细
     */
    public Map<String, Object> reorder(Long userId, Long orderId) {
        Order order = requireOwnedOrder(userId, orderId);
        List<OrderItem> items = listItems(order.getId());
        int added = 0;
        int addedQty = 0;
        List<Map<String, Object>> skipped = new ArrayList<>();
        for (OrderItem item : items) {
            Sku sku = skuMapper.selectById(item.getSkuId());
            if (sku == null || sku.getStatus() == null || sku.getStatus() != 1) {
                skipped.add(skipItem(item, "商品已下架"));
                continue;
            }
            int stock = sku.getStock() == null ? 0 : sku.getStock();
            int locked = sku.getLockedStock() == null ? 0 : sku.getLockedStock();
            int available = stock - locked;
            if (available <= 0) {
                skipped.add(skipItem(item, "库存不足"));
                continue;
            }
            int quantity = item.getQuantity() == null ? 1 : item.getQuantity();
            int addQty = Math.min(quantity, available);
            CartItemRequest request = new CartItemRequest();
            request.setSkuId(item.getSkuId());
            request.setQuantity(addQty);
            cartService.add(userId, request);
            added++;
            addedQty += addQty;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("added", added);
        result.put("addedQty", addedQty);
        result.put("skipped", skipped);
        return result;
    }

    private Map<String, Object> skipItem(OrderItem item, String reason) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("skuId", item.getSkuId());
        map.put("skuName", item.getSkuName());
        map.put("reason", reason);
        return map;
    }

    public Map<String, Object> detail(Long userId, Long orderId) {
        Order order = requireOwnedOrder(userId, orderId);
        return decorateDetail(order);
    }

    /** 管理端订单详情：不校验归属，任意订单均可查看。 */
    public Map<String, Object> adminDetail(Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException("订单不存在");
        }
        return decorateDetail(order);
    }

    /** 组装订单详情（明细 + 商品快照），供买家端与管理端共用。 */
    private Map<String, Object> decorateDetail(Order order) {
        Long orderId = order.getId();
        Map<String, Object> result = toMap(order);
        result.put("timeoutMinutes", timeoutMinutes);
        List<OrderItem> items = listItems(orderId);
        Map<Long, Spu> spuMap = loadSpus(items.stream().map(OrderItem::getSpuId).distinct().toList());
        decorateAfterSale(List.of(result));
        decorateCouponName(List.of(result));
        decorateAfterSaleWindow(result, order);
        decorateAutoConfirm(result, order);
        decoratePackages(result, order, items);
        result.put("discountAmount", discountOf(items));
        result.put("items", items.stream().map(it -> {
            Map<String, Object> map = itemToMap(it);
            Spu spu = spuMap.get(it.getSpuId());
            map.put("mainImage", spu == null ? null : spu.getMainImage());
            map.put("spuName", spu == null ? null : spu.getName());
            return map;
        }).toList());
        return result;
    }

    /**
     * 包裹列表与发货进度。
     *
     * <p>历史订单没有包裹行时，用订单级 {@code shipCompany/shipNo} 合成一个 {@code legacy} 包裹，
     * 前端只需一套渲染逻辑；全部明细发完才 {@code allShipped=true}。
     */
    private void decoratePackages(Map<String, Object> result, Order order, List<OrderItem> items) {
        List<OrderPackage> packages = orderPackageMapper.selectList(new LambdaQueryWrapper<OrderPackage>()
                .eq(OrderPackage::getOrderId, order.getId())
                .orderByAsc(OrderPackage::getSeq));
        Map<Long, OrderItem> itemById = items.stream()
                .collect(Collectors.toMap(OrderItem::getId, Function.identity()));
        List<Map<String, Object>> list = new ArrayList<>();
        int shippedCount = 0;
        if (packages.isEmpty()) {
            if (order.getShipNo() != null) {
                Map<String, Object> legacy = new LinkedHashMap<>();
                legacy.put("seq", 1);
                legacy.put("company", order.getShipCompany());
                legacy.put("trackingNo", order.getShipNo());
                legacy.put("shipTime", order.getShipTime());
                legacy.put("itemCount", items.stream().mapToInt(OrderItem::getQuantity).sum());
                legacy.put("legacy", true);
                legacy.put("items", items.stream().map(it -> packageItemMap(it, it.getQuantity())).toList());
                list.add(legacy);
                shippedCount = items.stream().mapToInt(OrderItem::getQuantity).sum();
            }
        } else {
            for (OrderPackage pack : packages) {
                List<OrderPackageItem> rows = orderPackageItemMapper.selectList(
                        new LambdaQueryWrapper<OrderPackageItem>()
                                .eq(OrderPackageItem::getPackageId, pack.getId()));
                List<Map<String, Object>> rowMaps = new ArrayList<>();
                for (OrderPackageItem row : rows) {
                    OrderItem item = itemById.get(row.getOrderItemId());
                    rowMaps.add(packageItemMap(item, row.getQuantity()));
                    shippedCount += row.getQuantity();
                }
                Map<String, Object> map = new LinkedHashMap<>();
                map.put("seq", pack.getSeq());
                map.put("company", pack.getCompany());
                map.put("trackingNo", pack.getTrackingNo());
                map.put("shipTime", pack.getShipTime());
                map.put("itemCount", pack.getItemCount());
                map.put("legacy", false);
                map.put("items", rowMaps);
                list.add(map);
            }
        }
        int totalCount = items.stream().mapToInt(OrderItem::getQuantity).sum();
        result.put("packages", list);
        result.put("shippedItemCount", shippedCount);
        result.put("allShipped", shippedCount >= totalCount && totalCount > 0);
    }

    /** 包裹明细行：明细 ID + SKU 信息 + 本次件数（订单明细缺失时只给 ID）。 */
    private Map<String, Object> packageItemMap(OrderItem item, int quantity) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("orderItemId", item == null ? null : item.getId());
        map.put("skuId", item == null ? null : item.getSkuId());
        map.put("skuName", item == null ? null : item.getSkuName());
        map.put("quantity", quantity);
        return map;
    }

    /** 售后期限：截止时间、剩余天数与是否超期；无期限时三者为 null/false。 */
    private void decorateAfterSaleWindow(Map<String, Object> result, Order order) {
        LocalDateTime now = LocalDateTime.now();
        result.put("finishTime", order.getFinishTime());
        result.put("afterSaleWindowDays", afterSaleWindow.getWindowDays());
        result.put("afterSaleDeadline", afterSaleWindow.deadline(order));
        result.put("afterSaleDaysLeft", afterSaleWindow.daysLeft(order, now));
        result.put("afterSaleExpired", afterSaleWindow.expired(order, now));
    }

    /** 自动确认收货：配置天数与预计自动确认时刻；仅「已发货」且开启时给出时刻。 */
    private void decorateAutoConfirm(Map<String, Object> result, Order order) {
        result.put("autoConfirmDays", Math.max(autoConfirmDays, 0));
        LocalDateTime autoConfirmAt = null;
        if (autoConfirmDays > 0
                && Objects.equals(order.getStatus(), OrderStatus.SHIPPED.getCode())
                && order.getShipTime() != null) {
            autoConfirmAt = order.getShipTime().plusDays(autoConfirmDays);
        }
        result.put("autoConfirmAt", autoConfirmAt);
    }

    private Map<Long, Spu> loadSpus(List<Long> spuIds) {
        if (spuIds.isEmpty()) {
            return Map.of();
        }
        return spuMapper.selectBatchIds(spuIds).stream()
                .collect(Collectors.toMap(Spu::getId, Function.identity(), (a, b) -> a));
    }

    private Order requireOwnedOrder(Long userId, Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            throw new BizException("订单不存在");
        }
        return order;
    }

    private List<OrderItem> listItems(Long orderId) {
        return orderItemMapper.selectList(new LambdaQueryWrapper<OrderItem>()
                .eq(OrderItem::getOrderId, orderId));
    }

    private void replenish(Order order, List<OrderItem> items, String operator) {
        for (OrderItem item : items) {
            if (skuMapper.unlockReplenish(item.getSkuId(), item.getQuantity()) > 0) {
                stockLogService.record(item.getSkuId(), StockLogType.RELEASE, item.getQuantity(),
                        -item.getQuantity(), order.getOrderNo(), operator, "取消/超时回补库存");
            }
        }
    }

    /**
     * 插入订单，订单号碰撞时换号重试。唯一键 `uk_order_no` 命中说明
     * 另一个实例在同一毫秒生成了相同序号，重试即可；超过上限按业务失败处理。
     */
    private void insertOrder(Order order) {
        for (int attempt = 1; attempt <= ORDER_NO_MAX_RETRY; attempt++) {
            order.setOrderNo(OrderNoGenerator.next());
            try {
                orderMapper.insert(order);
                return;
            } catch (DuplicateKeyException e) {
                if (attempt == ORDER_NO_MAX_RETRY) {
                    throw new BizException("订单创建失败，请稍后重试");
                }
                order.setId(null);
            }
        }
    }

    private Map<String, Object> toMap(Order order) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", order.getId());
        map.put("orderNo", order.getOrderNo());
        map.put("totalAmount", order.getTotalAmount());
        map.put("payAmount", order.getPayAmount());
        map.put("couponId", order.getCouponId());
        map.put("userCouponId", order.getUserCouponId());
        map.put("couponAmount", order.getCouponAmount() == null ? BigDecimal.ZERO : order.getCouponAmount());
        map.put("promotionId", order.getPromotionId());
        map.put("promotionName", order.getPromotionName());
        map.put("promotionAmount", order.getPromotionAmount() == null
                ? BigDecimal.ZERO : order.getPromotionAmount());
        map.put("pointsUsed", order.getPointsUsed() == null ? 0 : order.getPointsUsed());
        map.put("pointsAmount", order.getPointsAmount() == null ? BigDecimal.ZERO : order.getPointsAmount());
        map.put("earnedPoints", order.getEarnedPoints() == null ? 0 : order.getEarnedPoints());
        map.put("freightAmount", order.getFreightAmount() == null ? BigDecimal.ZERO : order.getFreightAmount());
        map.put("refundedFreight", order.getRefundedFreight() == null
                ? BigDecimal.ZERO : order.getRefundedFreight());
        map.put("receiverName", order.getReceiverName());
        map.put("receiverPhone", order.getReceiverPhone());
        map.put("receiverAddress", order.getReceiverAddress());
        map.put("status", order.getStatus());
        map.put("remark", order.getRemark());
        map.put("payTime", order.getPayTime());
        map.put("cancelTime", order.getCancelTime());
        map.put("finishTime", order.getFinishTime());
        map.put("shipTime", order.getShipTime());
        map.put("shipCompany", order.getShipCompany());
        map.put("shipNo", order.getShipNo());
        map.put("createdAt", order.getCreatedAt());
        decoratePayDeadline(map, order);
        return map;
    }

    /**
     * 待支付倒计时：截止时间 = 下单时间 + {@code timeout-minutes}，与 OrderTimeoutTask 关单口径完全一致。
     *
     * <p>只有待支付订单返回；剩余秒数不为负，任务还没扫到超时单时返回 0，由前端提示「即将关闭」。
     */
    private void decoratePayDeadline(Map<String, Object> map, Order order) {
        boolean unpaid = order.getStatus() != null && order.getStatus() == OrderStatus.UNPAID.getCode();
        if (!unpaid || order.getCreatedAt() == null || timeoutMinutes <= 0) {
            map.put("payDeadline", null);
            map.put("payRemainSeconds", null);
            return;
        }
        LocalDateTime deadline = order.getCreatedAt().plusMinutes(timeoutMinutes);
        long remain = Duration.between(LocalDateTime.now(), deadline).getSeconds();
        map.put("payDeadline", deadline);
        map.put("payRemainSeconds", Math.max(0, remain));
    }

    /** 空串归一为 null，避免订单里存空收货信息。 */
    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private Map<String, Object> itemToMap(OrderItem item) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", item.getId());
        map.put("skuId", item.getSkuId());
        map.put("spuId", item.getSpuId());
        map.put("skuName", item.getSkuName());
        map.put("skuPrice", item.getSkuPrice());
        map.put("originPrice", item.getOriginPrice() == null ? item.getSkuPrice() : item.getOriginPrice());
        map.put("flashSaleId", item.getFlashSaleId());
        map.put("flashSaleName", item.getFlashSaleName());
        map.put("quantity", item.getQuantity());
        map.put("totalAmount", item.getTotalAmount());
        return map;
    }
}
