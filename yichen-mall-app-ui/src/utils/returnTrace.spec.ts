import { describe, expect, it } from 'vitest'
import {
  RETURN_STATUS_TEXT,
  formatReturnNodeTime,
  returnEmptyText,
  returnHeaderClass,
  returnHeaderText,
  returnHint,
  returnStatusClass,
  returnStatusText,
  sortReturnNodes,
} from './returnTrace'
import type { ReturnTraceNode, ReturnTraces } from './returnTrace'

function node(nodeTime: string, statusCode: string, location: string | null = '南阳'): ReturnTraceNode {
  return { nodeTime, statusCode, description: statusCode, location }
}

function trace(over: Partial<ReturnTraces> = {}): ReturnTraces {
  return {
    refundId: 1,
    refundNo: 'RF1',
    refundType: 2,
    company: '圆通速递',
    trackingNo: 'YT1',
    returnTime: '2026-12-22 10:00:00',
    receiveTime: null,
    received: false,
    trackable: true,
    nodes: [],
    ...over,
  }
}

describe('returnStatusText', () => {
  it('退货语境文案与发货区分开', () => {
    expect(returnStatusText('PICKED')).toBe('买家已寄出')
    expect(returnStatusText('SIGNED')).toBe('商家已签收')
    expect(returnStatusText('TRANSIT')).toBe('运输中')
    expect(returnStatusText('DELIVERING')).toBe('派送中')
    expect(returnStatusText('EXCEPTION')).toBe('异常')
  })

  it('未知与空状态回落已寄出', () => {
    expect(returnStatusText('WHAT')).toBe('已寄出')
    expect(returnStatusText(null)).toBe('已寄出')
    expect(returnStatusText(undefined)).toBe('已寄出')
    expect(Object.keys(RETURN_STATUS_TEXT)).toHaveLength(5)
  })
})

describe('returnStatusClass', () => {
  it('状态映射到样式类', () => {
    expect(returnStatusClass('PICKED')).toBe('picked')
    expect(returnStatusClass('SIGNED')).toBe('signed')
    expect(returnStatusClass('DELIVERING')).toBe('delivering')
    expect(returnStatusClass('TRANSIT')).toBe('transit')
    expect(returnStatusClass('EXCEPTION')).toBe('exception')
    expect(returnStatusClass('')).toBe('waiting')
  })
})

describe('sortReturnNodes', () => {
  it('时间倒序，最新在前', () => {
    const list = sortReturnNodes([
      node('2026-12-22 09:00:00', 'PICKED'),
      node('2026-12-22 15:00:00', 'DELIVERING'),
      node('2026-12-22 12:00:00', 'TRANSIT'),
    ])
    expect(list.map(n => n.statusCode)).toEqual(['DELIVERING', 'TRANSIT', 'PICKED'])
  })

  it('同一时间按状态优先级兜底', () => {
    const list = sortReturnNodes([
      node('2026-12-22 12:00:00', 'TRANSIT'),
      node('2026-12-22 12:00:00', 'SIGNED'),
      node('2026-12-22 12:00:00', 'EXCEPTION'),
    ])
    expect(list.map(n => n.statusCode)).toEqual(['SIGNED', 'TRANSIT', 'EXCEPTION'])
  })

  it('空入参与非法入参返回空数组，不改原数组', () => {
    expect(sortReturnNodes(null)).toEqual([])
    expect(sortReturnNodes(undefined)).toEqual([])
    const origin = [node('2026-12-22 09:00:00', 'PICKED'), node('2026-12-22 10:00:00', 'TRANSIT')]
    const sorted = sortReturnNodes(origin)
    expect(sorted).not.toBe(origin)
    expect(origin[0].statusCode).toBe('PICKED')
  })
})

describe('formatReturnNodeTime', () => {
  it('截成 MM-DD HH:mm', () => {
    expect(formatReturnNodeTime('2026-12-22T16:40:29')).toBe('12-22 16:40')
    expect(formatReturnNodeTime('2026-12-22 16:40:29')).toBe('12-22 16:40')
  })

  it('空值与非常规格式原样回落', () => {
    expect(formatReturnNodeTime(null)).toBe('')
    expect(formatReturnNodeTime('')).toBe('')
    expect(formatReturnNodeTime('unknown')).toBe('unknown')
  })
})

describe('returnHeaderText / returnHeaderClass', () => {
  it('有节点时用最新节点状态', () => {
    const t = trace({ nodes: [node('2026-12-22 09:00:00', 'PICKED'), node('2026-12-22 18:00:00', 'DELIVERING')] })
    expect(returnHeaderText(t)).toBe('派送中')
    expect(returnHeaderClass(t)).toBe('delivering')
  })

  it('无节点时回落服务端 statusText，再兜底等待买家寄出', () => {
    expect(returnHeaderText(trace({ statusText: '已寄出，等待揽收' }))).toBe('已寄出，等待揽收')
    expect(returnHeaderText(trace())).toBe('等待买家寄出')
    expect(returnHeaderText(null)).toBe('')
    expect(returnHeaderClass(trace())).toBe('waiting')
  })
})

describe('returnEmptyText', () => {
  it('区分已收货 / 不可查 / 等揽收', () => {
    expect(returnEmptyText(trace({ received: true }))).toBe('商家已收货，退货完成')
    expect(returnEmptyText(trace({ trackable: false, statusText: '尚未填写退货单号' }))).toBe(
      '尚未填写退货单号',
    )
    expect(returnEmptyText(trace({ trackable: false }))).toBe('买家尚未寄出')
    expect(returnEmptyText(trace())).toBe('已寄出，等待快递揽收后更新')
    expect(returnEmptyText(null)).toBe('暂无退货物流')
  })
})

describe('returnHint', () => {
  it('终态与不可查各有说明', () => {
    expect(returnHint(trace({ received: true }))).toBe('商家已收货，退货轨迹不再更新')
    expect(returnHint(trace({ trackable: false }))).toBe('买家填写退货单号并寄出后才有轨迹')
    expect(returnHint(trace())).toBe('退货轨迹随物流进度自动更新')
    expect(returnHint(null)).toBe('买家填写退货单号并寄出后才有轨迹')
  })
})
