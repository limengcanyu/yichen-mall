import { describe, expect, it } from 'vitest'
import type { JobRunCard, JobRunRow } from '../api'
import {
  messageText,
  rateText,
  scopeText,
  shortMoment,
  statusText,
  triggerText,
  unfinished,
} from './jobRuns'

const card = (patch: Partial<JobRunCard> = {}): JobRunCard => ({
  taskCode: 'ORDER_TIMEOUT',
  taskName: '订单超时关单',
  scope: 1,
  hasRun: true,
  lastTriggerType: 1,
  lastStatus: 2,
  lastStartedAt: '2027-01-01T13:30:23',
  lastFinishedAt: '2027-01-01T13:30:23',
  lastDurationMs: 12,
  lastTenantCount: 2,
  lastAffectedCount: 0,
  lastDetail: '已关闭超时订单 0 笔',
  lastError: null,
  totalRuns: 10,
  failedRuns: 1,
  consecutiveFailures: 0,
  successRate: 90,
  ...patch,
})

const row = (patch: Partial<JobRunRow> = {}): JobRunRow => ({
  id: 1,
  taskCode: 'ORDER_TIMEOUT',
  taskName: '订单超时关单',
  triggerType: 2,
  status: 2,
  startedAt: '2027-01-01T13:30:23',
  finishedAt: '2027-01-01T13:30:24',
  durationMs: 15,
  tenantCount: 1,
  affectedCount: 1,
  detail: '已关闭超时订单 1 笔（超时 30 分钟）',
  error: null,
  operator: 'admin',
  ...patch,
})

describe('shortMoment', () => {
  it('把 ISO 本地时间切成「月-日 时:分:秒」', () => {
    expect(shortMoment('2027-01-01T13:30:23')).toBe('01-01 13:30:23')
  })

  it('空值与空串都给破折号', () => {
    expect(shortMoment(null)).toBe('—')
    expect(shortMoment(undefined)).toBe('—')
    expect(shortMoment('')).toBe('—')
  })

  it('异常短串原样返回，不越界截断', () => {
    expect(shortMoment('2027-01-01')).toBe('2027-01-01')
  })
})

describe('unfinished', () => {
  it('没跑过不算未完成', () => {
    expect(unfinished(card({ hasRun: false, lastStartedAt: null, lastFinishedAt: null }))).toBe(false)
  })

  it('有开始没结束算未完成（崩溃现场）', () => {
    expect(unfinished(card({ lastFinishedAt: null }))).toBe(true)
  })

  it('开始时间比结束时间新算未完成', () => {
    expect(unfinished(card({
      lastStartedAt: '2027-01-01T13:31:00',
      lastFinishedAt: '2027-01-01T13:30:00',
    }))).toBe(true)
  })

  it('正常完成不算未完成', () => {
    expect(unfinished(card())).toBe(false)
  })
})

describe('rateText', () => {
  it('零次运行为 null 时显示破折号，不显示 0%', () => {
    expect(rateText(null)).toBe('—')
    expect(rateText(undefined)).toBe('—')
  })

  it('有值带百分号，保留一位小数', () => {
    expect(rateText(90)).toBe('90%')
    expect(rateText(99.5)).toBe('99.5%')
  })
})

describe('枚举文案', () => {
  it('范围：2 是全局，其余按逐店铺', () => {
    expect(scopeText(2)).toBe('全局一次')
    expect(scopeText(1)).toBe('逐店铺')
    expect(scopeText(null)).toBe('逐店铺')
  })

  it('触发：2 是手动，其余按定时', () => {
    expect(triggerText(2)).toBe('手动')
    expect(triggerText(1)).toBe('定时')
    expect(triggerText(null)).toBe('定时')
  })

  it('结果：3 是失败，其余按成功', () => {
    expect(statusText(3)).toBe('失败')
    expect(statusText(2)).toBe('成功')
    expect(statusText(null)).toBe('成功')
  })
})

describe('messageText', () => {
  it('失败优先展示错误并带前缀', () => {
    expect(messageText(row({ error: 'IllegalStateException: boom' })))
      .toBe('失败: IllegalStateException: boom')
  })

  it('成功展示 detail', () => {
    expect(messageText(row())).toBe('已关闭超时订单 1 笔（超时 30 分钟）')
  })

  it('都没有时给破折号', () => {
    expect(messageText(row({ detail: null, error: null }))).toBe('—')
  })
})
