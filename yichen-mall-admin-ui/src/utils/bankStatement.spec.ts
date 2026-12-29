import { describe, expect, it } from 'vitest'
import type { BankStatementFlow, BankStatementLine, BankStatementRow } from '../api'
import {
  BANK_STATUS_OPEN,
  BANK_STATUS_SETTLED,
  autoMatchText,
  bankStatusTagType,
  bankVarianceText,
  bankVarianceTone,
  deleteBlockedReason,
  directionTone,
  flowOptionLabel,
  matchCellText,
  matchedProgressText,
  pendingLinesText,
  previewSummary,
  settleBlockedReason,
} from './bankStatement'

function line(over: Partial<BankStatementLine> = {}): BankStatementLine {
  return {
    id: 1,
    txnDate: '2026-12-05',
    direction: 2,
    directionLabel: '支出',
    amount: 300,
    balanceAfter: 44200,
    counterparty: '华东数码',
    summary: '货款',
    bankTxnNo: 'BK01',
    matchSource: null,
    matchSourceLabel: null,
    matchRefId: null,
    matchRefNo: null,
    matchFlowDate: null,
    matchType: null,
    matchTypeLabel: null,
    matchedAt: null,
    matchedBy: null,
    ...over,
  }
}

function row(over: Partial<BankStatementRow> = {}): BankStatementRow {
  return {
    id: 31,
    batchNo: 'BD20261229000001',
    accountId: 1,
    accountCode: 'AC0001',
    accountName: '招商银行基本户',
    periodFrom: '2026-12-01',
    periodTo: '2026-12-28',
    lineCount: 12,
    matchedCount: 0,
    statementBalance: 44500,
    status: BANK_STATUS_OPEN,
    statusLabel: '对账中',
    createdBy: 'admin',
    createdAt: '2026-12-29T10:00:00',
    settledAt: null,
    remark: null,
    ...over,
  }
}

describe('bankVarianceText', () => {
  it('缺银行期末不假装平了', () => {
    expect(bankVarianceText(null)).toBe('—')
    expect(bankVarianceText(undefined)).toBe('—')
  })

  it('0 显示已平，非 0 带符号', () => {
    expect(bankVarianceText(0)).toBe('已平')
    expect(bankVarianceText(180)).toBe('+180.00')
    expect(bankVarianceText(-12.3)).toBe('-12.30')
  })
})

describe('bankVarianceTone', () => {
  it('0 绿、非 0 红、null 灰', () => {
    expect(bankVarianceTone(0)).toBe('zero')
    expect(bankVarianceTone(0.004)).toBe('zero')
    expect(bankVarianceTone(-5500)).toBe('minus')
    expect(bankVarianceTone(null)).toBe('none')
  })
})

describe('bankStatusTagType / directionTone', () => {
  it('定稿绿、对账中黄', () => {
    expect(bankStatusTagType(BANK_STATUS_SETTLED)).toBe('success')
    expect(bankStatusTagType(BANK_STATUS_OPEN)).toBe('warning')
    expect(bankStatusTagType(null)).toBe('warning')
  })

  it('收入绿、支出红', () => {
    expect(directionTone(1)).toBe('in')
    expect(directionTone(2)).toBe('out')
    expect(directionTone(null)).toBe('out')
  })
})

describe('matchCellText', () => {
  it('未勾返回空串', () => {
    expect(matchCellText(line())).toBe('')
    expect(matchCellText(null)).toBe('')
  })

  it('已勾拼来源 / 单号 / 方式', () => {
    expect(matchCellText(line({
      matchSource: 2, matchSourceLabel: '采购付款', matchRefNo: 'PM20261205000001', matchType: 1, matchTypeLabel: '自动',
    }))).toBe('采购付款 PM20261205000001 · 自动')
  })

  it('单号缺失回退占位', () => {
    expect(matchCellText(line({ matchSource: 3, matchSourceLabel: '费用', matchType: 2, matchTypeLabel: '手工' })))
      .toBe('费用 — · 手工')
  })
})

describe('flowOptionLabel', () => {
  it('拼来源 / 单号 / 日期 / 金额', () => {
    const flow: BankStatementFlow = {
      source: 2, sourceLabel: '采购付款', refId: 9, refNo: 'PM01', occurredOn: '2026-12-05',
      direction: 2, directionLabel: '流出', amount: 300, partyName: '华东数码', remark: '货款',
    }
    expect(flowOptionLabel(flow)).toBe('采购付款 PM01 · 2026-12-05 · 300.00')
    expect(flowOptionLabel(null)).toBe('')
  })
})

describe('autoMatchText', () => {
  it('四数原样复述', () => {
    expect(autoMatchText({ matched: 8, ambiguous: 2, noCandidate: 1, remain: 3 }))
      .toBe('自动勾上 8 行，2 行有多笔候选待手工，1 行没有候选，勾完后仍剩 3 行')
    expect(autoMatchText(null)).toBe('')
  })
})

describe('settleBlockedReason', () => {
  const okReconcile = {
    statementBalance: 44320,
    bookBalance: 44320,
    bankOnlyNet: 0,
    bookOnlyNet: 0,
    adjustedBank: 44320,
    adjustedBook: 44320,
    variance: 0,
    balanced: true,
  }

  it('已定稿 / 缺余额 / 未平 三种拦因', () => {
    expect(settleBlockedReason(row({ status: BANK_STATUS_SETTLED }), okReconcile)).toBe('已定稿')
    expect(settleBlockedReason(row(), { ...okReconcile, statementBalance: null, variance: null }))
      .toBe('缺少银行期末余额，无法出具调节表')
    expect(settleBlockedReason(row(), { ...okReconcile, variance: 180 }))
      .toBe('本期仍有差额 +180.00，请先勾平再定稿')
  })

  it('平了才放行', () => {
    expect(settleBlockedReason(row(), okReconcile)).toBe('')
    expect(settleBlockedReason(null, null)).toBe('批次不存在')
  })

  it('\u00b10.004 视为已平（分单位取整）', () => {
    expect(settleBlockedReason(row(), { ...okReconcile, variance: 0.004 })).toBe('')
  })
})

describe('deleteBlockedReason', () => {
  it('定稿 / 有勾对 都拦', () => {
    expect(deleteBlockedReason({ status: BANK_STATUS_SETTLED }, 0)).toBe('已定稿批次不能删除，请先取消定稿')
    expect(deleteBlockedReason({ status: BANK_STATUS_OPEN }, 3)).toBe('批次已有勾对，请先取消勾对再删除批次')
    expect(deleteBlockedReason(null, 0)).toBe('批次不存在')
  })

  it('未定稿且零勾对可删', () => {
    expect(deleteBlockedReason({ status: BANK_STATUS_OPEN }, 0)).toBe('')
    expect(deleteBlockedReason({ status: BANK_STATUS_OPEN }, null)).toBe('')
  })
})

describe('文本工具', () => {
  it('待勾行数文案', () => {
    expect(pendingLinesText(0)).toBe('全部勾平')
    expect(pendingLinesText(12)).toBe('12 行待勾')
    expect(pendingLinesText(null)).toBe('全部勾平')
  })

  it('已勾进度', () => {
    expect(matchedProgressText(10, 12)).toBe('10 / 12 已勾')
    expect(matchedProgressText(null, null)).toBe('0 / 0 已勾')
  })

  it('预览摘要', () => {
    expect(previewSummary({
      accountId: 1, accountName: '招商银行基本户', accountEnabled: true, lineCount: 12,
      periodFrom: '2026-12-01', periodTo: '2026-12-28', statementBalance: 44500,
      sample: [], errors: [], warnings: [], valid: true,
    })).toBe('12 行 · 2026-12-01 → 2026-12-28 · 银行期末 44,500.00')

    expect(previewSummary({
      accountId: 1, accountName: null, accountEnabled: true, lineCount: 2,
      periodFrom: null, periodTo: null, statementBalance: null,
      sample: [], errors: [], warnings: [], valid: true,
    })).toBe('2 行 · — → — · 银行期末未填')
    expect(previewSummary(null)).toBe('')
  })
})
