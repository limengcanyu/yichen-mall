package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.replenish.dto.PurchaseReturnRequests;
import com.yichen.mall.replenish.dto.PurchaseReturnViews;
import com.yichen.mall.replenish.entity.PurchaseReturn;
import com.yichen.mall.replenish.entity.PurchaseReturnItem;
import com.yichen.mall.replenish.entity.ReplenishOrder;
import com.yichen.mall.replenish.entity.ReplenishReceipt;
import com.yichen.mall.replenish.entity.ReplenishReceiptItem;
import com.yichen.mall.replenish.mapper.PurchaseReturnItemMapper;
import com.yichen.mall.replenish.mapper.PurchaseReturnMapper;
import com.yichen.mall.replenish.mapper.ReplenishOrderMapper;
import com.yichen.mall.replenish.mapper.ReplenishReceiptItemMapper;
import com.yichen.mall.replenish.mapper.ReplenishReceiptMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 采购退货（M59）：额度上限、行归属、去重与边界、建单落库、并发抢额度失败、
 * 确认与取消的状态门禁与幂等、可退清单只出正额度、列表日期倒挂。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PurchaseReturnServiceTest {

    private static final long ORDER_ID = 1L;
    private static final long RECEIPT_ID = 9L;
    private static final long RECEIPT_ITEM_ID = 31L;
    private static final long OTHER_RECEIPT_ID = 90L;
    private static final String REPLENISH_NO = "RP20261225000001";

    @Mock
    private PurchaseReturnMapper returnMapper;

    @Mock
    private PurchaseReturnItemMapper returnItemMapper;

    @Mock
    private ReplenishOrderMapper orderMapper;

    @Mock
    private ReplenishReceiptMapper receiptMapper;

    @Mock
    private ReplenishReceiptItemMapper receiptItemMapper;

    private PurchaseReturnService service;

    /** LambdaQueryWrapper / LambdaUpdateWrapper 需要实体元数据缓存；纯单测无 Spring 容器，手动初始化。 */
    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, PurchaseReturn.class);
        TableInfoHelper.initTableInfo(assistant, PurchaseReturnItem.class);
        TableInfoHelper.initTableInfo(assistant, ReplenishOrder.class);
        TableInfoHelper.initTableInfo(assistant, ReplenishReceipt.class);
        TableInfoHelper.initTableInfo(assistant, ReplenishReceiptItem.class);
    }

    @BeforeEach
    void setUp() {
        service = new PurchaseReturnService(returnMapper, returnItemMapper, orderMapper,
                receiptMapper, receiptItemMapper);
        when(returnMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(returnMapper.insert(any(PurchaseReturn.class))).thenAnswer(inv -> {
            inv.<PurchaseReturn>getArgument(0).setId(5L);
            return 1;
        });
        when(returnItemMapper.insert(any(PurchaseReturnItem.class))).thenReturn(1);
        when(returnItemMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        when(receiptItemMapper.addReturned(anyLong(), anyInt())).thenReturn(1);
        when(receiptItemMapper.releaseReturned(anyLong(), anyInt())).thenReturn(1);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order());
        when(receiptMapper.selectList(any(Wrapper.class))).thenReturn(List.of(receipt(RECEIPT_ID)));
    }

    // ---------- 建单：边界与归属 ----------

    @Test
    void createRejectsMissingOrder() {
        when(orderMapper.selectById(404L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class,
                () -> service.create(create(404L, List.of(line(RECEIPT_ITEM_ID, 1))), "admin"));

        assertEquals("补货单不存在：404", ex.getMessage());
    }

    @Test
    void createRejectsBlankReason() {
        BizException ex = assertThrows(BizException.class,
                () -> service.create(new PurchaseReturnRequests.Create(ORDER_ID, "  ", null,
                        List.of(line(RECEIPT_ITEM_ID, 1))), "admin"));

        assertEquals("退货原因必填", ex.getMessage());
    }

    @Test
    void createRejectsLongReason() {
        BizException ex = assertThrows(BizException.class,
                () -> service.create(new PurchaseReturnRequests.Create(ORDER_ID, "原".repeat(101), null,
                        List.of(line(RECEIPT_ITEM_ID, 1))), "admin"));

        assertEquals("退货原因最多 100 字", ex.getMessage());
    }

    @Test
    void createRejectsLongRemark() {
        BizException ex = assertThrows(BizException.class,
                () -> service.create(new PurchaseReturnRequests.Create(ORDER_ID, "外观划痕", "备".repeat(256),
                        List.of(line(RECEIPT_ITEM_ID, 1))), "admin"));

        assertEquals("备注最多 255 字", ex.getMessage());
    }

    @Test
    void createRejectsEmptyLines() {
        BizException ex = assertThrows(BizException.class,
                () -> service.create(new PurchaseReturnRequests.Create(ORDER_ID, "外观划痕", null, List.of()),
                        "admin"));

        assertEquals("至少要退一行", ex.getMessage());
    }

    @Test
    void createRejectsTooManyLines() {
        List<PurchaseReturnRequests.Item> items = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            items.add(line(1000L + i, 1));
        }
        BizException ex = assertThrows(BizException.class,
                () -> service.create(new PurchaseReturnRequests.Create(ORDER_ID, "外观划痕", null, items), "admin"));

        assertEquals("一张单最多 50 行", ex.getMessage());
    }

    @Test
    void createRejectsDuplicateLine() {
        BizException ex = assertThrows(BizException.class,
                () -> service.create(create(ORDER_ID, List.of(line(RECEIPT_ITEM_ID, 1),
                        line(RECEIPT_ITEM_ID, 2))), "admin"));

        assertTrue(ex.getMessage().contains("同一到货行只能填一次"));
        verify(receiptItemMapper, never()).addReturned(anyLong(), anyInt());
    }

    @Test
    void createRejectsZeroQty() {
        BizException ex = assertThrows(BizException.class,
                () -> service.create(create(ORDER_ID, List.of(line(RECEIPT_ITEM_ID, 0))), "admin"));

        assertEquals("退货件数至少 1 件", ex.getMessage());
    }

    @Test
    void createRejectsQtyOverReturnable() {
        when(receiptItemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(row(3, 1)));

        BizException ex = assertThrows(BizException.class,
                () -> service.create(create(ORDER_ID, List.of(line(RECEIPT_ITEM_ID, 5))), "admin"));

        assertTrue(ex.getMessage().contains("可退 2 件"));
        assertTrue(ex.getMessage().contains("本次填了 5 件"));
        verify(receiptItemMapper, never()).addReturned(anyLong(), anyInt());
    }

    @Test
    void createRejectsReceiptItemOfOtherOrder() {
        when(receiptItemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(row(3, 0)));
        when(receiptMapper.selectList(any(Wrapper.class))).thenReturn(List.of(receiptOf(OTHER_RECEIPT_ID, 77L)));

        BizException ex = assertThrows(BizException.class,
                () -> service.create(create(ORDER_ID, List.of(line(RECEIPT_ITEM_ID, 1))), "admin"));

        assertTrue(ex.getMessage().contains("不属于补货单"));
        verify(returnMapper, never()).insert(any(PurchaseReturn.class));
    }

    @Test
    void createRejectsUnknownReceiptItem() {
        when(receiptItemMapper.selectList(any(Wrapper.class))).thenReturn(List.of());

        BizException ex = assertThrows(BizException.class,
                () -> service.create(create(ORDER_ID, List.of(line(RECEIPT_ITEM_ID, 1))), "admin"));

        assertEquals("到货行不存在：" + RECEIPT_ITEM_ID, ex.getMessage());
    }

    // ---------- 建单：成功与并发 ----------

    @Test
    void createWritesHeaderAndItems() {
        when(receiptItemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(row(3, 0)));

        PurchaseReturnViews.CreateResult result = service.create(
                create(ORDER_ID, List.of(line(RECEIPT_ITEM_ID, 2))), "admin");

        assertEquals(5L, result.id());
        assertEquals("PT" + LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
                + "000001", result.returnNo());
        assertEquals(2, result.totalQty());
        assertEquals(PurchaseReturn.STATUS_PENDING, result.status());
        assertEquals("待退货", result.statusLabel());
        verify(receiptItemMapper, times(1)).addReturned(RECEIPT_ITEM_ID, 2);
        verify(returnItemMapper, times(1)).insert(any(PurchaseReturnItem.class));
    }

    @Test
    void createFailsWhenQuotaRaceLost() {
        when(receiptItemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(row(3, 0)));
        when(receiptItemMapper.addReturned(anyLong(), anyInt())).thenReturn(0);
        when(receiptItemMapper.selectById(RECEIPT_ITEM_ID)).thenReturn(row(3, 3));

        BizException ex = assertThrows(BizException.class,
                () -> service.create(create(ORDER_ID, List.of(line(RECEIPT_ITEM_ID, 1))), "admin"));

        assertTrue(ex.getMessage().contains("可退 0 件"));
        assertTrue(ex.getMessage().contains("建单失败"));
        verify(returnMapper, never()).insert(any(PurchaseReturn.class));
    }

    // ---------- 确认与取消 ----------

    @Test
    void confirmMovesPendingToFinished() {
        when(returnMapper.selectById(5L)).thenReturn(entity(5L, PurchaseReturn.STATUS_PENDING),
                entity(5L, PurchaseReturn.STATUS_FINISHED));
        when(returnMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

        PurchaseReturnViews.ReturnView view = service.confirm(5L, "admin");

        assertEquals(PurchaseReturn.STATUS_FINISHED, view.status());
        assertEquals("已退货", view.statusLabel());
    }

    @Test
    void confirmIsIdempotentWhenAlreadyFinished() {
        when(returnMapper.selectById(5L)).thenReturn(entity(5L, PurchaseReturn.STATUS_FINISHED));
        when(returnMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);

        PurchaseReturnViews.ReturnView view = service.confirm(5L, "admin");

        assertEquals(PurchaseReturn.STATUS_FINISHED, view.status());
    }

    @Test
    void confirmRejectsCanceled() {
        when(returnMapper.selectById(5L)).thenReturn(entity(5L, PurchaseReturn.STATUS_CANCELED));
        when(returnMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> service.confirm(5L, "admin"));

        assertTrue(ex.getMessage().contains("只有「待退货」的退货单可以确认"));
        assertTrue(ex.getMessage().contains("已取消"));
    }

    @Test
    void cancelReleasesQuota() {
        PurchaseReturnItem item = new PurchaseReturnItem();
        item.setId(1L);
        item.setReturnId(5L);
        item.setReceiptItemId(RECEIPT_ITEM_ID);
        item.setReturnQty(2);
        item.setSkuNo("SP000100-1000");
        when(returnMapper.selectById(5L)).thenReturn(entity(5L, PurchaseReturn.STATUS_PENDING),
                entity(5L, PurchaseReturn.STATUS_CANCELED));
        when(returnMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(returnItemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(item));

        PurchaseReturnViews.ReturnView view = service.cancel(5L, "admin");

        assertEquals(PurchaseReturn.STATUS_CANCELED, view.status());
        assertEquals("已取消", view.statusLabel());
        verify(receiptItemMapper, times(1)).releaseReturned(RECEIPT_ITEM_ID, 2);
    }

    @Test
    void cancelFailsWhenQuotaAlreadyChanged() {
        PurchaseReturnItem item = new PurchaseReturnItem();
        item.setReturnId(5L);
        item.setReceiptItemId(RECEIPT_ITEM_ID);
        item.setReturnQty(2);
        item.setSkuNo("SP000100-1000");
        when(returnMapper.selectById(5L)).thenReturn(entity(5L, PurchaseReturn.STATUS_PENDING));
        when(returnMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(returnItemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(item));
        when(receiptItemMapper.releaseReturned(anyLong(), anyInt())).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> service.cancel(5L, "admin"));

        assertTrue(ex.getMessage().contains("取消失败"));
    }

    @Test
    void cancelRejectsFinished() {
        when(returnMapper.selectById(5L)).thenReturn(entity(5L, PurchaseReturn.STATUS_FINISHED));
        when(returnMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> service.cancel(5L, "admin"));

        assertTrue(ex.getMessage().contains("只有「待退货」的退货单可以取消"));
        verify(receiptItemMapper, never()).releaseReturned(anyLong(), anyInt());
    }

    @Test
    void confirmRejectsMissingReturn() {
        when(returnMapper.selectById(404L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.confirm(404L, "admin"));

        assertEquals("退货单不存在：404", ex.getMessage());
    }

    // ---------- 可退清单与列表 ----------

    @Test
    void returnableOnlyPositiveRows() {
        ReplenishReceiptItem exhausted = row(2, 2);
        exhausted.setId(32L);
        ReplenishReceiptItem partial = row(3, 1);
        when(receiptMapper.selectList(any(Wrapper.class))).thenReturn(List.of(receipt(RECEIPT_ID)));
        when(receiptItemMapper.selectList(any(Wrapper.class))).thenReturn(List.of(exhausted, partial));

        List<PurchaseReturnViews.ReturnableRow> rows = service.returnable(ORDER_ID);

        assertEquals(1, rows.size());
        assertEquals(RECEIPT_ITEM_ID, rows.get(0).receiptItemId());
        assertEquals(3, rows.get(0).rejectedQty());
        assertEquals(1, rows.get(0).returnedQty());
        assertEquals(2, rows.get(0).returnableQty());
        assertEquals("RR20261225000001", rows.get(0).receiptNo());
    }

    @Test
    void returnableEmptyWithoutReceipts() {
        when(receiptMapper.selectList(any(Wrapper.class))).thenReturn(List.of());

        assertTrue(service.returnable(ORDER_ID).isEmpty());
    }

    @Test
    void listRejectsReversedRange() {
        BizException ex = assertThrows(BizException.class,
                () -> service.list(null, null, null, null,
                        LocalDate.of(2026, 12, 25), LocalDate.of(2026, 12, 24), 1, 10));

        assertEquals("开始日期不能晚于结束日期", ex.getMessage());
    }

    @Test
    void listRejectsLongKeyword() {
        BizException ex = assertThrows(BizException.class,
                () -> service.list(null, null, null, "K".repeat(33), null, null, 1, 10));

        assertEquals("关键词最多 32 字", ex.getMessage());
    }

    // ---------- 夹具 ----------

    private static PurchaseReturnRequests.Create create(long orderId, List<PurchaseReturnRequests.Item> items) {
        return new PurchaseReturnRequests.Create(orderId, "外观划痕，退回供应商", "备注", items);
    }

    private static PurchaseReturnRequests.Item line(long receiptItemId, int qty) {
        return new PurchaseReturnRequests.Item(receiptItemId, qty);
    }

    private static ReplenishOrder order() {
        ReplenishOrder order = new ReplenishOrder();
        order.setId(ORDER_ID);
        order.setReplenishNo(REPLENISH_NO);
        order.setStatus(4);
        order.setSupplierId(1L);
        order.setSupplierName("华东数码供应链");
        return order;
    }

    private static ReplenishReceipt receipt(long id) {
        return receiptOf(id, ORDER_ID);
    }

    private static ReplenishReceipt receiptOf(long id, long orderId) {
        ReplenishReceipt receipt = new ReplenishReceipt();
        receipt.setId(id);
        receipt.setReceiptNo("RR20261225000001");
        receipt.setOrderId(orderId);
        receipt.setReplenishNo(REPLENISH_NO);
        receipt.setCreatedAt(LocalDateTime.of(2026, 12, 25, 10, 0));
        return receipt;
    }

    private static ReplenishReceiptItem row(int rejected, int returned) {
        ReplenishReceiptItem row = new ReplenishReceiptItem();
        row.setId(RECEIPT_ITEM_ID);
        row.setReceiptId(RECEIPT_ID);
        row.setOrderItemId(7L);
        row.setSkuId(1000L);
        row.setSkuNo("SP000100-1000");
        row.setSkuName("曜石黑 8GB+256GB");
        row.setArrivedQty(rejected);
        row.setQualifiedQty(0);
        row.setConcededQty(0);
        row.setRejectedQty(rejected);
        row.setReturnedQty(returned);
        return row;
    }

    private static PurchaseReturn entity(long id, int status) {
        PurchaseReturn entity = new PurchaseReturn();
        entity.setId(id);
        entity.setReturnNo("PT20261225000001");
        entity.setOrderId(ORDER_ID);
        entity.setReplenishNo(REPLENISH_NO);
        entity.setStatus(status);
        entity.setTotalQty(2);
        entity.setReason("外观划痕");
        entity.setCreatedAt(LocalDateTime.of(2026, 12, 25, 10, 0));
        return entity;
    }
}
