package com.yichen.mall.replenish.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.replenish.mapper.AccountCloseItemMapper;
import com.yichen.mall.replenish.mapper.LockHitRow;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * 结账锁定判定（M75）：<b>唯一入口</b>，四个手工记账服务（付款 / 费用 / 转账 / 撤销）都调它。
 *
 * <p>四条口径：
 * <ol>
 *   <li><b>锁到日、不锁到时刻</b>：业务日期（付款日 / 费用日 / 转账日）落在已结账区间内即拒；</li>
 *   <li><b>只认 {@code status = 1}</b>：反结账后立刻能再记，不用清任何缓存——判定直接查库，
 *       一次带索引的等值 + 范围查询，比「结账后忘记 invalidate」的代价小得多；</li>
 *   <li><b>转账锁两侧</b>：搬钱会同时改两个账户的余额，任一账户在该日期已结账即拒（调用方各调一次）；</li>
 *   <li><b>锁不阻断交易</b>：回款归户是「钱已经到账」的自动动作，被锁只 skip、留未归户，
 *       由人工反结账后再归（{@code PaymentAccountChannelResolver}）——手工记账可以拦，真实到账不能拦。</li>
 * </ol>
 */
@Component
public class AccountLockGuard {

    private final AccountCloseItemMapper itemMapper;

    public AccountLockGuard(AccountCloseItemMapper itemMapper) {
        this.itemMapper = itemMapper;
    }

    /** 该账户在该日期是否已结账；未结账返回 null（也被归户链路用来判断要不要 skip）。 */
    public LockHitRow lockedOn(Long accountId, LocalDate date) {
        if (accountId == null || date == null) {
            return null;
        }
        return itemMapper.selectLockHit(accountId, date);
    }

    /** 手工记账前置校验：已结账直接抛业务错误（文案含账户名、日期与结账单号）。 */
    public void requireOpen(Long accountId, String accountName, LocalDate date) {
        LockHitRow hit = lockedOn(accountId, date);
        if (hit != null) {
            throw new BizException(message(accountName, date, hit.closeNo()));
        }
    }

    /** 锁定文案的唯一实现：e2e 与单测都断言这一句，别在别处再拼一遍。 */
    public static String message(String accountName, LocalDate date, String closeNo) {
        return "账户「" + accountName + "」在 " + date + " 已结账（结账单 " + closeNo
                + "），请先反结账或改记到未结账日期";
    }
}
