package com.yichen.mall.replenish.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.replenish.mapper.AccountCloseItemMapper;
import com.yichen.mall.replenish.mapper.LockHitRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * 结账锁定判定（M75）：锁到日不锁到时刻、空参数直接放行、命中给统一文案、
 * 反结账后（查不到）立即可记。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AccountLockGuardTest {

    private static final long ACCOUNT_ID = 7L;
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);

    @Mock
    private AccountCloseItemMapper itemMapper;

    private AccountLockGuard guard;

    @BeforeEach
    void setUp() {
        guard = new AccountLockGuard(itemMapper);
    }

    @Test
    void lockedOnReturnsNullWhenAccountOrDateMissing() {
        assertNull(guard.lockedOn(null, DAY));
        assertNull(guard.lockedOn(ACCOUNT_ID, null));
    }

    @Test
    void lockedOnPassesThroughHit() {
        when(itemMapper.selectLockHit(ACCOUNT_ID, DAY))
                .thenReturn(new LockHitRow("JS20261229000001", DAY, DAY));
        assertEquals("JS20261229000001", guard.lockedOn(ACCOUNT_ID, DAY).closeNo());
    }

    @Test
    void requireOpenThrowsWithAccountNameDateAndCloseNo() {
        when(itemMapper.selectLockHit(ACCOUNT_ID, DAY))
                .thenReturn(new LockHitRow("JS20261229000001", DAY.minusDays(2), DAY));
        BizException e = assertThrows(BizException.class,
                () -> guard.requireOpen(ACCOUNT_ID, "招商银行基本户", DAY));
        assertTrue(e.getMessage().contains("账户「招商银行基本户」"));
        assertTrue(e.getMessage().contains("在 2026-12-20 已结账"));
        assertTrue(e.getMessage().contains("结账单 JS20261229000001"));
        assertTrue(e.getMessage().contains("请先反结账或改记到未结账日期"));
    }

    @Test
    void requireOpenPassesWhenNoHit() {
        when(itemMapper.selectLockHit(ACCOUNT_ID, DAY)).thenReturn(null);
        guard.requireOpen(ACCOUNT_ID, "招商银行基本户", DAY);
    }

    @Test
    void requireOpenPassesWhenDateNull() {
        guard.requireOpen(ACCOUNT_ID, "招商银行基本户", null);
    }
}
