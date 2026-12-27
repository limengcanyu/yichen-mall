package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Supplier;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.product.service.SupplierService;
import com.yichen.mall.replenish.dto.ReplenishRequests;
import com.yichen.mall.replenish.dto.ReplenishViews;
import com.yichen.mall.replenish.entity.ReplenishOrder;
import com.yichen.mall.replenish.entity.ReplenishOrderItem;
import com.yichen.mall.replenish.entity.ReplenishRule;
import com.yichen.mall.replenish.mapper.MissingCostRow;
import com.yichen.mall.replenish.mapper.ReplenishOrderItemMapper;
import com.yichen.mall.replenish.mapper.ReplenishOrderMapper;
import com.yichen.mall.replenish.mapper.ReplenishQueryMapper;
import com.yichen.mall.replenish.mapper.ReplenishRuleMapper;
import com.yichen.mall.replenish.mapper.ReplenishSkuRow;
import com.yichen.mall.replenish.mapper.SkuSalesRow;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 补货建议：建议量算法（起订量取整、安全库存兜底）、规则 upsert 校验、预览汇总与过滤、
 * 生成补货单的跳过判定、状态流转条件更新、CSV 导出表头。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReplenishServiceTest {

    private static final java.util.concurrent.atomic.AtomicLong NEXT_ORDER_ID =
            new java.util.concurrent.atomic.AtomicLong(900L);

    @Mock
    private ReplenishRuleMapper ruleMapper;

    @Mock
    private ReplenishOrderMapper orderMapper;

    @Mock
    private ReplenishOrderItemMapper itemMapper;

    @Mock
    private ReplenishQueryMapper queryMapper;

    @Mock
    private ReplenishReceiptService receiptService;

    @Mock
    private SupplierService supplierService;

    private ReplenishService service;

    /** LambdaUpdateWrapper 需要实体元数据缓存；纯单测无 Spring 容器，手动初始化。 */
    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ReplenishRule.class);
        TableInfoHelper.initTableInfo(assistant, ReplenishOrder.class);
        TableInfoHelper.initTableInfo(assistant, ReplenishOrderItem.class);
    }

    @BeforeEach
    void setUp() {
        service = new ReplenishService(ruleMapper, orderMapper, itemMapper, queryMapper,
                new CsvCodec(), receiptService, supplierService, 10);
        when(orderMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(supplierService.byIds(any())).thenReturn(Map.of());
        // 插入不回填自增 id，这里补上：拆单结果的 orderId 就是插入后拿到的 id
        when(orderMapper.insert(any(ReplenishOrder.class))).thenAnswer(invocation -> {
            ReplenishOrder inserted = invocation.getArgument(0);
            if (inserted.getId() == null) {
                inserted.setId(NEXT_ORDER_ID.incrementAndGet());
            }
            return 1;
        });
    }

    // ---------- 算法 ----------

    @Test
    void suggestQtyReturnsZeroWhenStockIsEnough() {
        int qty = ReplenishService.suggestQty(new BigDecimal("1.00"), 15, 5, 100, 1);
        assertEquals(0, qty);
    }

    @Test
    void suggestQtyRoundsUpToMinOrderQty() {
        // target = ceil(1.20 × 15) + 5 = 23；可售 8 → 缺 15；起订量 6 → 18
        int qty = ReplenishService.suggestQty(new BigDecimal("1.20"), 15, 5, 8, 6);
        assertEquals(18, qty);
    }

    @Test
    void suggestQtyFallsBackToSafetyStockWhenNoSales() {
        int qty = ReplenishService.suggestQty(BigDecimal.ZERO, 15, 5, 0, 1);
        assertEquals(5, qty);
    }

    @Test
    void suggestQtyCeilsFractionalDemand() {
        // 0.34 × 15 = 5.10 → ceil 6，安全库存 0、可售 0
        int qty = ReplenishService.suggestQty(new BigDecimal("0.34"), 15, 0, 0, 1);
        assertEquals(6, qty);
    }

    @Test
    void suggestQtyNormalizesInvalidArguments() {
        // 覆盖天数 0 兜底 1 天、起订量 0 兜底 1、安全库存负数按 0
        assertEquals(3, ReplenishService.suggestQty(new BigDecimal("3.00"), 0, -8, 0, 0));
    }

    @Test
    void suggestQtyTreatsNullSalesAsZero() {
        assertEquals(5, ReplenishService.suggestQty(null, 15, 5, 0, 1));
    }

    // ---------- 规则保存 ----------

    @Test
    void saveRulesRejectsEmptyBatch() {
        BizException ex = assertThrows(BizException.class, () -> service.saveRules(List.of()));
        assertEquals("至少要有一条补货参数", ex.getMessage());
    }

    @Test
    void saveRulesRejectsTooManyItems() {
        List<ReplenishRequests.RuleItem> items = java.util.stream.LongStream.rangeClosed(1, 51)
                .mapToObj(id -> new ReplenishRequests.RuleItem(id, 5, 15, 1, 1, null, null))
                .toList();
        BizException ex = assertThrows(BizException.class, () -> service.saveRules(items));
        assertTrue(ex.getMessage().contains("一次最多保存 50 条"));
    }

    @Test
    void saveRulesRejectsDuplicatedSku() {
        List<ReplenishRequests.RuleItem> items = List.of(
                new ReplenishRequests.RuleItem(7L, 5, 15, 1, 1, null, null),
                new ReplenishRequests.RuleItem(7L, 6, 15, 1, 1, null, null));
        BizException ex = assertThrows(BizException.class, () -> service.saveRules(items));
        assertTrue(ex.getMessage().contains("同一 SKU 重复提交"));
    }

    @Test
    void saveRulesRejectsUnknownSku() {
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of());
        BizException ex = assertThrows(BizException.class,
                () -> service.saveRules(List.of(new ReplenishRequests.RuleItem(7L, 5, 15, 1, 1, null, null))));
        assertTrue(ex.getMessage().contains("不存在或已停用"));
    }

    @Test
    void saveRulesValidatesNumbers() {
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(sku(7L, 0)));
        assertThrows(BizException.class,
                () -> service.saveRules(List.of(new ReplenishRequests.RuleItem(7L, -1, 15, 1, 1, null, null))));
        assertThrows(BizException.class,
                () -> service.saveRules(List.of(new ReplenishRequests.RuleItem(7L, 5, 0, 1, 1, null, null))));
        assertThrows(BizException.class,
                () -> service.saveRules(List.of(new ReplenishRequests.RuleItem(7L, 5, 15, 0, 1, null, null))));
        assertThrows(BizException.class,
                () -> service.saveRules(List.of(new ReplenishRequests.RuleItem(7L, 5, 15, 1, 3, null, null))));
        assertThrows(BizException.class, () -> service.saveRules(List.of(
                new ReplenishRequests.RuleItem(7L, 5, 15, 1, 1, null, "字".repeat(201)))));
    }

    @Test
    void saveRulesInsertsNewRuleWithDefaults() {
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(sku(7L, 0)));
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of());

        int saved = service.saveRules(List.of(new ReplenishRequests.RuleItem(7L, null, null, null, null, null, "首单")));

        assertEquals(1, saved);
        ArgumentCaptor<ReplenishRule> captor = ArgumentCaptor.forClass(ReplenishRule.class);
        verify(ruleMapper).insert(captor.capture());
        ReplenishRule rule = captor.getValue();
        assertEquals(5, rule.getSafetyStock());
        assertEquals(15, rule.getCoverDays());
        assertEquals(1, rule.getMinOrderQty());
        assertEquals(1, rule.getEnabled());
        assertEquals(0, rule.getInspectRequired());
        assertEquals("首单", rule.getRemark());
        verify(ruleMapper, never()).update(any(), any(Wrapper.class));
    }

    @Test
    void saveRulesUpdatesExistingRule() {
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(sku(7L, 0)));
        ReplenishRule existing = rule(9L, 7L);
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(existing));

        service.saveRules(List.of(new ReplenishRequests.RuleItem(7L, 20, 40, 6, 0, null, null)));

        verify(ruleMapper, never()).insert(any(ReplenishRule.class));
        verify(ruleMapper).update(isNull(), any(Wrapper.class));
    }

    @Test
    void saveRulesPersistsInspectRequired() {
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(sku(7L, 0)));
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of());

        service.saveRules(List.of(new ReplenishRequests.RuleItem(7L, 5, 15, 1, 1, 1, null)));

        ArgumentCaptor<ReplenishRule> captor = ArgumentCaptor.forClass(ReplenishRule.class);
        verify(ruleMapper).insert(captor.capture());
        assertEquals(1, captor.getValue().getInspectRequired());
    }

    @Test
    void saveRulesRejectsInvalidInspectRequired() {
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(sku(7L, 0)));

        BizException ex = assertThrows(BizException.class, () -> service.saveRules(
                List.of(new ReplenishRequests.RuleItem(7L, 5, 15, 1, 1, 2, null))));

        assertEquals("到货质检只能是 0 或 1", ex.getMessage());
    }

    @Test
    void updateRuleRejectsInvalidInspectRequired() {
        when(ruleMapper.selectById(9L)).thenReturn(rule(9L, 7L));

        BizException ex = assertThrows(BizException.class, () -> service.updateRule(9L,
                new ReplenishRequests.RuleUpdate(5, 15, 1, 3, null)));

        assertEquals("到货质检只能是 0 或 1", ex.getMessage());
    }

    @Test
    void updateRulePersistsInspectRequired() {
        ReplenishRule existing = rule(9L, 7L);
        when(ruleMapper.selectById(9L)).thenReturn(existing);
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(existing));
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(sku(7L, 3)));
        when(queryMapper.sumPaidQuantityBySku(any(), any())).thenReturn(List.of());

        service.updateRule(9L, new ReplenishRequests.RuleUpdate(null, null, null, 1, null));

        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(ruleMapper).update(isNull(), captor.capture());
        String sqlSet = ((LambdaUpdateWrapper<ReplenishRule>) captor.getValue()).getSqlSet();
        assertTrue(sqlSet.contains("inspect_required"));
    }

    @Test
    void updateRuleRejectsMissingRule() {
        when(ruleMapper.selectById(99L)).thenReturn(null);
        BizException ex = assertThrows(BizException.class,
                () -> service.updateRule(99L, new ReplenishRequests.RuleUpdate(5, 15, 1, null, null)));
        assertTrue(ex.getMessage().contains("补货参数不存在"));
    }

    @Test
    void updateRuleReturnsFreshView() {
        ReplenishRule existing = rule(9L, 7L);
        when(ruleMapper.selectById(9L)).thenReturn(existing);
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(existing));
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(sku(7L, 3)));
        when(queryMapper.sumPaidQuantityBySku(any(), any()))
                .thenReturn(List.of(new SkuSalesRow(7L, 60)));

        ReplenishViews.RuleView view = service.updateRule(9L, new ReplenishRequests.RuleUpdate(8, 20, 4, null, "备注"));

        assertEquals(7L, view.skuId());
        assertEquals("SKU-7", view.skuNo());
        assertEquals(3, view.availableStock());
        assertEquals(new BigDecimal("2.00"), view.dailySales());
    }

    @Test
    void updateRuleStatusRejectsInvalidValue() {
        assertThrows(BizException.class, () -> service.updateRuleStatus(9L, 3));
    }

    @Test
    void updateRuleStatusRejectsMissingRule() {
        when(ruleMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);
        BizException ex = assertThrows(BizException.class, () -> service.updateRuleStatus(9L, 0));
        assertTrue(ex.getMessage().contains("补货参数不存在"));
    }

    // ---------- 预览 ----------

    @Test
    void previewRejectsOutOfRangeDays() {
        assertThrows(BizException.class, () -> service.preview(0, null, null, null));
        assertThrows(BizException.class, () -> service.preview(91, null, null, null));
        assertThrows(BizException.class, () -> service.preview(null, 0, null, null));
        assertThrows(BizException.class, () -> service.preview(null, 91, null, null));
    }

    @Test
    void previewSumsSuggestionsAndSortsByQty() {
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(1L, 7L), rule(2L, 8L)));
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(sku(7L, 0), sku(8L, 0)));
        when(queryMapper.sumPaidQuantityBySku(any(), any())).thenReturn(List.of(
                new SkuSalesRow(7L, 30),
                new SkuSalesRow(8L, 300)));
        when(queryMapper.countLowStockWithoutRule(10)).thenReturn(2);

        ReplenishViews.PreviewView view = service.preview(30, null, null, false);

        assertEquals(2, view.suggestCount());
        // sku7：日均 1.00 → 15 + 5；sku8：日均 10.00 → 150 + 5
        assertEquals(20 + 155, view.suggestQty());
        assertEquals(2, view.noRuleLowCount());
        assertEquals(30, view.salesDays());
        assertEquals(8L, view.rows().get(0).skuId());
        assertEquals(155, view.rows().get(0).suggestQty());
    }

    @Test
    void previewFiltersRowsWithoutSuggestionWhenOnlyLow() {
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(1L, 7L), rule(2L, 8L)));
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(sku(7L, 0), sku(8L, 500)));
        when(queryMapper.sumPaidQuantityBySku(any(), any())).thenReturn(List.of(new SkuSalesRow(7L, 30)));

        ReplenishViews.PreviewView view = service.preview(30, 15, null, true);

        assertEquals(1, view.rows().size());
        assertEquals(7L, view.rows().get(0).skuId());
        assertEquals(15, view.rows().get(0).coverDays());
    }

    @Test
    void previewReturnsEmptyWhenNoEnabledRule() {
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        when(queryMapper.countLowStockWithoutRule(10)).thenReturn(3);

        ReplenishViews.PreviewView view = service.preview(null, null, null, null);

        assertEquals(0, view.rows().size());
        assertEquals(0, view.suggestCount());
        assertEquals(30, view.salesDays());
        verify(queryMapper, never()).selectSkuRows(any(), any());
    }

    @Test
    void previewSkipsNoRuleCountWhenThresholdDisabled() {
        ReplenishService noThreshold =
                new ReplenishService(ruleMapper, orderMapper, itemMapper, queryMapper,
                        new CsvCodec(), receiptService, supplierService, -1);
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of());

        ReplenishViews.PreviewView view = noThreshold.preview(null, null, null, null);

        assertEquals(0, view.noRuleLowCount());
        verify(queryMapper, never()).countLowStockWithoutRule(anyIntValue());
    }

    // ---------- 生成补货单 ----------

    @Test
    void createOrderRejectsEmptySelection() {
        BizException ex = assertThrows(BizException.class,
                () -> service.createOrder(new ReplenishRequests.OrderCreate(List.of(), null, null, null), "admin"));
        assertEquals("请至少选择一个 SKU", ex.getMessage());
    }

    @Test
    void createOrderRejectsTooManySkus() {
        List<Long> ids = java.util.stream.LongStream.rangeClosed(1, 201).boxed().toList();
        BizException ex = assertThrows(BizException.class,
                () -> service.createOrder(new ReplenishRequests.OrderCreate(ids, null, null, null), "admin"));
        assertTrue(ex.getMessage().contains("一次最多选择 200 个"));
    }

    @Test
    void createOrderSkipsUnknownNoRuleBusyAndEnoughStock() {
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(sku(7L, 0), sku(8L, 0), sku(9L, 0)));
        when(ruleMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(rule(1L, 7L), rule(2L, 8L), rule(3L, 9L)));
        when(queryMapper.sumPaidQuantityBySku(any(), any())).thenReturn(List.of());
        ReplenishOrder pending = new ReplenishOrder();
        pending.setId(100L);
        pending.setStatus(0);
        when(orderMapper.selectList(any(Wrapper.class))).thenReturn(List.of(pending));
        ReplenishOrderItem pendingItem = new ReplenishOrderItem();
        pendingItem.setSkuId(8L);
        when(itemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(pendingItem));

        ReplenishViews.CreateResult result = service.createOrder(
                new ReplenishRequests.OrderCreate(List.of(7L, 8L, 404L, 9L), 30, null, null), "admin");

        // 7 无销量但有安全库存 → 进单；8 已有待下单；404 不存在；9 也进单
        assertEquals(2, result.created());
        assertEquals(10, result.totalQty());
        assertEquals(2, result.skipped().size());
        assertEquals(8L, result.skipped().get(0).skuId());
        assertEquals("已有待下单的补货单", result.skipped().get(0).reason());
        assertEquals(404L, result.skipped().get(1).skuId());
        assertEquals("SKU 不存在或已停用", result.skipped().get(1).reason());
        verify(orderMapper).insert(any(ReplenishOrder.class));
        verify(itemMapper, times(2)).insert(any(ReplenishOrderItem.class));
    }

    @Test
    void createOrderSkipsSkuWithoutRuleAndWithEnoughStock() {
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(sku(7L, 900), sku(8L, 0)));
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(1L, 7L)));
        when(queryMapper.sumPaidQuantityBySku(any(), any())).thenReturn(List.of());

        ReplenishViews.CreateResult result = service.createOrder(
                new ReplenishRequests.OrderCreate(List.of(7L, 8L), 30, null, null), "admin");

        assertNull(result.orderId());
        assertNull(result.replenishNo());
        assertEquals(0, result.created());
        assertEquals("库存充足，无需补货", result.skipped().get(0).reason());
        assertEquals("未配置补货参数", result.skipped().get(1).reason());
        verify(orderMapper, never()).insert(any(ReplenishOrder.class));
    }

    @Test
    void createOrderWritesOrderHeaderAndItems() {
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(sku(7L, 0)));
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(1L, 7L)));
        when(queryMapper.sumPaidQuantityBySku(any(), any())).thenReturn(List.of(new SkuSalesRow(7L, 30)));
        when(orderMapper.selectList(any(Wrapper.class))).thenReturn(List.of());

        ReplenishViews.CreateResult result = service.createOrder(
                new ReplenishRequests.OrderCreate(List.of(7L, 7L), 30, null, "急"), "admin");

        assertEquals(1, result.created());
        assertEquals(20, result.totalQty());
        ArgumentCaptor<ReplenishOrder> orderCaptor = ArgumentCaptor.forClass(ReplenishOrder.class);
        verify(orderMapper).insert(orderCaptor.capture());
        ReplenishOrder order = orderCaptor.getValue();
        assertTrue(order.getReplenishNo().startsWith("RP" + LocalDate.now().format(
                java.time.format.DateTimeFormatter.BASIC_ISO_DATE)));
        assertEquals(16, order.getReplenishNo().length());
        assertEquals(0, order.getStatus());
        assertEquals(30, order.getSalesDays());
        assertEquals("admin", order.getCreatedBy());
        assertEquals("急", order.getRemark());
        ArgumentCaptor<ReplenishOrderItem> itemCaptor = ArgumentCaptor.forClass(ReplenishOrderItem.class);
        verify(itemMapper).insert(itemCaptor.capture());
        ReplenishOrderItem item = itemCaptor.getValue();
        assertEquals(7L, item.getSkuId());
        assertEquals("SKU-7", item.getSkuNo());
        assertEquals(0, item.getAvailableStock().intValue());
        assertEquals(new BigDecimal("1.00"), item.getDailySales());
        assertEquals(20, item.getSuggestQty().intValue());
    }

    @Test
    void createOrderRejectsInvalidSalesDays() {
        assertThrows(BizException.class,
                () -> service.createOrder(new ReplenishRequests.OrderCreate(List.of(7L), 0, null, null), "admin"));
        assertThrows(BizException.class,
                () -> service.createOrder(new ReplenishRequests.OrderCreate(List.of(7L), 91, null, null), "admin"));
    }

    @Test
    void createOrderSplitsBySupplierAndKeepsTopLevelForSingleOrder() {
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(
                sku(7L, 0, 1L), sku(8L, 0, 2L), sku(9L, 0, null)));
        when(ruleMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(rule(1L, 7L), rule(2L, 8L), rule(3L, 9L)));
        when(queryMapper.sumPaidQuantityBySku(any(), any())).thenReturn(List.of());
        when(orderMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        when(supplierService.byIds(any())).thenReturn(Map.of(
                1L, supplier(1L, "华东数码供应链", 1),
                2L, supplier(2L, "深圳优选电子", 1)));

        ReplenishViews.CreateResult result = service.createOrder(
                new ReplenishRequests.OrderCreate(List.of(9L, 8L, 7L), 30, null, null), "admin");

        // 三家（含未指定）→ 三张单，顺序 = supplier_id 升序、未指定排最后
        assertEquals(3, result.created());
        assertEquals(3, result.orderCount());
        assertEquals(3, result.orders().size());
        assertNull(result.orderId());
        assertNull(result.replenishNo());
        assertTrue(result.splitHint().contains("3 张补货单"));
        assertTrue(result.splitHint().contains("未指定供应商"));
        assertEquals(java.util.Arrays.asList(1L, 2L, null), result.orders().stream()
                .map(ReplenishViews.CreatedOrder::supplierId).toList());
        assertEquals("华东数码供应链", result.orders().get(0).supplierName());
        assertNull(result.orders().get(2).supplierName());
        assertEquals(15, result.totalQty());
        verify(orderMapper, times(3)).insert(any(ReplenishOrder.class));
        verify(itemMapper, times(3)).insert(any(ReplenishOrderItem.class));
    }

    @Test
    void createOrderReturnsTopLevelFieldsWhenSingleSupplier() {
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(sku(7L, 0, 5L), sku(8L, 0, 5L)));
        when(ruleMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(rule(1L, 7L), rule(2L, 8L)));
        when(queryMapper.sumPaidQuantityBySku(any(), any())).thenReturn(List.of());
        when(orderMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        when(supplierService.byIds(any())).thenReturn(Map.of(5L, supplier(5L, "云栖自营仓", 1)));

        ReplenishViews.CreateResult result = service.createOrder(
                new ReplenishRequests.OrderCreate(List.of(7L, 8L), 30, null, null), "admin");

        assertEquals(1, result.orderCount());
        assertNotNull(result.orderId());
        assertNotNull(result.replenishNo());
        assertNull(result.splitHint());
        assertEquals(5L, result.orders().get(0).supplierId());
        assertEquals(2, result.orders().get(0).itemCount());
        verify(orderMapper).insert(any(ReplenishOrder.class));
    }

    @Test
    void createOrderSnapshotsSupplierNameOnHeader() {
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(sku(7L, 0, 3L)));
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(1L, 7L)));
        when(queryMapper.sumPaidQuantityBySku(any(), any())).thenReturn(List.of());
        when(orderMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        when(supplierService.byIds(any())).thenReturn(Map.of(3L, supplier(3L, "云栖自营仓", 1)));

        service.createOrder(new ReplenishRequests.OrderCreate(List.of(7L), 30, null, null), "admin");

        ArgumentCaptor<ReplenishOrder> captor = ArgumentCaptor.forClass(ReplenishOrder.class);
        verify(orderMapper).insert(captor.capture());
        assertEquals(3L, captor.getValue().getSupplierId());
        assertEquals("云栖自营仓", captor.getValue().getSupplierName());
    }

    @Test
    void previewMarksInactiveSupplierWithoutBlocking() {
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(sku(7L, 0, 2L), sku(8L, 0, 1L)));
        when(ruleMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(rule(1L, 7L), rule(2L, 8L)));
        when(queryMapper.sumPaidQuantityBySku(any(), any())).thenReturn(List.of());
        when(queryMapper.countLowStockWithoutRule(10)).thenReturn(0);
        when(supplierService.byIds(any())).thenReturn(Map.of(
                1L, supplier(1L, "华东数码供应链", 1),
                2L, supplier(2L, "深圳优选电子", 0)));

        ReplenishViews.PreviewView view = service.preview(30, 15, null, null);

        ReplenishViews.PreviewRow stopped = view.rows().stream()
                .filter(row -> row.skuId().equals(7L)).findFirst().orElseThrow();
        ReplenishViews.PreviewRow active = view.rows().stream()
                .filter(row -> row.skuId().equals(8L)).findFirst().orElseThrow();
        assertEquals("深圳优选电子", stopped.supplierName());
        assertTrue(stopped.supplierInactive());
        assertEquals("华东数码供应链", active.supplierName());
        assertFalse(active.supplierInactive());
        assertEquals(2, view.suggestCount());
    }

    // ---------- 采购金额（M61） ----------

    @Test
    void previewComputesAmountsAndCountsMissingCost() {
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(1L, 7L), rule(2L, 8L)));
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(
                sku(7L, 0, null, new BigDecimal("88.50")),
                sku(8L, 0, null, null)));
        when(queryMapper.sumPaidQuantityBySku(any(), any())).thenReturn(List.of());

        ReplenishViews.PreviewView view = service.preview(30, 15, null, false);

        // 两行建议量都是 5（安全库存兜底）：7 有价 442.50，8 缺价
        ReplenishViews.PreviewRow priced = view.rows().stream().filter(r -> r.skuId() == 7L).findFirst().orElseThrow();
        ReplenishViews.PreviewRow missing = view.rows().stream().filter(r -> r.skuId() == 8L).findFirst().orElseThrow();
        assertEquals(new BigDecimal("88.50"), priced.costPrice());
        assertEquals(new BigDecimal("442.50"), priced.amount());
        assertNull(missing.costPrice());
        assertNull(missing.amount());
        assertEquals(1, view.missingCostCount());
        // 有一行缺价 → 合计不给部分和
        assertNull(view.totalAmount());
    }

    @Test
    void previewSumsTotalAmountWhenAllRowsPriced() {
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(1L, 7L), rule(2L, 8L)));
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(
                sku(7L, 0, null, new BigDecimal("88.50")),
                sku(8L, 0, null, new BigDecimal("10.00"))));
        when(queryMapper.sumPaidQuantityBySku(any(), any())).thenReturn(List.of());

        ReplenishViews.PreviewView view = service.preview(30, 15, null, false);

        assertEquals(0, view.missingCostCount());
        assertEquals(new BigDecimal("492.50"), view.totalAmount());
    }

    @Test
    void createOrderSnapshotsCostPriceAndTotalAmount() {
        when(queryMapper.selectSkuRows(isNull(), any()))
                .thenReturn(List.of(sku(7L, 0, null, new BigDecimal("88.50"))));
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(1L, 7L)));
        when(queryMapper.sumPaidQuantityBySku(any(), any())).thenReturn(List.of());

        service.createOrder(new ReplenishRequests.OrderCreate(List.of(7L), 30, null, null), "admin");

        ArgumentCaptor<ReplenishOrderItem> itemCaptor = ArgumentCaptor.forClass(ReplenishOrderItem.class);
        verify(itemMapper).insert(itemCaptor.capture());
        assertEquals(new BigDecimal("88.50"), itemCaptor.getValue().getCostPrice());
        assertEquals(5, itemCaptor.getValue().getSuggestQty());
        ArgumentCaptor<ReplenishOrder> orderCaptor = ArgumentCaptor.forClass(ReplenishOrder.class);
        verify(orderMapper).insert(orderCaptor.capture());
        assertEquals(new BigDecimal("442.50"), orderCaptor.getValue().getTotalAmount());
    }

    @Test
    void createOrderLeavesTotalAmountNullWhenAnyCostMissing() {
        when(queryMapper.selectSkuRows(isNull(), any())).thenReturn(List.of(
                sku(7L, 0, null, new BigDecimal("88.50")),
                sku(8L, 0, null, null)));
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(1L, 7L), rule(2L, 8L)));
        when(queryMapper.sumPaidQuantityBySku(any(), any())).thenReturn(List.of());

        service.createOrder(new ReplenishRequests.OrderCreate(List.of(7L, 8L), 30, null, null), "admin");

        ArgumentCaptor<ReplenishOrder> captor = ArgumentCaptor.forClass(ReplenishOrder.class);
        verify(orderMapper).insert(captor.capture());
        // 一行缺价 → 单头金额为 null（不把缺的那行当 0）
        assertNull(captor.getValue().getTotalAmount());
    }

    @Test
    void ordersAttachesMissingCostCountPerOrder() {
        ReplenishOrder order = new ReplenishOrder();
        order.setId(11L);
        order.setReplenishNo("RP20261226000011");
        order.setItemCount(3);
        order.setTotalQty(30);
        order.setStatus(1);
        order.setTotalAmount(new BigDecimal("100.00"));
        Page<ReplenishOrder> page = new Page<>(1, 10);
        page.setRecords(List.of(order));
        page.setTotal(1);
        when(orderMapper.selectPage(any(), any())).thenReturn(page);
        when(itemMapper.countMissingCost(any())).thenReturn(List.of(new MissingCostRow(11L, 2)));

        PageResult<ReplenishViews.OrderView> result = service.orders(null, null, null, 1, 10);

        assertEquals(2, result.getRecords().get(0).missingCostCount());
        assertEquals(new BigDecimal("100.00"), result.getRecords().get(0).totalAmount());
    }

    // ---------- 状态流转 ----------

    @Test
    void markOrderedRejectsNonPendingOrder() {
        ReplenishOrder order = order(5L, 1);
        when(orderMapper.selectById(5L)).thenReturn(order);
        BizException ex = assertThrows(BizException.class, () -> service.markOrdered(5L, null, null, "admin"));
        assertTrue(ex.getMessage().contains("只有待下单的补货单可以标记已下单"));
    }

    @Test
    void markOrderedReportsConcurrentChange() {
        when(orderMapper.selectById(5L)).thenReturn(order(5L, 0));
        when(orderMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);
        BizException ex = assertThrows(BizException.class, () -> service.markOrdered(5L, null, null, "admin"));
        assertTrue(ex.getMessage().contains("状态已被其他操作改变"));
    }

    @Test
    void markOrderedUpdatesStatusAndOperator() {
        ReplenishOrder pending = order(5L, 0);
        ReplenishOrder done = order(5L, 1);
        when(orderMapper.selectById(5L)).thenReturn(pending, done);
        when(orderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

        ReplenishViews.OrderView view = service.markOrdered(5L, "已下采购单", null, "admin");

        assertEquals(1, view.status());
        assertEquals("已下单", view.statusLabel());
    }

    @Test
    void cancelRejectsNonPendingOrder() {
        when(orderMapper.selectById(5L)).thenReturn(order(5L, 2));
        BizException ex = assertThrows(BizException.class, () -> service.cancel(5L, null));
        assertTrue(ex.getMessage().contains("只有待下单的补货单可以取消"));
    }

    @Test
    void cancelMarksCancelled() {
        when(orderMapper.selectById(5L)).thenReturn(order(5L, 0), order(5L, 2));
        when(orderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

        ReplenishViews.OrderView view = service.cancel(5L, null);

        assertEquals("已取消", view.statusLabel());
    }

    @Test
    void orderDetailRejectsMissingOrder() {
        when(orderMapper.selectById(404L)).thenReturn(null);
        assertThrows(BizException.class, () -> service.orderDetail(404L));
    }

    @Test
    void ordersRejectsReversedRange() {
        BizException ex = assertThrows(BizException.class,
                () -> service.orders(null, LocalDate.of(2026, 12, 25), LocalDate.of(2026, 12, 24), 1, 10));
        assertEquals("开始日期不能晚于结束日期", ex.getMessage());
    }

    @Test
    void ordersMapsRecords() {
        Page<ReplenishOrder> page = new Page<>(1, 10);
        page.setRecords(List.of(order(5L, 0)));
        page.setTotal(1);
        when(orderMapper.selectPage(any(), any(Wrapper.class))).thenReturn(page);

        PageResult<ReplenishViews.OrderView> result = service.orders(0, null, null, 1, 10);

        assertEquals(1L, result.getTotal().longValue());
        assertEquals("待下单", result.getRecords().get(0).statusLabel());
    }

    // ---------- 导出 ----------

    @Test
    void exportCsvWritesHeaderAndRows() {
        when(orderMapper.selectById(5L)).thenReturn(order(5L, 0));
        ReplenishOrderItem item = new ReplenishOrderItem();
        item.setSkuId(7L);
        item.setSkuNo("SKU-7");
        item.setSkuName("规格7");
        item.setSpuName("商品7");
        item.setAvailableStock(2);
        item.setDailySales(new BigDecimal("1.20"));
        item.setCoverDays(15);
        item.setSafetyStock(5);
        item.setMinOrderQty(6);
        item.setSuggestQty(18);
        when(itemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(item));

        String csv = new String(service.exportCsv(5L), StandardCharsets.UTF_8);

        assertTrue(csv.startsWith(CsvCodec.BOM + "replenishNo,skuNo,skuName,spuName,availableStock,"
                + "dailySales,coverDays,safetyStock,minOrderQty,suggestQty"));
        assertTrue(csv.contains("RP-TEST-5,SKU-7,规格7,商品7,2,1.20,15,5,6,18"));
        assertEquals(2, csv.lines().count());
    }

    @Test
    void exportCsvKeepsBlankForNullFields() {
        when(orderMapper.selectById(5L)).thenReturn(order(5L, 0));
        ReplenishOrderItem item = new ReplenishOrderItem();
        item.setSkuId(7L);
        when(itemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(item));

        String csv = new String(service.exportCsv(5L), StandardCharsets.UTF_8);

        // 缺字段留空、数值字段兜底 0，不出现 "null"
        assertFalse(csv.contains("null"));
        assertTrue(csv.contains("RP-TEST-5,,,,0,0.00,0,0,0,0"));
        assertEquals(2, csv.lines().count());
    }

    // ---------- 夹具 ----------

    private static ReplenishSkuRow sku(Long skuId, int stock) {
        return sku(skuId, stock, null);
    }

    private static ReplenishSkuRow sku(Long skuId, int stock, Long supplierId) {
        return sku(skuId, stock, supplierId, null);
    }

    private static ReplenishSkuRow sku(Long skuId, int stock, Long supplierId, BigDecimal costPrice) {
        return new ReplenishSkuRow(skuId, 100L + skuId, "SKU-" + skuId, "规格" + skuId,
                "商品" + skuId, stock, 0, 1, supplierId, costPrice);
    }

    private static Supplier supplier(Long id, String name, int status) {
        Supplier supplier = new Supplier();
        supplier.setId(id);
        supplier.setCode("SUP" + String.format("%04d", id));
        supplier.setName(name);
        supplier.setStatus(status);
        supplier.setTenantId(0L);
        return supplier;
    }

    private static ReplenishRule rule(Long id, Long skuId) {
        ReplenishRule rule = new ReplenishRule();
        rule.setId(id);
        rule.setSkuId(skuId);
        rule.setSafetyStock(5);
        rule.setCoverDays(15);
        rule.setMinOrderQty(1);
        rule.setEnabled(1);
        return rule;
    }

    private static ReplenishOrder order(Long id, int status) {
        ReplenishOrder order = new ReplenishOrder();
        order.setId(id);
        order.setReplenishNo("RP-TEST-" + id);
        order.setItemCount(1);
        order.setTotalQty(6);
        order.setStatus(status);
        order.setSalesDays(30);
        order.setCreatedBy("admin");
        order.setCreatedAt(LocalDateTime.of(2026, 12, 25, 10, 0));
        return order;
    }

    private static int anyIntValue() {
        return org.mockito.ArgumentMatchers.anyInt();
    }
}
