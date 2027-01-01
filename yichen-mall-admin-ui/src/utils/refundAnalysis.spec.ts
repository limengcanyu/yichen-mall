import { describe, expect, it } from 'vitest'
import {
  MAX_DAYS,
  barWidth,
  filterParams,
  gapDirection,
  gapText,
  moneyText,
  rangeOfDays,
  ratioText,
  reasonNameOf,
  shortMoment,
  supplierText,
  validateRange,
} from './refundAnalysis'

/** 售后归因纯函数（M87）：区间、占比、空值文案、差额方向、参数归一。 */
describe('refundAnalysis utils', () => {
  it('rangeOfDays 含今天且往前数满 N 天', () => {
    const today = new Date(2027, 0, 1) // 2027-01-01
    expect(rangeOfDays(30, today)).toEqual({ from: '2026-12-03', to: '2027-01-01' })
    expect(rangeOfDays(7, today)).toEqual({ from: '2026-12-26', to: '2027-01-01' })
    expect(rangeOfDays(1, today)).toEqual({ from: '2027-01-01', to: '2027-01-01' })
    expect(rangeOfDays(0, today)).toEqual({ from: '2027-01-01', to: '2027-01-01' })
  })

  it('rangeOfDays 跨年与跨月安全（本地时区，不掉一天）', () => {
    const today = new Date(2027, 0, 2)
    expect(rangeOfDays(3, today)).toEqual({ from: '2026-12-31', to: '2027-01-02' })
    const leap = new Date(2028, 2, 1) // 2028-03-01（闰年）
    expect(rangeOfDays(2, leap)).toEqual({ from: '2028-02-29', to: '2028-03-01' })
  })

  it('validateRange 拦空值、格式、倒挂与超长', () => {
    expect(validateRange('', '2027-01-01')).toBe('请选择统计区间')
    expect(validateRange('2026-1-1', '2027-01-01')).toBe('日期格式不正确')
    expect(validateRange('2027-01-01', '2026-12-31')).toBe('开始日期不能晚于结束日期')
    expect(validateRange('2026-01-01', '2027-01-01')).toBeNull()
    expect(validateRange('2025-12-01', '2027-01-01')).toBe(`统计区间最多 ${MAX_DAYS} 天`)
  })

  it('validateRange 恰好 366 天放行、367 天拦下', () => {
    expect(validateRange('2026-01-01', '2027-01-01')).toBeNull() // 366 天
    expect(validateRange('2026-01-01', '2027-01-02')).toBe(`统计区间最多 ${MAX_DAYS} 天`)
  })

  it('supplierText 空值显示未指定', () => {
    expect(supplierText('杭州锦程纺织')).toBe('杭州锦程纺织')
    expect(supplierText('')).toBe('未指定')
    expect(supplierText('   ')).toBe('未指定')
    expect(supplierText(null)).toBe('未指定')
  })

  it('reasonNameOf 优先名称，未分类兜底，字典失效退回编码', () => {
    expect(reasonNameOf({ code: 'QUALITY_ISSUE', name: '质量问题（破损 / 瑕疵）' })).toBe(
      '质量问题（破损 / 瑕疵）',
    )
    expect(reasonNameOf({ code: '', name: '未分类' })).toBe('未分类')
    expect(reasonNameOf({ code: '', name: '' })).toBe('未分类')
    expect(reasonNameOf({ code: 'E2E_RENAMED', name: '' })).toBe('E2E_RENAMED')
  })

  it('ratioText 与 barWidth 处理 null 与越界', () => {
    expect(ratioText(40)).toBe('40.0%')
    expect(ratioText(26.66)).toBe('26.7%')
    expect(ratioText(null)).toBe('—')
    expect(ratioText(undefined)).toBe('—')
    expect(barWidth(null)).toBe(0)
    expect(barWidth(-5)).toBe(0)
    expect(barWidth(40)).toBe(40)
    expect(barWidth(140)).toBe(100)
  })

  it('gapText 带符号且两位小数', () => {
    expect(gapText(31)).toBe('+31.00')
    expect(gapText(-12.5)).toBe('-12.50')
    expect(gapText(0)).toBe('0.00')
    expect(gapText(null)).toBe('0.00')
  })

  it('gapDirection 分三类', () => {
    expect(gapDirection(1)).toBe('up')
    expect(gapDirection(-1)).toBe('down')
    expect(gapDirection(0)).toBe('zero')
    expect(gapDirection(null)).toBe('zero')
  })

  it('shortMoment 截成 MM-DD HH:mm，解析不出原样返回', () => {
    expect(shortMoment('2027-01-01T11:43:00')).toBe('01-01 11:43')
    expect(shortMoment('2027-01-01 11:43:00')).toBe('01-01 11:43')
    expect(shortMoment('')).toBe('—')
    expect(shortMoment(null)).toBe('—')
    expect(shortMoment('昨天')).toBe('昨天')
  })

  it('moneyText 空值兜底 0.00', () => {
    expect(moneyText(11616)).toBe('11616.00')
    expect(moneyText(null)).toBe('0.00')
    expect(moneyText(undefined)).toBe('0.00')
  })

  it('filterParams 丢掉空值，保留有效筛选', () => {
    expect(filterParams({ from: '2026-12-03', to: '2027-01-01' })).toEqual({
      from: '2026-12-03',
      to: '2027-01-01',
    })
    expect(
      filterParams({
        from: '2026-12-03',
        to: '2027-01-01',
        type: '',
        reasonCode: '  ',
        keyword: ' T恤 ',
        limit: '',
      }),
    ).toEqual({ from: '2026-12-03', to: '2027-01-01', keyword: 'T恤' })
    expect(
      filterParams({ from: '2026-12-03', to: '2027-01-01', type: 3, reasonCode: 'UNCLASSIFIED' }),
    ).toEqual({ from: '2026-12-03', to: '2027-01-01', type: '3', reasonCode: 'UNCLASSIFIED' })
  })
})
