package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.RefundReasonRequest;
import com.yichen.mall.trade.entity.RefundReason;
import com.yichen.mall.trade.mapper.RefundReasonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 售后原因字典单测（M28）：买家侧按类型过滤、管理端增改启停、申请时的编码校验与名称快照。
 *
 * <p>重点锁定三条口径：只出启用且适用的项、code 唯一且归一化为大写、
 * 申请时用字典当前名称落快照（改名不回刷历史）。
 */
class RefundReasonServiceTest {

    private RefundReasonMapper mapper;
    private RefundReasonService service;

    @BeforeEach
    void setUp() {
        mapper = mock(RefundReasonMapper.class);
        service = new RefundReasonService(mapper);
    }

    // ---------- 买家侧 ----------

    @Test
    void mallListOnlyReturnsEnabledReasonsFitForType() {
        when(mapper.selectList(any())).thenReturn(List.of(
                reason(1L, "NO_LONGER_NEEDED", "不想要了", RefundReason.SCOPE_ALL, 10),
                reason(2L, "OUT_OF_STOCK", "缺货 / 迟迟未发货", RefundReason.SCOPE_ONLY_REFUND, 40),
                reason(3L, "QUALITY_ISSUE", "质量问题", RefundReason.SCOPE_RETURN_REFUND
                        | RefundReason.SCOPE_EXCHANGE, 50)));

        List<Map<String, Object>> onlyRefund = service.mallList(1);
        assertEquals(2, onlyRefund.size());
        assertEquals("NO_LONGER_NEEDED", onlyRefund.get(0).get("code"));
        assertEquals("OUT_OF_STOCK", onlyRefund.get(1).get("code"));

        List<Map<String, Object>> exchange = service.mallList(3);
        assertEquals(2, exchange.size());
        assertEquals("QUALITY_ISSUE", exchange.get(1).get("code"));
        assertTrue(!exchange.stream().anyMatch(row -> "OUT_OF_STOCK".equals(row.get("code"))));
    }

    @Test
    void mallListFallsBackToOnlyRefundWhenTypeInvalid() {
        when(mapper.selectList(any())).thenReturn(List.of(
                reason(1L, "NO_LONGER_NEEDED", "不想要了", RefundReason.SCOPE_ALL, 10),
                reason(2L, "SIZE_NOT_FIT", "尺寸不合适", RefundReason.SCOPE_RETURN_REFUND, 80)));

        assertEquals(1, service.mallList(9).size());
        assertEquals(1, service.mallList(null).size());
    }

    @Test
    void adminListFiltersByEnabledAndType() {
        when(mapper.selectList(any())).thenReturn(List.of(
                reason(1L, "NO_LONGER_NEEDED", "不想要了", RefundReason.SCOPE_ALL, 10),
                reason(2L, "QUALITY_ISSUE", "质量问题", RefundReason.SCOPE_RETURN_REFUND, 50)));

        List<Map<String, Object>> rows = service.adminList(null, 1);
        assertEquals(1, rows.size());
        assertEquals(List.of("仅退款", "退货退款", "换货"), rows.get(0).get("scopeLabels"));
        assertEquals(2, service.adminList(null, null).size());
    }

    // ---------- 管理端写 ----------

    @Test
    void createNormalizesCodeAndDefaultsSortNo() {
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.insert(any(RefundReason.class))).thenAnswer(inv -> {
            RefundReason saved = inv.getArgument(0);
            saved.setId(9L);
            return 1;
        });
        when(mapper.selectById(9L)).thenAnswer(inv -> reason(9L, "PACKAGE_BROKEN", "包装破损",
                RefundReason.SCOPE_ALL, 999));

        Map<String, Object> created = service.create(request(" package_broken ", "包装破损", 7, null));

        assertEquals("PACKAGE_BROKEN", created.get("code"));
        assertEquals(999, created.get("sortNo"));
        verify(mapper).insert(any(RefundReason.class));
    }

    @Test
    void createRejectsDuplicateCode() {
        when(mapper.selectCount(any())).thenReturn(1L);

        BizException error = assertThrows(BizException.class,
                () -> service.create(request("OTHER", "其他原因", 7, 999)));
        assertEquals("原因编码已存在", error.getMessage());
        verify(mapper, never()).insert(any(RefundReason.class));
    }

    @Test
    void updateRejectsMissingReason() {
        when(mapper.selectById(404L)).thenReturn(null);

        BizException error = assertThrows(BizException.class,
                () -> service.update(404L, request("OTHER", "其他原因", 7, 999)));
        assertEquals("售后原因不存在，请刷新后重试", error.getMessage());
    }

    @Test
    void updateKeepsSortWhenNotProvided() {
        RefundReason existing = reason(3L, "OTHER", "其他原因", RefundReason.SCOPE_ALL, 500);
        when(mapper.selectById(3L)).thenReturn(existing);
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.updateById(any(RefundReason.class))).thenReturn(1);

        Map<String, Object> updated = service.update(3L, request("OTHER", "其他 / 未说明", 7, null));

        assertEquals("其他 / 未说明", updated.get("name"));
        assertEquals(500, updated.get("sortNo"));
    }

    @Test
    void updateStatusClampsUnexpectedValueToDisabled() {
        RefundReason existing = reason(3L, "OTHER", "其他原因", RefundReason.SCOPE_ALL, 500);
        when(mapper.selectById(3L)).thenReturn(existing);
        when(mapper.updateById(any(RefundReason.class))).thenReturn(1);

        service.updateStatus(3L, 5);

        assertEquals(RefundReason.DISABLED, existing.getEnabled());
    }

    // ---------- 申请时解析 ----------

    @Test
    void resolveForApplyReturnsCurrentDictionaryName() {
        when(mapper.selectOne(any())).thenReturn(
                reason(2L, "SIZE_NOT_FIT", "尺寸 / 规格不合适", RefundReason.SCOPE_ALL, 80));

        String[] resolved = service.resolveForApply(3, " size_not_fit ", null);

        assertEquals("SIZE_NOT_FIT", resolved[0]);
        assertEquals("尺寸 / 规格不合适", resolved[1]);
    }

    @Test
    void resolveForApplyRejectsUnknownDisabledAndNotApplicable() {
        when(mapper.selectOne(any())).thenReturn(null);
        assertEquals("售后原因不存在，请刷新后重试",
                assertThrows(BizException.class,
                        () -> service.resolveForApply(1, "NOPE", null)).getMessage());

        RefundReason disabled = reason(3L, "OTHER", "其他原因", RefundReason.SCOPE_ALL, 999);
        disabled.setEnabled(RefundReason.DISABLED);
        when(mapper.selectOne(any())).thenReturn(disabled);
        assertEquals("该售后原因已停用，请重新选择",
                assertThrows(BizException.class,
                        () -> service.resolveForApply(1, "OTHER", null)).getMessage());

        RefundReason onlyRefund = reason(4L, "OUT_OF_STOCK", "缺货", RefundReason.SCOPE_ONLY_REFUND, 40);
        when(mapper.selectOne(any())).thenReturn(onlyRefund);
        assertEquals("该售后原因不适用于当前售后类型",
                assertThrows(BizException.class,
                        () -> service.resolveForApply(2, "OUT_OF_STOCK", null)).getMessage());
    }

    @Test
    void resolveForApplyKeepsFreeTextForLegacyCallers() {
        String[] legacy = service.resolveForApply(1, null, " 不想要了 ");

        assertNull(legacy[0]);
        assertEquals("不想要了", legacy[1]);
        assertEquals("请选择退款原因",
                assertThrows(BizException.class,
                        () -> service.resolveForApply(1, "  ", "  ")).getMessage());
    }

    @Test
    void scopeLabelsFollowBitmask() {
        assertEquals(List.of("仅退款"), RefundReasonService.scopeLabels(1));
        assertEquals(List.of("退货退款", "换货"), RefundReasonService.scopeLabels(6));
        assertEquals(List.of("仅退款", "退货退款", "换货"), RefundReasonService.scopeLabels(7));
        assertTrue(RefundReasonService.scopeLabels(0).isEmpty());
    }

    // ---------- 工具 ----------

    private RefundReason reason(Long id, String code, String name, int scope, int sortNo) {
        RefundReason reason = new RefundReason();
        reason.setId(id);
        reason.setTenantId(0L);
        reason.setCode(code);
        reason.setName(name);
        reason.setTypeScope(scope);
        reason.setSortNo(sortNo);
        reason.setEnabled(RefundReason.ENABLED);
        return reason;
    }

    private RefundReasonRequest request(String code, String name, int scope, Integer sortNo) {
        RefundReasonRequest request = new RefundReasonRequest();
        request.setCode(code);
        request.setName(name);
        request.setTypeScope(scope);
        request.setSortNo(sortNo);
        return request;
    }
}
