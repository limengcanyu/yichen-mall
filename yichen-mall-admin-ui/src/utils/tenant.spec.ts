import { describe, expect, it } from 'vitest'
import {
  bootstrapChanged,
  bootstrapCreatedLines,
  bootstrapCreatedTotal,
  bootstrapLabel,
  bootstrapSkippedLine,
  loginTenantCode,
  normalizeTenantCodeInput,
  tenantStatusMeta,
  type BootstrapResult,
} from './tenant'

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
})
