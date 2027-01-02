package com.yichen.mall.tenant.service;

import com.yichen.mall.comment.dto.CommentRewardRuleRequest;
import com.yichen.mall.comment.service.CommentRewardRuleService;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.rbac.PermCodes;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.product.dto.CategoryCreateRequest;
import com.yichen.mall.product.dto.StocktakeRequests;
import com.yichen.mall.product.service.CategoryService;
import com.yichen.mall.product.service.StocktakeReasonService;
import com.yichen.mall.replenish.dto.PaymentAccountRequests;
import com.yichen.mall.replenish.entity.PaymentAccount;
import com.yichen.mall.replenish.service.PaymentAccountService;
import com.yichen.mall.system.entity.SysTenant;
import com.yichen.mall.system.mapper.SysTenantMapper;
import com.yichen.mall.trade.dto.FreightRuleRequest;
import com.yichen.mall.trade.dto.MemberLevelRequest;
import com.yichen.mall.trade.dto.PromotionRequest;
import com.yichen.mall.trade.dto.RefundReasonRequest;
import com.yichen.mall.trade.dto.SignInRuleRequest;
import com.yichen.mall.trade.service.FreightRuleService;
import com.yichen.mall.trade.service.MemberLevelService;
import com.yichen.mall.trade.service.PromotionService;
import com.yichen.mall.trade.service.RefundReasonService;
import com.yichen.mall.trade.service.SignInService;
import com.yichen.mall.tenant.dto.TenantBootstrapResult;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 新店铺初始化：把「单店跑得起来最少需要的那批主数据」幂等播种进指定租户。
 *
 * <p>不播种商品、优惠券、轮播图、订单——商品由店铺自己建，演示数据只属于平台自营。
 * 每类先按 {@code tenant_id} 查一次，已有就跳过并在结果里列出，因此重复调用是安全的。
 *
 * <p>主数据全部通过各业务服务自己的写入入口创建，保证校验与租户落值口径与后台手工配置一致。
 */
@Service
public class TenantBootstrapService {

    static final String KEY_CATEGORIES = "categories";
    static final String KEY_FREIGHT_RULE = "freightRule";
    static final String KEY_LEVELS = "levels";
    static final String KEY_SIGN_IN_RULE = "signInRule";
    static final String KEY_COMMENT_REWARD_RULE = "commentRewardRule";
    static final String KEY_REFUND_REASONS = "refundReasons";
    static final String KEY_PROMOTION = "promotion";
    static final String KEY_STOCKTAKE_REASONS = "stocktakeReasons";
    static final String KEY_PAYMENT_ACCOUNTS = "paymentAccounts";
    static final String KEY_ROLES = "roles";

    private static final String SQL_EXISTS = "SELECT COUNT(*) FROM %s WHERE tenant_id = ? AND deleted = 0";
    private static final String TABLE_CATEGORY = "pms_category";
    private static final String TABLE_FREIGHT_RULE = "mkt_freight_rule";
    private static final String TABLE_LEVEL = "ums_member_level";
    private static final String TABLE_SIGN_IN_RULE = "mkt_sign_in_rule";
    private static final String TABLE_COMMENT_REWARD_RULE = "mkt_comment_reward_rule";
    private static final String TABLE_REFUND_REASON = "oms_refund_reason";
    private static final String TABLE_PROMOTION = "mkt_promotion";
    private static final String TABLE_STOCKTAKE_REASON = "pms_stocktake_reason";
    private static final String TABLE_PAYMENT_ACCOUNT = "pms_payment_account";
    private static final String TABLE_ROLE = "sys_role";

    private static final int ENABLED = 1;
    private static final int DEFAULT_SORT_NO = 10;
    private static final int STATUS_ENABLED = 1;

    private final SysTenantMapper tenantMapper;
    private final JdbcTemplate jdbcTemplate;
    private final CategoryService categoryService;
    private final FreightRuleService freightRuleService;
    private final MemberLevelService memberLevelService;
    private final SignInService signInService;
    private final CommentRewardRuleService commentRewardRuleService;
    private final RefundReasonService refundReasonService;
    private final PromotionService promotionService;
    private final StocktakeReasonService stocktakeReasonService;
    private final PaymentAccountService paymentAccountService;

    public TenantBootstrapService(SysTenantMapper tenantMapper, JdbcTemplate jdbcTemplate,
                                  CategoryService categoryService, FreightRuleService freightRuleService,
                                  MemberLevelService memberLevelService, SignInService signInService,
                                  CommentRewardRuleService commentRewardRuleService,
                                  RefundReasonService refundReasonService,
                                  PromotionService promotionService,
                                  StocktakeReasonService stocktakeReasonService,
                                  PaymentAccountService paymentAccountService) {
        this.tenantMapper = tenantMapper;
        this.jdbcTemplate = jdbcTemplate;
        this.categoryService = categoryService;
        this.freightRuleService = freightRuleService;
        this.memberLevelService = memberLevelService;
        this.signInService = signInService;
        this.commentRewardRuleService = commentRewardRuleService;
        this.refundReasonService = refundReasonService;
        this.promotionService = promotionService;
        this.stocktakeReasonService = stocktakeReasonService;
        this.paymentAccountService = paymentAccountService;
    }

    /**
     * 初始化指定店铺：切到目标租户上下文里逐类查后插。
     *
     * @param tenantId 店铺 ID（不可为 0：平台自营自带演示数据，重复播种没有意义）
     */
    @Transactional(rollbackFor = Exception.class)
    public TenantBootstrapResult bootstrap(Long tenantId) {
        TenantService.requirePlatformAdmin();
        if (tenantId == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "店铺不存在");
        }
        SysTenant tenant = tenantMapper.selectById(tenantId);
        if (tenant == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "店铺不存在");
        }
        if (tenant.getStatus() == null || tenant.getStatus() != STATUS_ENABLED) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "店铺已停用，请先启用再初始化");
        }
        return TenantContext.call(tenantId, () -> doBootstrap(tenantId));
    }

    private TenantBootstrapResult doBootstrap(Long tenantId) {
        Map<String, Integer> created = new LinkedHashMap<>();
        List<String> skipped = new ArrayList<>();
        seed(KEY_CATEGORIES, TABLE_CATEGORY, created, skipped, this::seedCategories);
        seed(KEY_FREIGHT_RULE, TABLE_FREIGHT_RULE, created, skipped, this::seedFreightRule);
        seed(KEY_LEVELS, TABLE_LEVEL, created, skipped, this::seedLevels);
        seed(KEY_SIGN_IN_RULE, TABLE_SIGN_IN_RULE, created, skipped, this::seedSignInRule);
        seed(KEY_COMMENT_REWARD_RULE, TABLE_COMMENT_REWARD_RULE, created, skipped,
                this::seedCommentRewardRule);
        seed(KEY_REFUND_REASONS, TABLE_REFUND_REASON, created, skipped, this::seedRefundReasons);
        seed(KEY_PROMOTION, TABLE_PROMOTION, created, skipped, this::seedPromotion);
        seed(KEY_STOCKTAKE_REASONS, TABLE_STOCKTAKE_REASON, created, skipped,
                this::seedStocktakeReasons);
        seed(KEY_PAYMENT_ACCOUNTS, TABLE_PAYMENT_ACCOUNT, created, skipped, this::seedPaymentAccounts);
        seed(KEY_ROLES, TABLE_ROLE, created, skipped, this::seedRoles);
        return new TenantBootstrapResult(tenantId, created, skipped);
    }

    private void seed(String key, String table, Map<String, Integer> created,
                      List<String> skipped, SeedAction action) {
        Integer exists = jdbcTemplate.queryForObject(String.format(SQL_EXISTS, table),
                Integer.class, TenantContext.getTenantId());
        if (exists != null && exists > 0) {
            skipped.add(key);
            return;
        }
        created.put(key, action.seed());
    }

    private int seedCategories() {
        String[] names = {"数码电子", "服饰鞋包", "食品生鲜"};
        for (int i = 0; i < names.length; i++) {
            CategoryCreateRequest request = new CategoryCreateRequest();
            request.setName(names[i]);
            request.setParentId(0L);
            request.setSort(i + 1);
            categoryService.create(request);
        }
        return names.length;
    }

    private int seedFreightRule() {
        FreightRuleRequest request = new FreightRuleRequest();
        request.setName("默认运费");
        request.setFreeThreshold(new BigDecimal("99.00"));
        request.setBaseFee(BigDecimal.ZERO);
        request.setEnabled(ENABLED);
        request.setSortNo(DEFAULT_SORT_NO);
        freightRuleService.adminSave(request);
        return 1;
    }

    private int seedLevels() {
        createLevel("NORMAL", "普通会员", 0L, "1.00", 10);
        createLevel("SILVER", "银卡会员", 1000L, "1.20", 20);
        createLevel("GOLD", "金卡会员", 5000L, "1.50", 30);
        createLevel("DIAMOND", "钻石会员", 20000L, "2.00", 40);
        return 4;
    }

    private void createLevel(String code, String name, long growthMin, String rate, int sortNo) {
        MemberLevelRequest request = new MemberLevelRequest();
        request.setCode(code);
        request.setName(name);
        request.setGrowthMin(growthMin);
        request.setPointRate(new BigDecimal(rate));
        request.setSortNo(sortNo);
        memberLevelService.create(request);
    }

    private int seedSignInRule() {
        SignInRuleRequest request = new SignInRuleRequest();
        request.setName("每日签到");
        request.setBasePoints(5);
        request.setCycleDays(7);
        request.setCycleBonus(20);
        request.setEnabled(ENABLED);
        request.setSortNo(DEFAULT_SORT_NO);
        signInService.adminSave(request);
        return 1;
    }

    private int seedCommentRewardRule() {
        CommentRewardRuleRequest request = new CommentRewardRuleRequest();
        request.setName("评价有礼");
        request.setBasePoints(10);
        request.setImagePoints(20);
        request.setEnabled(ENABLED);
        request.setSortNo(DEFAULT_SORT_NO);
        commentRewardRuleService.adminSave(request);
        return 1;
    }

    private int seedRefundReasons() {
        List<ReasonSeed> seeds = List.of(
                new ReasonSeed("NO_LONGER_NEEDED", "不想要了", 7, 10),
                new ReasonSeed("WRONG_ITEM", "拍错了 / 信息填错", 7, 20),
                new ReasonSeed("NOT_AS_DESCRIBED", "商品与描述不符", 7, 30),
                new ReasonSeed("OUT_OF_STOCK", "缺货 / 迟迟未发货", 1, 40),
                new ReasonSeed("QUALITY_ISSUE", "质量问题（破损 / 瑕疵）", 6, 50),
                new ReasonSeed("DAMAGED_IN_TRANSIT", "运输破损", 6, 60),
                new ReasonSeed("MISSING_PARTS", "少件 / 发错货", 6, 70),
                new ReasonSeed("SIZE_NOT_FIT", "尺寸 / 规格不合适", 6, 80),
                new ReasonSeed("AGREED_WITH_SELLER", "协商一致退款", 7, 90),
                new ReasonSeed("OTHER", "其他原因", 7, 999));
        for (ReasonSeed seed : seeds) {
            RefundReasonRequest request = new RefundReasonRequest();
            request.setCode(seed.code());
            request.setName(seed.name());
            request.setTypeScope(seed.scope());
            request.setSortNo(seed.sortNo());
            refundReasonService.create(request);
        }
        return seeds.size();
    }

    private int seedPromotion() {
        PromotionRequest request = new PromotionRequest();
        request.setName("开业满减");
        request.setStartTime(LocalDateTime.of(2026, 1, 1, 0, 0));
        request.setEndTime(LocalDateTime.of(2099, 12, 31, 23, 59, 59));
        // 默认停用：与平台自营的「演示满减」一致，避免新店一开张就自动打折
        request.setEnabled(0);
        request.setSortNo(DEFAULT_SORT_NO);
        request.setTiers(List.of(tier("200.00", "30.00"), tier("500.00", "80.00")));
        promotionService.create(request);
        return 1;
    }

    /** 盘点差异原因：与 V45 的平台自营种子同一套 8 条（新店没有字典就没法归因）。 */
    private int seedStocktakeReasons() {
        List<StocktakeReasonSeed> seeds = List.of(
                new StocktakeReasonSeed("PICK_ERROR", "拣货错发", 2, 10),
                new StocktakeReasonSeed("LOST", "丢失/短少", 2, 20),
                new StocktakeReasonSeed("DAMAGED", "破损报废", 2, 30),
                new StocktakeReasonSeed("INBOUND_MISS", "入库漏记", 2, 40),
                new StocktakeReasonSeed("RETURN_MISS", "退货未入账", 1, 50),
                new StocktakeReasonSeed("MISPLACED", "货位串货", 2, 60),
                new StocktakeReasonSeed("COUNT_ERROR", "盘错更正", 3, 70),
                new StocktakeReasonSeed("OTHER", "其他", 3, 999));
        for (StocktakeReasonSeed seed : seeds) {
            stocktakeReasonService.create(new StocktakeRequests.ReasonSave(
                    seed.code(), seed.name(), seed.direction(), seed.sortNo(), null));
        }
        return seeds.size();
    }

    private record StocktakeReasonSeed(String code, String name, int direction, int sortNo) {
    }

    /**
     * 资金账户：新店给 1 个「现金」账户（期初 0、无期初日期），否则登记付款时选不到账户，
     * 第一笔付款就变成「未指定账户」。银行/第三方账户留给店铺自己按实际开户情况建（要填开户行与账号）。
     */
    private int seedPaymentAccounts() {
        paymentAccountService.create(new PaymentAccountRequests.Save(null, "现金", PaymentAccount.TYPE_CASH,
                null, null, null, BigDecimal.ZERO, null, DEFAULT_SORT_NO, "新店铺初始化：库存现金"));
        return 1;
    }

    private static PromotionRequest.Tier tier(String threshold, String discount) {
        PromotionRequest.Tier tier = new PromotionRequest.Tier();
        tier.setThresholdAmount(new BigDecimal(threshold));
        tier.setDiscountAmount(new BigDecimal(discount));
        return tier;
    }


    /**
     * 内置角色（M91）：运营 / 仓储 / 财务 / 只读审计。超管不落角色，靠 {@code sys_user.super_admin}。
     *
     * <p>播种后不覆盖：角色被人工改过，重跑初始化不还原（否则会把用户的调整改回去）。权限点用
     * {@code PermCodes} 的 code 常量，避免表里出现代码里没有的孤儿点。
     */
    private int seedRoles() {
        Long tenantId = TenantContext.getTenantId();
        int created = 0;
        created += insertRole(tenantId, "ops", "运营", "商品、营销、会员与评价的日常维护", 10,
                List.of(PermCodes.DASHBOARD_VIEW, PermCodes.CATALOG_VIEW, PermCodes.CATALOG_EDIT,
                        PermCodes.MKT_VIEW, PermCodes.MKT_EDIT, PermCodes.MEMBER_VIEW,
                        PermCodes.MEMBER_EDIT, PermCodes.COMMENT_VIEW, PermCodes.COMMENT_MODERATE,
                        PermCodes.ORDER_VIEW, PermCodes.REFUND_VIEW, PermCodes.STOCK_VIEW));
        created += insertRole(tenantId, "warehouse", "仓储", "库存、盘点与订单发货", 20,
                List.of(PermCodes.DASHBOARD_VIEW, PermCodes.CATALOG_VIEW, PermCodes.STOCK_VIEW,
                        PermCodes.STOCK_ADJUST, PermCodes.STOCKTAKE_VIEW,
                        PermCodes.STOCKTAKE_MANAGE, PermCodes.ORDER_VIEW, PermCodes.ORDER_SHIP,
                        PermCodes.PURCHASE_VIEW, PermCodes.PURCHASE_EDIT));
        created += insertRole(tenantId, "finance", "财务", "应付、发票、资金与对账", 30,
                List.of(PermCodes.DASHBOARD_VIEW, PermCodes.ORDER_VIEW, PermCodes.REFUND_VIEW,
                        PermCodes.REFUND_AUDIT, PermCodes.PURCHASE_VIEW, PermCodes.FINANCE_VIEW,
                        PermCodes.FINANCE_EDIT, PermCodes.SYSTEM_VIEW));
        created += insertRole(tenantId, "auditor", "只读审计", "只看不改：订单、售后、采购、财务、库存与留痕", 40,
                List.of(PermCodes.DASHBOARD_VIEW, PermCodes.ORDER_VIEW, PermCodes.REFUND_VIEW,
                        PermCodes.PURCHASE_VIEW, PermCodes.FINANCE_VIEW, PermCodes.STOCK_VIEW,
                        PermCodes.MEMBER_VIEW, PermCodes.SYSTEM_VIEW));
        return created;
    }

    private int insertRole(Long tenantId, String code, String name, String remark, int sortNo,
                           List<PermCodes> perms) {
        jdbcTemplate.update("INSERT INTO sys_role (tenant_id, code, name, remark, built_in, sort_no, "
                + "status) VALUES (?, ?, ?, ?, 1, ?, 1)", tenantId, code, name, remark, sortNo);
        Long roleId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_role WHERE tenant_id = ? AND code = ? AND deleted = 0",
                Long.class, tenantId, code);
        for (PermCodes perm : perms) {
            jdbcTemplate.update("INSERT INTO sys_role_permission (tenant_id, role_id, perm_code) "
                    + "VALUES (?, ?, ?)", tenantId, roleId, perm.code());
        }
        return 1;
    }

    /** 一类主数据的播种动作，返回新建条数。 */
    @FunctionalInterface
    private interface SeedAction {
        int seed();
    }

    /** 售后原因种子：与平台自营的 10 条话术一致。 */
    private record ReasonSeed(String code, String name, int scope, int sortNo) {
    }
}
