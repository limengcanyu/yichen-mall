import { describe, expect, it } from 'vitest'
import {
  enabledText,
  formFromRule,
  freightOf,
  permanentFree,
  plainAmount,
  previewTextOf,
  sampleRows,
  toPayload,
  type FreightForm,
} from './freight'

const form = (patch: Partial<FreightForm> = {}): FreightForm => ({
  name: '默认运费',
  freeThreshold: 99,
  baseFee: 8,
  enabled: true,
  ...patch,
})

describe('freight 文案与试算', () => {
  it('满额包邮的文案带上门槛与运费', () => {
    expect(previewTextOf(form())).toBe('满 99 元包邮，未满收 8 元运费')
  })

  it('停用优先于其他条件：停用即全店免运费', () => {
    expect(previewTextOf(form({ enabled: false }))).toBe('已停用：全店免运费')
    expect(freightOf(form({ enabled: false }), 39)).toBe(0)
  })

  it('门槛为 0 视为永久包邮，基础运费不生效', () => {
    expect(permanentFree(0)).toBe(true)
    expect(previewTextOf(form({ freeThreshold: 0 }))).toBe('全店免运费')
    expect(freightOf(form({ freeThreshold: 0 }), 1)).toBe(0)
  })

  it('基础运费为 0 也是全店免运费', () => {
    expect(previewTextOf(form({ baseFee: 0 }))).toBe('全店免运费')
    expect(freightOf(form({ baseFee: 0 }), 10)).toBe(0)
  })

  it('达到门槛刚好免运费，未达收基础运费', () => {
    expect(freightOf(form(), 39)).toBe(8)
    expect(freightOf(form(), 98.99)).toBe(8)
    expect(freightOf(form(), 99)).toBe(0)
    expect(freightOf(form(), 158)).toBe(0)
  })

  it('三档试算行给出金额、运费与标签', () => {
    const rows = sampleRows(form())
    expect(rows.map(r => r.amount)).toEqual([39, 99, 158])
    expect(rows.map(r => r.freight)).toEqual([8, 0, 0])
    expect(rows[0].tag).toBe('运费 ¥8.00')
    expect(rows[1].tag).toBe('包邮')
  })

  it('提交体把数值收敛为两位、名称去空白', () => {
    expect(toPayload({ name: ' 默认运费 ', freeThreshold: 99.015, baseFee: 8.004, enabled: false }))
      .toEqual({ name: '默认运费', freeThreshold: 99.02, baseFee: 8, enabled: 0 })
  })

  it('未配置过规则时给默认草稿，已有规则时按接口回填', () => {
    expect(formFromRule(null)).toEqual({
      name: '默认运费',
      freeThreshold: 99,
      baseFee: 8,
      enabled: true,
    })
    expect(
      formFromRule({ name: '满 59 包邮', freeThreshold: 59, baseFee: 6, enabled: 0, sortNo: 10 }),
    ).toEqual({ name: '满 59 包邮', freeThreshold: 59, baseFee: 6, enabled: false })
  })

  it('金额去尾零与启停文案', () => {
    expect(plainAmount(99)).toBe('99')
    expect(plainAmount('8.50')).toBe('8.5')
    expect(plainAmount(undefined)).toBe('0')
    expect(enabledText(1)).toBe('启用中')
    expect(enabledText(0)).toBe('已停用（全店免运费）')
  })
})
