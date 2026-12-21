import { describe, expect, it } from 'vitest'
import {
  latestTraceNode,
  packageTraceOf,
  traceEmptyText,
  traceHint,
  traceNodes,
  traceStatusClass,
  traceStatusText,
  traceSummary,
  traceSummaryClass,
  traceTimeText,
  type PackageTrace,
  type TraceNode,
} from './shipTrace'

function node(time: string, code: string, desc = code): TraceNode {
  return { nodeTime: time, statusCode: code, description: desc, location: '郑州' }
}

function pack(over: Partial<PackageTrace> = {}): PackageTrace {
  return {
    seq: 1,
    company: '顺丰速运',
    trackingNo: 'SF1234567890',
    shipTime: '2026-12-21T10:00:00',
    nodes: [],
    ...over,
  }
}

describe('shipTrace 状态文案', () => {
  it('覆盖五种状态与兜底', () => {
    expect(traceStatusText('PICKED')).toBe('已揽收')
    expect(traceStatusText('TRANSIT')).toBe('运输中')
    expect(traceStatusText('DELIVERING')).toBe('派送中')
    expect(traceStatusText('SIGNED')).toBe('已签收')
    expect(traceStatusText('EXCEPTION')).toBe('异常')
    expect(traceStatusText('UNKNOWN')).toBe('已发货')
    expect(traceStatusText(null)).toBe('已发货')
  })

  it('样式类名与状态一一对应', () => {
    expect(traceStatusClass('SIGNED')).toBe('signed')
    expect(traceStatusClass('DELIVERING')).toBe('delivering')
    expect(traceStatusClass(undefined)).toBe('waiting')
  })
})

describe('shipTrace 节点排序', () => {
  it('按时间倒序且不改入参', () => {
    const raw = [
      node('2026-12-21T09:00:00', 'DELIVERING'),
      node('2026-12-20T12:00:00', 'TRANSIT'),
      node('2026-12-22T09:00:00', 'SIGNED'),
    ]
    const sorted = traceNodes(raw)
    expect(sorted.map(n => n.statusCode)).toEqual(['SIGNED', 'DELIVERING', 'TRANSIT'])
    expect(raw[0].statusCode).toBe('DELIVERING')
  })

  it('同一时间按签收 > 派送中 > 运输中 > 已揽收 > 异常', () => {
    const time = '2026-12-21T09:00:00'
    const sorted = traceNodes([
      node(time, 'PICKED'),
      node(time, 'EXCEPTION'),
      node(time, 'SIGNED'),
      node(time, 'TRANSIT'),
      node(time, 'DELIVERING'),
    ])
    expect(sorted.map(n => n.statusCode)).toEqual([
      'SIGNED',
      'DELIVERING',
      'TRANSIT',
      'PICKED',
      'EXCEPTION',
    ])
  })

  it('空值与非数组安全', () => {
    expect(traceNodes(null)).toEqual([])
    expect(traceNodes(undefined as any)).toEqual([])
    expect(latestTraceNode([])).toBeNull()
  })

  it('latestTraceNode 取最新一条', () => {
    expect(
      latestTraceNode([
        node('2026-12-21T09:00:00', 'DELIVERING'),
        node('2026-12-20T12:00:00', 'TRANSIT'),
      ])?.statusCode,
    ).toBe('DELIVERING')
  })
})

describe('shipTrace 时间格式', () => {
  it('ISO 转 MM-DD HH:mm', () => {
    expect(traceTimeText('2026-12-21T13:01:00')).toBe('12-21 13:01')
    expect(traceTimeText('2026-12-21 13:01:00')).toBe('12-21 13:01')
  })

  it('空值与非标准格式回退原文', () => {
    expect(traceTimeText(null)).toBe('')
    expect(traceTimeText('刚刚')).toBe('刚刚')
  })
})

describe('shipTrace 包裹摘要', () => {
  it('有节点时取最新节点文案', () => {
    const p = pack({ nodes: [node('2026-12-21T09:00:00', 'SIGNED')], signed: true })
    expect(traceSummary(p)).toBe('已签收')
    expect(traceSummaryClass(p)).toBe('signed')
  })

  it('无节点时回退服务端状态或等待揽收', () => {
    expect(traceSummary(pack())).toBe('已发货，等待揽收')
    expect(traceSummary(pack({ statusText: '已揽收' }))).toBe('已揽收')
    expect(traceSummary(pack({ shipTime: null }))).toBe('待发货')
  })

  it('历史订单固定文案', () => {
    const legacy = pack({ legacy: true, nodes: [] })
    expect(traceSummary(legacy)).toBe('历史订单，暂无轨迹')
    expect(traceEmptyText(legacy)).toContain('历史订单')
    expect(traceHint(legacy)).toContain('仅保留承运商')
  })

  it('空态与底部提示区分已签收', () => {
    expect(traceEmptyText(pack())).toContain('揽收后会自动更新')
    expect(traceHint(pack({ signed: true }))).toContain('不再更新')
    expect(traceHint(pack())).toContain('自动更新')
  })

  it('按序号取包裹，找不到回退第一个', () => {
    const list = [pack({ seq: 1 }), pack({ seq: 2 })]
    expect(packageTraceOf(list, 2)?.seq).toBe(2)
    expect(packageTraceOf(list, 9)?.seq).toBe(1)
    expect(packageTraceOf([], 1)).toBeNull()
  })
})
