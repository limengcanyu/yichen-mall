import { describe, expect, it } from 'vitest'
import {
  daysText,
  hoursText,
  memberText,
  needsReply,
  queryOf,
  rateText,
  statusLabel,
  statusTagType,
  summarize,
  STATUS_OPTIONS,
} from './consults'

describe('商品咨询台账展示口径（M94）', () => {
  it('三种状态与后端状态码对齐，未知码不显示 null', () => {
    expect(STATUS_OPTIONS.map(item => item.value)).toEqual([0, 1, 2])
    expect(statusLabel(0)).toBe('待回复')
    expect(statusLabel(1)).toBe('已回复')
    expect(statusLabel(2)).toBe('已关闭')
    expect(statusLabel(9)).toBe('未知')
    expect(statusLabel(null)).toBe('未知')
  })

  it('状态标签三分：待回复黄（要干活）、已回复绿、已关闭灰', () => {
    expect(statusTagType(0)).toBe('warning')
    expect(statusTagType(1)).toBe('success')
    expect(statusTagType(2)).toBe('info')
    expect(statusTagType(undefined)).toBe('warning')
  })

  it('会员四种拼法都能定位到人', () => {
    expect(memberText({ memberId: 1, memberName: '小易', memberPhoneTail: '8888' })).toBe('小易（···8888）')
    expect(memberText({ memberId: 1, memberName: '小易', memberPhoneTail: null })).toBe('小易')
    expect(memberText({ memberId: 1, memberName: '', memberPhoneTail: '8888' })).toBe('···8888')
    expect(memberText({ memberId: 7, memberName: '  ', memberPhoneTail: null })).toBe('会员 #7')
  })

  it('回复率与平均时长：空值各有各的兜底', () => {
    expect(rateText('66.7')).toBe('66.7%')
    expect(rateText(null)).toBe('0.0%')
    // 没有已回复的必须是破折号，不能显示成「0.0 小时」
    expect(hoursText(null)).toBe('—')
    expect(hoursText('2.5')).toBe('2.5 小时')
  })

  it('区间名只认四档', () => {
    expect(daysText(1)).toBe('近 1 天')
    expect(daysText(7)).toBe('近 7 天')
    expect(daysText(30)).toBe('近 30 天')
    expect(daysText(90)).toBe('近 90 天')
    expect(daysText(60)).toBe('近 60 天')
    expect(daysText(null)).toBe('近 0 天')
  })

  it('查询参数：空关键词不发，状态保留 0', () => {
    expect(queryOf({ status: 0, keyword: '  L 码  ' }, 7, 1, 10)).toEqual({
      status: 0,
      spuId: null,
      keyword: 'L 码',
      days: 7,
      pageNo: 1,
      pageSize: 10,
    })
    expect(queryOf({ status: null, keyword: '   ' }, 30, 2, 20).keyword).toBeUndefined()
  })

  it('概览口径：空窗口说人话，有待办时把四个数一次说完', () => {
    expect(summarize({ days: 7, total: 0, pending: 0, replied: 0, closed: 0, avgReplyHours: null }))
      .toBe('近 7 天没有咨询；买家在商品详情页提问后会出现在这里')
    expect(summarize({ days: 30, total: 5, pending: 2, replied: 2, closed: 1, avgReplyHours: '1.5' }))
      .toBe('近 30 天共 5 条：待回复 2、已回复 2、已关闭 1，平均回复 1.5 小时')
  })

  it('只有待回复需要高亮', () => {
    expect(needsReply({ status: 0 })).toBe(true)
    expect(needsReply({ status: 1 })).toBe(false)
    expect(needsReply({ status: 2 })).toBe(false)
  })
})
