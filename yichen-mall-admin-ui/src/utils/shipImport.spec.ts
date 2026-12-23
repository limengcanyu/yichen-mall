import { describe, expect, it } from 'vitest'
import type { ShipImportReport, ShipImportResult, ShipImportRow } from './shipImport'
import {
  shipButtonText,
  shipCanExecute,
  shipItemText,
  shipPreviewCards,
  shipPreviewSentence,
  shipResultCards,
  shipResultMessage,
  shipResultSentence,
  shipResultTone,
  shipRowTone,
  shipRowVerdict,
} from './shipImport'

function row(patch: Partial<ShipImportRow> = {}): ShipImportRow {
  return {
    line: 2,
    orderNo: 'Y202612231809515127700010',
    company: '顺丰速运',
    trackingNo: 'SF1234567890',
    valid: true,
    message: '',
    orderId: 12,
    orderStatus: 1,
    statusText: '待发货',
    itemCount: 3,
    shippedItemCount: 0,
    ...patch,
  }
}

function report(rows: ShipImportRow[]): ShipImportReport {
  const valid = rows.filter(r => r.valid).length
  return {
    total: rows.length,
    valid,
    invalid: rows.length - valid,
    totalItems: rows.filter(r => r.valid).reduce((sum, r) => sum + (r.itemCount ?? 0), 0),
    rows,
  }
}

describe('shipPreviewCards', () => {
  it('四张卡按「数据行/可发货/有问题/合计件数」排列', () => {
    const cards = shipPreviewCards(report([row(), row({ valid: false, orderId: 13, itemCount: 2 })]))
    expect(cards.map(c => c.label)).toEqual(['数据行', '可发货', '有问题', '合计件数'])
    expect(cards.map(c => c.value)).toEqual(['2', '1', '1', '3'])
  })

  it('有问题时误差卡标红，无问题为中性', () => {
    expect(shipPreviewCards(report([row()]))[2].tone).toBe('neutral')
    expect(shipPreviewCards(report([row({ valid: false })])).length).toBe(4)
    expect(shipPreviewCards(null).map(c => c.value)).toEqual(['0', '0', '0', '0'])
  })
})

describe('shipCanExecute', () => {
  it('有一行可发货就允许执行（其余行会被跳过）', () => {
    expect(shipCanExecute(report([row(), row({ valid: false })]))).toBe(true)
  })

  it('一行都不可发货、或没有数据行时禁用', () => {
    expect(shipCanExecute(report([row({ valid: false })]))).toBe(false)
    expect(shipCanExecute(null)).toBe(false)
  })
})

describe('shipRowTone', () => {
  it('可发货为 ok', () => {
    expect(shipRowTone(row())).toBe('ok')
  })

  it('订单存在但状态不符是 skip（点进详情可核实）', () => {
    expect(shipRowTone(row({ valid: false, orderId: 12 }))).toBe('skip')
  })

  it('订单不存在/订单号填错是 bad（必须改表）', () => {
    expect(shipRowTone(row({ valid: false, orderId: null }))).toBe('bad')
  })
})

describe('shipRowVerdict', () => {
  it('可发货行给固定文案，不看后端 message', () => {
    expect(shipRowVerdict(row({ message: 'xxx' }))).toBe('可发货')
  })

  it('不可发货行原样给后端原因，缺失时兜底', () => {
    expect(shipRowVerdict(row({ valid: false, message: '已部分发货，请在订单详情继续追加包裹' })))
      .toBe('已部分发货，请在订单详情继续追加包裹')
    expect(shipRowVerdict(row({ valid: false, message: '  ' }))).toBe('不可发货')
  })
})

describe('shipItemText', () => {
  it('未发货只显示总数，部分发货显示 已发/总数', () => {
    expect(shipItemText(row())).toBe('3 件')
    expect(shipItemText(row({ itemCount: 3, shippedItemCount: 1 }))).toBe('1/3 件')
  })

  it('件数缺失给破折号', () => {
    expect(shipItemText({})).toBe('—')
  })
})

describe('shipPreviewSentence', () => {
  it('全部可发货', () => {
    expect(shipPreviewSentence(report([row(), row()]))).toBe('2 行全部可发货，共 6 件')
  })

  it('部分可发货时说明跳过行数', () => {
    expect(shipPreviewSentence(report([row(), row({ valid: false })])))
      .toBe('1 行可发货（共 3 件），另 1 行会被跳过')
  })

  it('全不可发货与空文件', () => {
    expect(shipPreviewSentence(report([row({ valid: false })]))).toBe('1 行都不满足发货条件，改好表格再上传')
    expect(shipPreviewSentence(null)).toBe('文件里没有可发货的数据行')
  })
})

describe('shipButtonText', () => {
  it('按可发货行数生成按钮文案', () => {
    expect(shipButtonText(report([row(), row()]))).toBe('发货 2 单')
    expect(shipButtonText(null)).toBe('发货')
  })
})

describe('执行结果三分', () => {
  const result: ShipImportResult = {
    requested: 3,
    succeeded: 1,
    skipped: 1,
    failed: 1,
    items: [
      { orderNo: 'Y1', orderId: 1, result: 'SUCCESS', statusAfter: 2, message: '已发货（3 件）' },
      { orderNo: 'Y2', orderId: 2, result: 'SKIPPED', statusAfter: 3, message: '订单当前状态为「已完成」，不可发货' },
      { orderNo: 'Y3', orderId: null, result: 'FAILED', statusAfter: null, message: '订单不存在：Y3' },
    ],
  }

  it('三分卡按 已发货/跳过/失败 排列', () => {
    expect(shipResultCards(result).map(c => c.label)).toEqual(['已发货', '跳过', '失败'])
    expect(shipResultCards(result).map(c => c.value)).toEqual(['1', '1', '1'])
  })

  it('色调区分三种结果', () => {
    expect(shipResultTone('SUCCESS')).toBe('new')
    expect(shipResultTone('SKIPPED')).toBe('warn')
    expect(shipResultTone('FAILED')).toBe('error')
  })

  it('逐行说明优先给后端文案，缺失时退回结果码', () => {
    expect(shipResultMessage(result.items[0])).toBe('已发货（3 件）')
    expect(shipResultMessage({ result: 'FAILED', message: '  ' })).toBe('FAILED')
    expect(shipResultMessage(null)).toBe('—')
  })

  it('汇总句只列非零项', () => {
    expect(shipResultSentence(result)).toBe('3 单中 1 单已发货，1 单跳过，1 单失败')
    expect(shipResultSentence({ requested: 2, succeeded: 2, skipped: 0, failed: 0, items: [] }))
      .toBe('2 单中 2 单已发货')
    expect(shipResultSentence(null)).toBe('发货完成')
  })
})
