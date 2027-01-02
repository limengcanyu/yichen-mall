import { describe, expect, it } from 'vitest'
import type { NoticeItem } from '../api'
import {
  NOTICE_TABS,
  canReadAll,
  categoryLabel,
  noticeLink,
  noticeTime,
  typeLabel,
  unreadText,
} from './notice'

const row = (patch: Partial<NoticeItem> = {}): NoticeItem => ({
  id: 1,
  category: 1,
  type: 'ORDER_PAID',
  typeName: '支付成功',
  title: '支付成功',
  content: '订单「O1」已收到货款 99.00 元，我们会尽快为你发货。',
  bizType: 'order',
  bizId: 5,
  bizNo: 'O1',
  read: false,
  readAt: null,
  createdAt: '2027-01-02T10:00:00',
  ...patch,
})

describe('买家消息页口径（M93）', () => {
  it('分类文案：未知码按交易兜底，不让页面出现「其他」', () => {
    expect(categoryLabel(1)).toBe('交易')
    expect(categoryLabel(2)).toBe('售后')
    expect(categoryLabel(3)).toBe('会员')
    expect(categoryLabel(0)).toBe('交易')
    expect(categoryLabel(null)).toBe('交易')
  })

  it('四个页签：全部 + 三个分类', () => {
    expect(NOTICE_TABS.map(tab => tab.value)).toEqual([0, 1, 2, 3])
    expect(NOTICE_TABS[0].label).toBe('全部')
  })

  it('事件名优先用后端 typeName，缺失时退到码，再退到「通知」', () => {
    expect(typeLabel(row())).toBe('支付成功')
    expect(typeLabel(row({ typeName: '', type: 'NEW_EVENT' }))).toBe('NEW_EVENT')
    expect(typeLabel(row({ typeName: '', type: '' }))).toBe('通知')
  })

  it('相对时间：刚刚 / 分钟 / 小时 / 具体日期', () => {
    const base = new Date(2027, 0, 2, 12, 0, 0).getTime()
    expect(noticeTime('2027-01-02T11:59:30', base)).toBe('刚刚')
    expect(noticeTime('2027-01-02T11:30:00', base)).toBe('30 分钟前')
    expect(noticeTime('2027-01-02T09:00:00', base)).toBe('3 小时前')
    expect(noticeTime('2026-12-30T09:00:00', base)).toBe('12-30 09:00')
    expect(noticeTime(null)).toBe('—')
  })

  it('时间串不认识时原样显示，不做假时间', () => {
    expect(noticeTime('not-a-time')).toBe('not-a-time')
  })

  it('点击跳转：订单进详情、售后进列表、没有业务 id 原地不动', () => {
    expect(noticeLink(row())).toBe('/order/5')
    expect(noticeLink(row({ bizType: 'refund', bizId: 9 }))).toBe('/orders')
    expect(noticeLink(row({ bizType: 'order', bizId: null }))).toBe('')
    expect(noticeLink(row({ bizType: null, bizId: null }))).toBe('')
  })

  it('未读角标：有未读才给数字，「全部已读」才有得点', () => {
    expect(unreadText({ total: 3 })).toBe('3')
    expect(unreadText({ total: 0 })).toBe('')
    expect(unreadText(null)).toBe('')
    expect(canReadAll({ total: 2 })).toBe(true)
    expect(canReadAll({ total: 0 })).toBe(false)
    expect(canReadAll(null)).toBe(false)
  })
})
