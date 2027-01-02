import { describe, expect, it } from 'vitest'
import {
  askButtonHint,
  askIssue,
  CONSULT_STATUS,
  CONSULT_TABS,
  consultCountText,
  consultTime,
  mineEmptyHint,
  noReplyHint,
  publicEmptyHint,
  replyPreview,
  statusLabel,
} from './consult'

describe('商品咨询展示口径（M94）', () => {
  it('没有回复时按状态说不同的话：待回复会通知，已关闭不会再回', () => {
    expect(noReplyHint(CONSULT_STATUS.PENDING)).toBe('商家还没回复，回了会在消息里通知你')
    expect(noReplyHint(CONSULT_STATUS.CLOSED)).toBe('商家已关闭这条咨询，不会再回复')
    expect(noReplyHint(null)).toBe('商家还没回复，回了会在消息里通知你')
  })

  it('三种状态码与后端对齐，未知码不显示空', () => {
    expect(statusLabel(CONSULT_STATUS.PENDING)).toBe('待回复')
    expect(statusLabel(CONSULT_STATUS.REPLIED)).toBe('已回复')
    expect(statusLabel(CONSULT_STATUS.CLOSED)).toBe('已关闭')
    expect(statusLabel(9)).toBe('未知')
    expect(statusLabel(null)).toBe('未知')
  })

  it('我的咨询四个页签：全部用 null，其余是状态码', () => {
    expect(CONSULT_TABS.map(tab => tab.value)).toEqual([null, 0, 1, 2])
    expect(CONSULT_TABS.map(tab => tab.label)).toEqual(['全部', '待回复', '已回复', '已关闭'])
  })

  it('公开区空态区分「没人问」与「问了没回」', () => {
    expect(publicEmptyHint(0)).toBe('还没有人问过，你可以问第一个')
    expect(publicEmptyHint(2)).toBe('商家还没回复，暂无公开问答')
  })

  it('我的咨询空态按筛选给不同话', () => {
    expect(mineEmptyHint(null)).toContain('点「我要咨询」')
    expect(mineEmptyHint(0)).toBe('没有待回复的咨询')
    expect(mineEmptyHint(1)).toBe('还没有被回复的咨询')
    expect(mineEmptyHint(2)).toBe('没有已关闭的咨询')
  })

  it('提问预校验：空 / 太短 / 太长 / 正常', () => {
    expect(askIssue('')).toBe('请先写下你的问题')
    expect(askIssue('   ')).toBe('请先写下你的问题')
    expect(askIssue('太短')).toBe('问题至少 5 个字，写清楚才好答')
    expect(askIssue('175 穿 L 码会不会短')).toBeNull()
    expect(askIssue('字'.repeat(501))).toBe('问题最多 500 字')
  })

  it('提问入口文案跟着会员身份走', () => {
    expect(askButtonHint(true)).toBe('我要咨询')
    expect(askButtonHint(false)).toBe('登录会员后可咨询')
  })

  it('时间只留 MM-DD HH:mm', () => {
    expect(consultTime('2027-01-02 18:41:02')).toBe('01-02 18:41')
    expect(consultTime('2027-01-02T18:41:02')).toBe('01-02 18:41')
    expect(consultTime(null)).toBe('—')
  })

  it('回复摘要超长补省略号，空值返回空串', () => {
    expect(replyPreview('建议 M 码')).toBe('建议 M 码')
    expect(replyPreview('字'.repeat(70)).endsWith('…')).toBe(true)
    expect(replyPreview(null)).toBe('')
  })

  it('计数文案 0 条不带括号', () => {
    expect(consultCountText(0)).toBe('问大家')
    expect(consultCountText(3)).toBe('问大家（3）')
  })
})
