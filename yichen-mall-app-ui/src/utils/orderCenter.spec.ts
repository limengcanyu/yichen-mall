import { describe, expect, it } from 'vitest'
import {
  MAX_KEYWORD_LENGTH,
  countdownExpired,
  countdownFrom,
  countdownText,
  countdownUrgent,
  deadlineFromRemain,
  keywordValid,
  normalizeKeyword,
  reorderSummary,
  skippedLines,
} from './orderCenter'

describe('countdownText', () => {
  it('不足 1 小时显示 mm:ss', () => {
    expect(countdownText(754)).toBe('12:34')
    expect(countdownText(59)).toBe('00:59')
    expect(countdownText(0)).toBe('00:00')
  })

  it('超过 1 小时显示 小时+分钟', () => {
    expect(countdownText(3600)).toBe('1小时00分')
    expect(countdownText(5400)).toBe('1小时30分')
    expect(countdownText(30 * 60)).toBe('30:00')
  })

  it('负数与空值一律归零，不出现 -1:-1', () => {
    expect(countdownText(-5)).toBe('00:00')
    expect(countdownText(null)).toBe('00:00')
    expect(countdownText(undefined)).toBe('00:00')
  })
})

describe('countdownUrgent / countdownExpired', () => {
  it('5 分钟内为紧迫，超过不紧迫', () => {
    expect(countdownUrgent(300)).toBe(true)
    expect(countdownUrgent(301)).toBe(false)
    expect(countdownUrgent(0)).toBe(true)
  })

  it('归零即过期', () => {
    expect(countdownExpired(0)).toBe(true)
    expect(countdownExpired(-3)).toBe(true)
    expect(countdownExpired(1)).toBe(false)
  })
})

describe('本地截止时间换算', () => {
  it('剩余秒数折算为截止时间戳，且每秒递减', () => {
    const loadedAt = 1_000_000
    const deadline = deadlineFromRemain(1800, loadedAt)
    expect(deadline).toBe(loadedAt + 1800_000)
    expect(countdownFrom(deadline, loadedAt)).toBe(1800)
    expect(countdownFrom(deadline, loadedAt + 30_000)).toBe(1770)
    // 超过截止时间不为负
    expect(countdownFrom(deadline, loadedAt + 1800_000 + 5000)).toBe(0)
  })

  it('空剩余秒数按 0 处理', () => {
    expect(deadlineFromRemain(null, 1000)).toBe(1000)
  })
})

describe('搜索关键词校验', () => {
  it('trim 后为空不合法', () => {
    expect(normalizeKeyword('  曜石  ')).toBe('曜石')
    expect(keywordValid('   ')).toBe(false)
    expect(keywordValid('')).toBe(false)
  })

  it('1~32 字合法，33 字不合法（与后端一致）', () => {
    expect(keywordValid('Y2026')).toBe(true)
    expect(keywordValid('x'.repeat(MAX_KEYWORD_LENGTH))).toBe(true)
    expect(keywordValid('x'.repeat(MAX_KEYWORD_LENGTH + 1))).toBe(false)
  })
})

describe('reorderSummary', () => {
  it('全部加入汇报件数', () => {
    expect(reorderSummary({ added: 2, addedQty: 3, skipped: [] })).toBe('已加入购物车 3 件')
  })

  it('部分跳过带原因', () => {
    const result = {
      added: 1,
      addedQty: 2,
      skipped: [
        { skuId: 11, skuName: 'A', reason: '商品已下架' },
        { skuId: 12, skuName: 'B', reason: '商品已下架' },
      ],
    }
    expect(reorderSummary(result)).toBe('已加入 2 件，跳过 2 件（商品已下架）')
  })

  it('全部跳过给出兜底文案', () => {
    expect(
      reorderSummary({ added: 0, addedQty: 0, skipped: [{ skuId: 1, reason: '库存不足' }] }),
    ).toBe('商品已下架或库存不足，暂时无法再来一单')
    expect(reorderSummary(null)).toBe('购物车未发生变化，请稍后再试')
  })

  it('逐行跳过明细带商品名', () => {
    expect(
      skippedLines({
        skipped: [{ skuId: 11, skuName: '曜石黑', reason: '库存不足' }, { skuId: 12 }],
      }),
    ).toEqual(['曜石黑：库存不足', 'SKU 12：暂不可购买'])
  })
})
