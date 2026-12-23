import { describe, expect, it } from 'vitest'
import {
  bootstrapChanged,
  bootstrapCreatedLines,
  bootstrapCreatedTotal,
  bootstrapLabel,
  bootstrapSkippedLine,
  expireLeftText,
  expireTone,
  loginTenantCode,
  normalizeTenantCodeInput,
  renewConfirmText,
  renewDaysError,
  renewPreview,
  tenantStatusMeta,
  RENEW_PRESETS,
  type BootstrapResult,
} from './tenant'

/** 固定「现在」，避免用当前时钟导致断言随日期漂移。 */
const NOW = new Date('2026-12-23T10:00:00')

const RESULT: BootstrapResult = {
  tenantId: 2,
  created: { categories: 3, freightRule: 1, levels: 4, refundReasons: 10 },
  skipped: ['promotion'],
}

describe('tenant utils', () => {
  it('把类别 key 翻成中文，未知 key 原样返回', () => {
    expect(bootstrapLabel('categories')).toBe('商品分类')
    expect(bootstrapLabel('unknownKind')).toBe('unknownKind')
  })

  it('统计新建总条数并处理空结果', () => {
    expect(bootstrapCreatedTotal(RESULT)).toBe(18)
    expect(bootstrapCreatedTotal(null)).toBe(0)
    expect(bootstrapCreatedTotal({ tenantId: 2, created: {}, skipped: [] })).toBe(0)
  })

  it('按类别生成带量词的行文案', () => {
    expect(bootstrapCreatedLines(RESULT)).toEqual([
      '商品分类 3 条',
      '运费规则 1 条',
      '会员等级 4 档',
      '售后原因 10 条',
    ])
    expect(bootstrapCreatedLines(null)).toEqual([])
  })

  it('跳过项拼成一行，全部跳过时视为无变更', () => {
    expect(bootstrapSkippedLine(RESULT)).toBe('满减活动')
    expect(bootstrapSkippedLine({ tenantId: 2, created: {}, skipped: [] })).toBe('')
    expect(bootstrapChanged(RESULT)).toBe(true)
    expect(bootstrapChanged({ tenantId: 2, created: {}, skipped: ['categories'] })).toBe(false)
  })

  it('状态标签：平台自营 > 过期 > 启用 > 停用', () => {
    expect(tenantStatusMeta({ platform: true, status: 1, expired: false }).label).toBe('平台自营')
    expect(tenantStatusMeta({ platform: false, status: 1, expired: true })).toEqual({
      label: '已过期',
      type: 'warning',
    })
    expect(tenantStatusMeta({ platform: false, status: 1, expired: false })).toEqual({
      label: '启用中',
      type: 'success',
    })
    expect(tenantStatusMeta({ platform: false, status: 0, expired: false })).toEqual({
      label: '已停用',
      type: 'info',
    })
  })

  it('编码归一与登录编码：plat 视为不传', () => {
    expect(normalizeTenantCodeInput('  Shop02 ')).toBe('shop02')
    expect(loginTenantCode('')).toBeUndefined()
    expect(loginTenantCode('plat')).toBeUndefined()
    expect(loginTenantCode(' PLAT ')).toBeUndefined()
    expect(loginTenantCode('Shop02')).toBe('shop02')
  })

  it('到期文案：长期 / 已过期 / 还剩 N 天 / 今日到期兜底', () => {
    expect(expireLeftText({ expireAt: null, expired: false, expireDaysLeft: null })).toBe('长期有效')
    expect(expireLeftText({ expireAt: '2026-12-01T00:00:00', expired: true, expireDaysLeft: 0 })).toBe(
      '已过期',
    )
    expect(
      expireLeftText({ expireAt: '2026-12-28T00:00:00', expired: false, expireDaysLeft: 5 }),
    ).toBe('还剩 5 天')
    expect(
      expireLeftText({ expireAt: '2026-12-23T23:59:00', expired: false, expireDaysLeft: 0 }),
    ).toBe('今日到期')
  })

  it('到期配色：长期中性、临期警示、过期危险', () => {
    expect(expireTone({ expireAt: null, expired: false, expiringSoon: false })).toBe('muted')
    expect(expireTone({ expireAt: '2026-12-01', expired: true, expiringSoon: false })).toBe('danger')
    expect(expireTone({ expireAt: '2027-06-01', expired: false, expiringSoon: false })).toBe('muted')
    expect(expireTone({ expireAt: '2026-12-28', expired: false, expiringSoon: true })).toBe('warn')
  })

  it('续期天数校验：整数且 1~3650', () => {
    expect(renewDaysError(30)).toBe('')
    expect(renewDaysError('365')).toBe('')
    expect(renewDaysError(0)).toContain('1~3650')
    expect(renewDaysError(3651)).toContain('1~3650')
    expect(renewDaysError(1.5)).toContain('整数')
    expect(renewDaysError('')).toContain('请填写')
    expect(renewDaysError(null)).toContain('请填写')
  })

  it('续期预览：未到期从原到期时间顺延', () => {
    expect(renewPreview('2027-01-01T00:00:00', 30, NOW)).toBe('2027-01-31 00:00')
    expect(renewPreview('2027-01-01T00:00:00', 365, NOW)).toBe('2028-01-01 00:00')
  })

  it('续期预览：已过期或长期从此刻算', () => {
    expect(renewPreview('2026-12-01T00:00:00', 30, NOW)).toBe('2027-01-22 10:00')
    expect(renewPreview(null, 1, NOW)).toBe('2026-12-24 10:00')
    expect(renewPreview('2027-01-01T00:00:00', 0, NOW)).toBe('')
  })

  it('续期确认文案说清是否顺便启用', () => {
    expect(renewConfirmText('二号店', 30, true)).toContain('同时启用')
    expect(renewConfirmText('二号店', 30, false)).toContain('仍需手动启用')
    expect(RENEW_PRESETS).toEqual([30, 90, 365])
  })
})
