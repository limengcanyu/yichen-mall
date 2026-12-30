package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.service.SkuStockService;
import com.yichen.mall.replenish.dto.ReplenishRequests;
import com.yichen.mall.replenish.dto.ReplenishViews;
import com.yichen.mall.replenish.entity.ReplenishOrder;
import com.yichen.mall.replenish.entity.ReplenishOrderItem;
import com.yichen.mall.replenish.entity.ReplenishReceipt;
import com.yichen.mall.replenish.entity.ReplenishReceiptItem;
import com.yichen.mall.replenish.entity.ReplenishRule;
import com.yichen.mall.replenish.mapper.PayableQueryMapper;
import com.yichen.mall.replenish.mapper.SupplierBriefRow;
import com.yichen.mall.replenish.mapper.ReplenishOrderItemMapper;
import com.yichen.mall.replenish.mapper.ReplenishOrderMapper;
import com.yichen.mall.replenish.mapper.ReplenishReceiptItemMapper;
import com.yichen.mall.replenish.mapper.ReplenishReceiptMapper;
import com.yichen.mall.replenish.mapper.ReplenishRuleMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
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
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 采购到货回填（M56）：状态门禁、超收拒绝、并发抢流转、部分到货 / 全部到齐的状态与件数、
 * 到货单与明细快照、库存入库调用、到货记录分组与空值兜底。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReplenishReceiptServiceTest {

    private static final long ORDER_ID = 1L;
    private static final long ITEM_ID = 11L;
    private static final long SKU_ID = 1001L;
    private static final String REPLENISH_NO = "RP20261225000001";

    @Mock
    private ReplenishOrderMapper orderMapper;

    @Mock
    private ReplenishOrderItemMapper itemMapper;

    @Mock
    private ReplenishReceiptMapper receiptMapper;

    @Mock
    private ReplenishReceiptItemMapper receiptItemMapper;

    @Mock
    private ReplenishRuleMapper ruleMapper;

    @Mock
    private SkuMapper skuMapper;

    @Mock
    private SkuStockService skuStockService;

    @Mock
    private PayableQueryMapper payableQueryMapper;

    private ReplenishReceiptService service;

    /** LambdaUpdateWrapper 需要实体元数据缓存；纯单测无 Spring 容器，手动初始化。 */
    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ReplenishOrder.class);
        TableInfoHelper.initTableInfo(assistant, ReplenishOrderItem.class);
        TableInfoHelper.initTableInfo(assistant, ReplenishReceipt.class);
        TableInfoHelper.initTableInfo(assistant, ReplenishReceiptItem.class);
    }

    @BeforeEach
    void setUp() {
        service = new ReplenishReceiptService(orderMapper, itemMapper, receiptMapper, receiptItemMapper,
                ruleMapper, skuMapper, skuStockService, payableQueryMapper);
        when(receiptMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(receiptMapper.insert(any(ReplenishReceipt.class))).thenAnswer(inv -> {
            inv.<ReplenishReceipt>getArgument(0).setId(9L);
            return 1;
        });
        when(receiptItemMapper.insert(any(ReplenishReceiptItem.class))).thenReturn(1);
        when(itemMapper.addArrived(anyLong(), anyInt(), anyInt(), anyInt())).thenReturn(1);
        when(orderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(skuMapper.selectById(SKU_ID)).thenReturn(sku());
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
    }

    // ---------- 状态门禁 ----------

    @Test
    void receiveRejectsMissingOrder() {
        when(orderMapper.selectById(404L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class,
                () -> service.receive(404L, create(1), "admin"));

        assertEquals("补货单不存在：404", ex.getMessage());
    }

    @Test
    void receiveRejectsPendingOrder() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(0, 0));

        BizException ex = assertThrows(BizException.class,
                () -> service.receive(ORDER_ID, create(1), "admin"));

        assertTrue(ex.getMessage().contains("只有「已下单」「部分到货」"));
        assertTrue(ex.getMessage().contains("待下单"));
        verify(receiptMapper, never()).insert(any(ReplenishReceipt.class));
    }

    @Test
    void receiveRejectsCancelledOrder() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(2, 0));
        assertThrows(BizException.class, () -> service.receive(ORDER_ID, create(1), "admin"));
    }

    @Test
    void receiveRejectsFinishedOrder() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(4, 10));
        BizException ex = assertThrows(BizException.class,
                () -> service.receive(ORDER_ID, create(1), "admin"));
        assertTrue(ex.getMessage().contains("已到货"));
    }

    @Test
    void receiveRejectsNullRequest() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0));
        BizException ex = assertThrows(BizException.class, () -> service.receive(ORDER_ID, null, "admin"));
        assertEquals("请至少填写一行到货", ex.getMessage());
    }

    // ---------- 逐行校验 ----------

    @Test
    void receiveRejectsEmptyLines() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0));

        BizException ex = assertThrows(BizException.class,
                () -> service.receive(ORDER_ID, new ReplenishRequests.ReceiptCreate(List.of(), null), "admin"));

        assertEquals("请至少填写一行到货", ex.getMessage());
    }

    @Test
    void receiveRejectsDuplicateOrderItem() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0));
        ReplenishRequests.ReceiptCreate request = new ReplenishRequests.ReceiptCreate(
                List.of(new ReplenishRequests.ReceiptItem(ITEM_ID, 2, null, null, null),
                        new ReplenishRequests.ReceiptItem(ITEM_ID, 3, null, null, null)), null);

        BizException ex = assertThrows(BizException.class, () -> service.receive(ORDER_ID, request, "admin"));

        assertTrue(ex.getMessage().contains("不能重复登记"));
    }

    @Test
    void receiveRejectsForeignOrderItem() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0));
        when(itemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(item(ITEM_ID, 10, 0)));

        BizException ex = assertThrows(BizException.class,
                () -> service.receive(ORDER_ID, create(1, 99L), "admin"));

        assertTrue(ex.getMessage().contains("不属于该补货单"));
    }

    @Test
    void receiveRejectsOverReceive() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 8));
        when(itemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(item(ITEM_ID, 10, 8)));

        BizException ex = assertThrows(BizException.class,
                () -> service.receive(ORDER_ID, create(3), "admin"));

        assertEquals("「SP000111-0010」 剩余可到 2 件，本次填了 3 件", ex.getMessage());
        verify(itemMapper, never()).addArrived(anyLong(), anyInt(), anyInt(), anyInt());
    }

    @Test
    void receiveRejectsDeletedSku() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0));
        when(itemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(item(ITEM_ID, 10, 0)));
        when(skuMapper.selectById(SKU_ID)).thenReturn(null);

        BizException ex = assertThrows(BizException.class,
                () -> service.receive(ORDER_ID, create(2), "admin"));

        assertTrue(ex.getMessage().contains("已删除"));
        verify(skuStockService, never()).receive(anyLong(), anyInt(), any(), any(), any());
    }

    @Test
    void receiveRejectsTooLongRemark() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0));

        BizException ex = assertThrows(BizException.class,
                () -> service.receive(ORDER_ID, new ReplenishRequests.ReceiptCreate(
                        List.of(new ReplenishRequests.ReceiptItem(ITEM_ID, 1, null, null, null)), "备".repeat(201)), "admin"));

        assertEquals("备注最多 200 字", ex.getMessage());
    }

    // ---------- 正常路径 ----------

    @Test
    void receivePartialKeepsPartialStatusAndSkipsReceivedAt() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0), order(3, 6));
        when(itemMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(item(ITEM_ID, 10, 0)))
                .thenReturn(List.of(item(ITEM_ID, 10, 6)))
                .thenReturn(List.of(item(ITEM_ID, 10, 6)));

        ReplenishViews.ReceiveResult result = service.receive(ORDER_ID, create(6), "admin");

        assertEquals(3, result.order().status());
        assertEquals("部分到货", result.order().statusLabel());
        assertEquals(6, result.arrivedQty());
        assertEquals(6, result.items().get(0).arrivedQty());
        assertEquals(4, result.items().get(0).remainQty());
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(orderMapper).update(isNull(), captor.capture());
        String sqlSet = ((LambdaUpdateWrapper<ReplenishOrder>) captor.getValue()).getSqlSet();
        assertTrue(sqlSet.contains("arrived_qty"));
        assertFalse(sqlSet.contains("received_at"));
    }

    @Test
    void receiveAllArrivedMarksReceivedAndWritesReceivedAt() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(3, 4), order(4, 10));
        when(itemMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(item(ITEM_ID, 10, 4)))
                .thenReturn(List.of(item(ITEM_ID, 10, 10)))
                .thenReturn(List.of(item(ITEM_ID, 10, 10)));

        ReplenishViews.ReceiveResult result = service.receive(ORDER_ID, create(6), "admin");

        assertEquals(4, result.order().status());
        assertEquals("已到货", result.order().statusLabel());
        assertEquals(0, result.items().get(0).remainQty());
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(orderMapper).update(isNull(), captor.capture());
        String sqlSet = ((LambdaUpdateWrapper<ReplenishOrder>) captor.getValue()).getSqlSet();
        assertTrue(sqlSet.contains("received_at = IFNULL(received_at, NOW())"));
    }

    @Test
    void receiveWritesReceiptWithSnapshotFields() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0), order(3, 2));
        when(itemMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(item(ITEM_ID, 10, 0)))
                .thenReturn(List.of(item(ITEM_ID, 10, 2)))
                .thenReturn(List.of(item(ITEM_ID, 10, 2)));

        ReplenishViews.ReceiveResult result = service.receive(ORDER_ID,
                new ReplenishRequests.ReceiptCreate(
                        List.of(new ReplenishRequests.ReceiptItem(ITEM_ID, 2, null, null, null)), "  首批到货  "), "buyer01");

        assertEquals(9L, result.receiptId());
        assertEquals("RR" + java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
                + "000001", result.receiptNo());

        ArgumentCaptor<ReplenishReceipt> receiptCaptor = ArgumentCaptor.forClass(ReplenishReceipt.class);
        verify(receiptMapper).insert(receiptCaptor.capture());
        ReplenishReceipt receipt = receiptCaptor.getValue();
        assertEquals(ORDER_ID, receipt.getOrderId());
        assertEquals(REPLENISH_NO, receipt.getReplenishNo());
        assertEquals(2, receipt.getArrivedQty());
        assertEquals("首批到货", receipt.getRemark());
        assertEquals("buyer01", receipt.getCreatedBy());

        ArgumentCaptor<ReplenishReceiptItem> itemCaptor = ArgumentCaptor.forClass(ReplenishReceiptItem.class);
        verify(receiptItemMapper).insert(itemCaptor.capture());
        ReplenishReceiptItem saved = itemCaptor.getValue();
        assertEquals(9L, saved.getReceiptId());
        assertEquals(ITEM_ID, saved.getOrderItemId());
        assertEquals(SKU_ID, saved.getSkuId());
        assertEquals("SP000111-0010", saved.getSkuNo());
        assertEquals("红色 L", saved.getSkuName());
        assertEquals(2, saved.getArrivedQty());
    }

    @Test
    void receiveSnapshotsSupplierPaymentDays() {
        ReplenishOrder order = order(1, 0);
        order.setSupplierId(5L);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order, order(3, 2));
        when(itemMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(item(ITEM_ID, 10, 0)))
                .thenReturn(List.of(item(ITEM_ID, 10, 2)))
                .thenReturn(List.of(item(ITEM_ID, 10, 2)));
        // 账期 0 = 现结：快照必须原样落 0（不能当成「没设置」回落 30）
        when(payableQueryMapper.selectSupplierBrief(5L))
                .thenReturn(new SupplierBriefRow(5L, "华东数码供应链", 0, 0));

        service.receive(ORDER_ID, create(2), "admin");

        ArgumentCaptor<ReplenishReceipt> captor = ArgumentCaptor.forClass(ReplenishReceipt.class);
        verify(receiptMapper).insert(captor.capture());
        assertEquals(0, captor.getValue().getPaymentDays());
    }

    @Test
    void receiveLeavesPaymentDaysNullWithoutSupplier() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0), order(3, 2));
        when(itemMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(item(ITEM_ID, 10, 0)))
                .thenReturn(List.of(item(ITEM_ID, 10, 2)))
                .thenReturn(List.of(item(ITEM_ID, 10, 2)));

        service.receive(ORDER_ID, create(2), "admin");

        ArgumentCaptor<ReplenishReceipt> captor = ArgumentCaptor.forClass(ReplenishReceipt.class);
        verify(receiptMapper).insert(captor.capture());
        assertNull(captor.getValue().getPaymentDays());
        verify(payableQueryMapper, never()).selectSupplierBrief(anyLong());
    }

    @Test
    void receiveCallsSkuStockServiceForEachLine() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0), order(3, 5));
        ReplenishOrderItem first = item(ITEM_ID, 10, 0);
        ReplenishOrderItem second = new ReplenishOrderItem();
        second.setId(12L);
        second.setOrderId(ORDER_ID);
        second.setSkuId(1002L);
        second.setSkuNo("SP000111-0011");
        second.setSkuName("蓝色 M");
        second.setSuggestQty(100);
        second.setArrivedQty(0);
        when(itemMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(first, second))
                .thenReturn(List.of(first, second))
                .thenReturn(List.of(first, second));
        when(skuMapper.selectById(1002L)).thenReturn(sku());

        service.receive(ORDER_ID, new ReplenishRequests.ReceiptCreate(List.of(
                new ReplenishRequests.ReceiptItem(ITEM_ID, 2, null, null, null),
                new ReplenishRequests.ReceiptItem(12L, 3, null, null, null)), null), "admin");

        ArgumentCaptor<String> receiptNo = ArgumentCaptor.forClass(String.class);
        verify(skuStockService, times(2)).receive(anyLong(), anyInt(), eq(REPLENISH_NO), eq("admin"),
                receiptNo.capture());
        assertEquals(2, receiptNo.getAllValues().size());
        verify(skuStockService).receive(1002L, 3, REPLENISH_NO, "admin", receiptNo.getValue());
    }

    @Test
    void receiveFailsWhenArrivalTakenByConcurrentRequest() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0));
        when(itemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(item(ITEM_ID, 10, 0)));
        when(itemMapper.addArrived(ITEM_ID, 2, 2, 0)).thenReturn(0);
        when(itemMapper.selectById(ITEM_ID)).thenReturn(item(ITEM_ID, 10, 9));

        BizException ex = assertThrows(BizException.class,
                () -> service.receive(ORDER_ID, create(2), "admin"));

        assertTrue(ex.getMessage().contains("剩余可到 1 件"));
        assertTrue(ex.getMessage().contains("请刷新后重试"));
        verify(receiptMapper, never()).insert(any(ReplenishReceipt.class));
        verify(skuStockService, never()).receive(anyLong(), anyInt(), any(), any(), any());
    }

    @Test
    void receiveFailsWhenOrderStatusChangedConcurrently() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0));
        when(itemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(item(ITEM_ID, 10, 0)));
        when(orderMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);

        BizException ex = assertThrows(BizException.class,
                () -> service.receive(ORDER_ID, create(2), "admin"));

        assertTrue(ex.getMessage().contains("状态已被其他操作改变"));
    }

    // ---------- 到货金额（M61） ----------

    @Test
    void receiveComputesReceivedAmountFromQualifiedAndConceded() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0), order(4, 10));
        ReplenishOrderItem priced = item(ITEM_ID, 10, 0);
        priced.setCostPrice(new BigDecimal("88.50"));
        when(itemMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(priced))
                .thenReturn(List.of(priced))
                .thenReturn(List.of(priced));
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(1)));

        ReplenishViews.ReceiveResult result = service.receive(ORDER_ID, createInspect(10, 6, 2, 2), "admin");

        // 入库金额只算合格 + 让步（8 × 88.50），拒收的 2 件单独成拒收金额
        assertEquals(new BigDecimal("708.00"), result.receivedAmount());
        // 明细行同时带快照价与建议金额（10 × 88.50）
        assertEquals(new BigDecimal("88.50"), result.items().get(0).costPrice());
        assertEquals(new BigDecimal("885.00"), result.items().get(0).amount());
    }

    @Test
    void receiveLeavesAmountNullWhenCostMissing() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0), order(3, 2));
        when(itemMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(item(ITEM_ID, 10, 0)))
                .thenReturn(List.of(item(ITEM_ID, 10, 2)))
                .thenReturn(List.of(item(ITEM_ID, 10, 2)));

        ReplenishViews.ReceiveResult result = service.receive(ORDER_ID, create(2), "admin");

        // 未维护成本价 → 金额为空（不是 0），件数照常
        assertNull(result.receivedAmount());
        assertEquals(2, result.receivedQty());
    }

    // ---------- 到货记录 ----------

    @Test
    void receiptsOfReturnsEmptyForNullOrderId() {
        assertTrue(service.receiptsOf(null).isEmpty());
    }

    @Test
    void receiptsOfReturnsEmptyWhenNoReceipts() {
        when(receiptMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        assertTrue(service.receiptsOf(ORDER_ID).isEmpty());
        verify(receiptItemMapper, never()).selectList(any(Wrapper.class));
    }

    @Test
    void receiptsOfGroupsItemsByReceipt() {
        ReplenishReceipt first = receipt(21L, "RR20261225000002", 3);
        ReplenishReceipt second = receipt(20L, "RR20261225000001", 2);
        when(receiptMapper.selectList(any(Wrapper.class))).thenReturn(List.of(first, second));
        when(receiptItemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(
                receiptItem(22L, 21L, ITEM_ID, 3),
                receiptItem(21L, 20L, ITEM_ID, 2)));

        List<ReplenishViews.ReceiptView> receipts = service.receiptsOf(ORDER_ID);

        assertEquals(2, receipts.size());
        assertEquals("RR20261225000002", receipts.get(0).receiptNo());
        assertEquals(3, receipts.get(0).items().get(0).arrivedQty());
        assertEquals(2, receipts.get(1).items().get(0).arrivedQty());
    }

    // ---------- 状态文案 ----------

    @Test
    void labelOfCoversAllStatuses() {
        assertEquals("待下单", ReplenishViews.OrderView.labelOf(0));
        assertEquals("已下单", ReplenishViews.OrderView.labelOf(1));
        assertEquals("已取消", ReplenishViews.OrderView.labelOf(2));
        assertEquals("部分到货", ReplenishViews.OrderView.labelOf(3));
        assertEquals("已到货", ReplenishViews.OrderView.labelOf(4));
        assertEquals("未知", ReplenishViews.OrderView.labelOf(9));
        assertEquals("", ReplenishViews.OrderView.labelOf(null));
    }

    @Test
    void orderViewExposesArrivalProgress() {
        ReplenishOrder order = order(3, 6);
        order.setTotalQty(10);

        ReplenishViews.OrderView view = ReplenishViews.OrderView.of(order);

        assertEquals(6, view.arrivedQty());
        assertEquals(4, view.remainQty());
        assertNull(view.receivedAt());
    }

    // ---------- M58 检验拆数 ----------

    @Test
    void receiveRejectsInspectNumbersWhenRuleIsFree() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0));
        when(itemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(item(ITEM_ID, 10, 0)));
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(0)));

        BizException ex = assertThrows(BizException.class,
                () -> service.receive(ORDER_ID, createInspect(2, 2, 0, 0), "admin"));

        assertTrue(ex.getMessage().contains("未开启到货质检"));
        verify(receiptMapper, never()).insert(any(ReplenishReceipt.class));
        verify(skuStockService, never()).receive(anyLong(), anyInt(), any(), any(), any());
    }

    @Test
    void receiveTreatsAllArrivedAsQualifiedWithoutRule() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0), order(3, 2));
        when(itemMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(item(ITEM_ID, 10, 0)))
                .thenReturn(List.of(item(ITEM_ID, 10, 2)))
                .thenReturn(List.of(item(ITEM_ID, 10, 2)));

        service.receive(ORDER_ID, create(2), "admin");

        ArgumentCaptor<ReplenishReceiptItem> captor = ArgumentCaptor.forClass(ReplenishReceiptItem.class);
        verify(receiptItemMapper).insert(captor.capture());
        assertEquals(2, captor.getValue().getQualifiedQty());
        assertEquals(0, captor.getValue().getConcededQty());
        assertEquals(0, captor.getValue().getRejectedQty());
        verify(itemMapper).addArrived(ITEM_ID, 2, 2, 0);
        verify(skuStockService).receive(eq(SKU_ID), eq(2), eq(REPLENISH_NO), eq("admin"), any());
    }

    @Test
    void receiveRejectsMissingInspectSplitWhenRequired() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0));
        when(itemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(item(ITEM_ID, 10, 0)));
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(1)));

        BizException ex = assertThrows(BizException.class,
                () -> service.receive(ORDER_ID, create(2), "admin"));

        assertTrue(ex.getMessage().contains("需要到货质检"));
    }

    @Test
    void receiveRejectsInspectSumMismatch() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0));
        when(itemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(item(ITEM_ID, 10, 0)));
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(1)));

        BizException ex = assertThrows(BizException.class,
                () -> service.receive(ORDER_ID, createInspect(4, 3, 0, 0), "admin"));

        assertTrue(ex.getMessage().contains("合格 + 让步 + 拒收需等于本次到货 4 件"));
        assertTrue(ex.getMessage().contains("当前合计 3 件"));
    }

    @Test
    void receiveRejectsNegativeInspectQty() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0));
        when(itemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(item(ITEM_ID, 10, 0)));
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(1)));

        BizException ex = assertThrows(BizException.class,
                () -> service.receive(ORDER_ID, createInspect(2, -1, 1, 2), "admin"));

        assertTrue(ex.getMessage().contains("不能为负数"));
    }

    @Test
    void receiveCountsConcededAsReceived() {
        ReplenishOrderItem arrivedRow = item(ITEM_ID, 10, 10);
        arrivedRow.setReceivedQty(10);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0), order(4, 10));
        when(itemMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(item(ITEM_ID, 10, 0)))
                .thenReturn(List.of(arrivedRow))
                .thenReturn(List.of(arrivedRow));
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(1)));

        ReplenishViews.ReceiveResult result = service.receive(ORDER_ID, createInspect(10, 8, 2, 0), "admin");

        assertEquals(10, result.arrivedQty());
        assertEquals(10, result.receivedQty());
        assertEquals(0, result.rejectedQty());
        verify(itemMapper).addArrived(ITEM_ID, 10, 10, 0);
        verify(skuStockService).receive(eq(SKU_ID), eq(10), eq(REPLENISH_NO), eq("admin"), any());
        assertEquals(4, result.order().status());
    }

    @Test
    void receiveStocksOnlyReceivedOnPartialReject() {
        ReplenishOrderItem arrivedRow = item(ITEM_ID, 10, 10);
        arrivedRow.setReceivedQty(6);
        arrivedRow.setRejectedQty(4);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0), order(4, 10));
        when(itemMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(item(ITEM_ID, 10, 0)))
                .thenReturn(List.of(arrivedRow))
                .thenReturn(List.of(arrivedRow));
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(1)));

        ReplenishViews.ReceiveResult result = service.receive(ORDER_ID, createInspect(10, 6, 0, 4), "admin");

        verify(itemMapper).addArrived(ITEM_ID, 10, 6, 4);
        verify(skuStockService).receive(eq(SKU_ID), eq(6), eq(REPLENISH_NO), eq("admin"), any());
        assertEquals(6, result.receivedQty());
        assertEquals(4, result.rejectedQty());
        assertEquals(4, result.items().get(0).rejectedQty());
        assertEquals(6, result.items().get(0).receivedQty());
    }

    @Test
    void receiveAllRejectedSkipsStockButStillClosesOrder() {
        ReplenishOrderItem arrivedRow = item(ITEM_ID, 10, 10);
        arrivedRow.setReceivedQty(0);
        arrivedRow.setRejectedQty(10);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0), order(4, 10));
        when(itemMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(item(ITEM_ID, 10, 0)))
                .thenReturn(List.of(arrivedRow))
                .thenReturn(List.of(arrivedRow));
        when(ruleMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rule(1)));

        ReplenishViews.ReceiveResult result = service.receive(ORDER_ID, createInspect(10, 0, 0, 10), "admin");

        verify(skuStockService, never()).receive(anyLong(), anyInt(), any(), any(), any());
        assertEquals(4, result.order().status());
        assertEquals(0, result.receivedQty());
        assertEquals(10, result.rejectedQty());
        ArgumentCaptor<ReplenishReceipt> receiptCaptor = ArgumentCaptor.forClass(ReplenishReceipt.class);
        verify(receiptMapper).insert(receiptCaptor.capture());
        assertEquals(10, receiptCaptor.getValue().getArrivedQty());
    }

    @Test
    void receiveAccumulatesHeadReceivedAndRejected() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, 0), order(3, 5));
        when(itemMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(item(ITEM_ID, 10, 0)))
                .thenReturn(List.of(item(ITEM_ID, 10, 5)))
                .thenReturn(List.of(item(ITEM_ID, 10, 5)));

        service.receive(ORDER_ID, create(5), "admin");

        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(orderMapper).update(isNull(), captor.capture());
        String sqlSet = ((LambdaUpdateWrapper<ReplenishOrder>) captor.getValue()).getSqlSet();
        assertTrue(sqlSet.contains("received_qty"));
        assertTrue(sqlSet.contains("rejected_qty"));
    }

    @Test
    void receiptItemViewComputesConclusion() {
        assertEquals(1, ReplenishViews.ReceiptItemView.conclusionOf(10, 0, 0));
        assertEquals(2, ReplenishViews.ReceiptItemView.conclusionOf(8, 2, 0));
        assertEquals(3, ReplenishViews.ReceiptItemView.conclusionOf(6, 0, 4));
        assertEquals(4, ReplenishViews.ReceiptItemView.conclusionOf(0, 0, 5));

        ReplenishReceiptItem item = receiptItem(21L, 20L, ITEM_ID, 10);
        item.setQualifiedQty(6);
        item.setConcededQty(0);
        item.setRejectedQty(4);
        ReplenishViews.ReceiptItemView view = ReplenishViews.ReceiptItemView.of(item);
        assertEquals(3, view.conclusion());
        assertEquals("部分拒收", view.conclusionLabel());
        assertEquals("全合格", ReplenishViews.ReceiptItemView.conclusionLabelOf(1));
        assertEquals("含让步", ReplenishViews.ReceiptItemView.conclusionLabelOf(2));
        assertEquals("全拒收", ReplenishViews.ReceiptItemView.conclusionLabelOf(4));
        assertEquals("未知", ReplenishViews.ReceiptItemView.conclusionLabelOf(9));
        assertEquals("", ReplenishViews.ReceiptItemView.conclusionLabelOf(null));
    }

    @Test
    void orderViewExposesReceivedAndRejected() {
        ReplenishOrder order = order(4, 10);
        order.setTotalQty(10);
        order.setReceivedQty(9);
        order.setRejectedQty(1);

        ReplenishViews.OrderView view = ReplenishViews.OrderView.of(order);

        assertEquals(10, view.arrivedQty());
        assertEquals(9, view.receivedQty());
        assertEquals(1, view.rejectedQty());
        assertEquals(0, view.remainQty());
    }

    // ---------- helpers ----------

    private static ReplenishRule rule(int inspectRequired) {
        ReplenishRule rule = new ReplenishRule();
        rule.setSkuId(SKU_ID);
        rule.setInspectRequired(inspectRequired);
        return rule;
    }

    private static ReplenishRequests.ReceiptCreate createInspect(int arrived, int qualified,
                                                                 int conceded, int rejected) {
        return new ReplenishRequests.ReceiptCreate(List.of(new ReplenishRequests.ReceiptItem(
                ITEM_ID, arrived, qualified, conceded, rejected)), null);
    }

    private static ReplenishRequests.ReceiptCreate create(int qty) {
        return create(qty, ITEM_ID);
    }

    private static ReplenishRequests.ReceiptCreate create(int qty, long orderItemId) {
        return new ReplenishRequests.ReceiptCreate(
                List.of(new ReplenishRequests.ReceiptItem(orderItemId, qty, null, null, null)), null);
    }

    private static ReplenishOrder order(int status, int arrivedQty) {
        ReplenishOrder order = new ReplenishOrder();
        order.setId(ORDER_ID);
        order.setReplenishNo(REPLENISH_NO);
        order.setItemCount(1);
        order.setTotalQty(10);
        order.setStatus(status);
        order.setArrivedQty(arrivedQty);
        return order;
    }

    private static ReplenishOrderItem item(long id, int suggestQty, int arrivedQty) {
        ReplenishOrderItem item = new ReplenishOrderItem();
        item.setId(id);
        item.setOrderId(ORDER_ID);
        item.setSkuId(SKU_ID);
        item.setSkuNo("SP000111-0010");
        item.setSkuName("红色 L");
        item.setSpuName("易宸卫衣");
        item.setSuggestQty(suggestQty);
        item.setArrivedQty(arrivedQty);
        return item;
    }

    private static ReplenishReceipt receipt(long id, String receiptNo, int arrivedQty) {
        ReplenishReceipt receipt = new ReplenishReceipt();
        receipt.setId(id);
        receipt.setReceiptNo(receiptNo);
        receipt.setOrderId(ORDER_ID);
        receipt.setReplenishNo(REPLENISH_NO);
        receipt.setArrivedQty(arrivedQty);
        return receipt;
    }

    private static ReplenishReceiptItem receiptItem(long id, long receiptId, long orderItemId, int qty) {
        ReplenishReceiptItem item = new ReplenishReceiptItem();
        item.setId(id);
        item.setReceiptId(receiptId);
        item.setOrderItemId(orderItemId);
        item.setSkuId(SKU_ID);
        item.setSkuNo("SP000111-0010");
        item.setSkuName("红色 L");
        item.setArrivedQty(qty);
        return item;
    }

    private static Sku sku() {
        Sku sku = new Sku();
        sku.setId(SKU_ID);
        sku.setStock(40);
        sku.setLockedStock(5);
        return sku;
    }
}
