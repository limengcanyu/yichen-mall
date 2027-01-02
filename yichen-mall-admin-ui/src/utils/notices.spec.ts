import { describe, expect, it } from 'vitest'
import {
  bizTypeText,
  bizText,
  categoryLabel,
  categoryTagType,
  daysText,
  queryOf,
  rateText,
  readTagType,
  readText,
  recipientText,
  summarize,
  typeLabel,
  TYPE_OPTIONS,
} from './notices'

describe('通知台账展示口径（M93）', () => {
  it('分类未知码不显示 null', () => {
    expect(categoryLabel(1)).toBe('交易')
    expect(categoryLabel(2)).toBe('售后')
    expect(categoryLabel(3)).toBe('会员')
    expect(categoryLabel(9)).toBe('其他')
    expect(categoryLabel(null)).toBe('其他')
  })

  it('分类标签类型三分：交易蓝 / 售后黄 / 会员绿', () => {
    expect(categoryTagType(1)).toBe('primary')
    expect(categoryTagType(2)).toBe('warning')
    expect(categoryTagType(3)).toBe('success')
    expect(categoryTagType(undefined)).toBe('primary')
  })

  it('六个事件码与后端 NoticeTypes 对齐', () => {
    expect(TYPE_OPTIONS.map(item => item.type)).toEqual([
      'ORDER_PAID',
      'ORDER_SHIPPED',
      'REFUND_WAIT_RETURN',
      'REFUND_DONE',
      'EXCHANGE_RESHIPPED',
      'CONSULT_REPLIED',
    ])
    expect(TYPE_OPTIONS.filter(item => item.category === 1)).toHaveLength(2)
    expect(TYPE_OPTIONS.filter(item => item.category === 2)).toHaveLength(3)
    expect(TYPE_OPTIONS.filter(item => item.category === 3)).toHaveLength(1)
  })

  it('事件名未知码原样显示，空值显示破折号', () => {
    expect(typeLabel('ORDER_PAID')).toBe('支付成功')
    expect(typeLabel('SOMETHING_NEW')).toBe('SOMETHING_NEW')
    expect(typeLabel(null)).toBe('—')
  })

  it('已读文案与标签：未读用 warning，已读用 info', () => {
    expect(readText(false)).toBe('未读')
    expect(readText(true)).toBe('已读')
    expect(readTagType(false)).toBe('warning')
    expect(readTagType(true)).toBe('info')
  })

  it('收件人四种拼法都能定位到人', () => {
    expect(recipientText({ memberId: 7, memberName: '小易', memberPhone: '13900008888' })).toBe(
      '小易（13900008888）',
    )
    expect(recipientText({ memberId: 7, memberName: null, memberPhone: '13900008888' })).toBe('13900008888')
    expect(recipientText({ memberId: 7, memberName: '小易', memberPhone: '  ' })).toBe('小易')
    expect(recipientText({ memberId: 7, memberName: null, memberPhone: null })).toBe('会员 #7')
    expect(recipientText({ memberId: null, memberName: null, memberPhone: null })).toBe('—')
  })

  it('单号空值显示破折号', () => {
    expect(bizText({ bizNo: 'O202601020001' })).toBe('O202601020001')
    expect(bizText({ bizNo: '   ' })).toBe('—')
    expect(bizText({ bizNo: null })).toBe('—')
  })

  it('业务对象类型翻成中文，未知值原样显示', () => {
    expect(bizTypeText('order')).toBe('订单')
    expect(bizTypeText('refund')).toBe('售后单')
    expect(bizTypeText('coupon')).toBe('coupon')
    expect(bizTypeText('')).toBe('—')
    expect(bizTypeText(null)).toBe('—')
  })

  it('概览一句话：没数据与有数据两种口径', () => {
    expect(summarize({ days: 7, total: 0, unread: 0, readRate: '0.0', members: 0 })).toBe('近 7 天没有发出任何通知')
    expect(summarize({ days: 7, total: 4, unread: 1, readRate: '75.0', members: 2 })).toBe(
      '近 7 天发出 4 条，未读 1 条（已读率 75.0%），涉及 2 位会员',
    )
  })

  it('已读率补百分号，空值不显示 null%', () => {
    expect(rateText('75.0')).toBe('75.0%')
    expect(rateText('0.0')).toBe('0.0%')
    expect(rateText(null)).toBe('—')
    expect(rateText('')).toBe('—')
  })

  it('窗口只认 1/7/30/90', () => {
    expect(daysText(1)).toBe('近 1 天')
    expect(daysText(90)).toBe('近 90 天')
    expect(daysText(5)).toBe('近 7 天')
    expect(daysText(null)).toBe('近 7 天')
  })

  it('查询参数：空筛选不传，区间与分页必传', () => {
    expect(queryOf({ memberKeyword: '  ', type: '', bizNo: ' ', read: null }, 7, 1, 20)).toEqual({
      days: 7,
      pageNo: 1,
      pageSize: 20,
    })
    expect(
      queryOf({ memberKeyword: ' 139 ', type: 'ORDER_PAID', bizNo: ' O1 ', read: 0 }, 30, 2, 50),
    ).toEqual({
      days: 30,
      pageNo: 2,
      pageSize: 50,
      memberKeyword: '139',
      type: 'ORDER_PAID',
      bizNo: 'O1',
      read: 0,
    })
  })

  it('已读筛选 0 是有效值，不能被当成空', () => {
    expect(queryOf({ memberKeyword: '', type: '', bizNo: '', read: 0 }, 7, 1, 20).read).toBe(0)
    expect(queryOf({ memberKeyword: '', type: '', bizNo: '', read: 1 }, 7, 1, 20).read).toBe(1)
  })
})
