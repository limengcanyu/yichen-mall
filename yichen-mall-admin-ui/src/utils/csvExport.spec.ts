import { describe, expect, it } from 'vitest'
import {
  CSV_MAX_BYTES,
  checkCsvFile,
  fallbackExportName,
  fileNameFromDisposition,
  prettyBytes,
} from './csvExport'

describe('fileNameFromDisposition', () => {
  it('解析普通 filename', () => {
    expect(fileNameFromDisposition('attachment; filename="spus-20261223-1530.csv"')).toBe('spus-20261223-1530.csv')
    expect(fileNameFromDisposition('attachment; filename=plain.csv')).toBe('plain.csv')
  })

  it('优先解析 RFC 5987 的 filename*', () => {
    expect(fileNameFromDisposition("attachment; filename*=UTF-8''%E5%95%86%E5%93%81.csv")).toBe('商品.csv')
  })

  it('编码非法时退回原始串，空值返回 null', () => {
    expect(fileNameFromDisposition("attachment; filename*=UTF-8''%E5%95")).toBe('%E5%95')
    expect(fileNameFromDisposition('attachment')).toBeNull()
    expect(fileNameFromDisposition(null)).toBeNull()
    expect(fileNameFromDisposition('')).toBeNull()
  })
})

describe('fallbackExportName', () => {
  it('按本地时间生成 spus-yyyyMMdd-HHmm.csv', () => {
    expect(fallbackExportName(new Date(2026, 11, 23, 15, 30))).toBe('spus-20261223-1530.csv')
    expect(fallbackExportName(new Date(2026, 0, 5, 9, 7))).toBe('spus-20260105-0907.csv')
  })
})

describe('prettyBytes', () => {
  it('按量级换算', () => {
    expect(prettyBytes(0)).toBe('0 B')
    expect(prettyBytes(-1)).toBe('0 B')
    expect(prettyBytes(512)).toBe('512 B')
    expect(prettyBytes(2048)).toBe('2.0 KB')
    expect(prettyBytes(CSV_MAX_BYTES)).toBe('2.00 MB')
  })

  it('非法输入按 0 B', () => {
    expect(prettyBytes(Number.NaN)).toBe('0 B')
    expect(prettyBytes(Number.POSITIVE_INFINITY)).toBe('0 B')
  })
})

describe('checkCsvFile', () => {
  it('通过：.csv 且未超限', () => {
    expect(checkCsvFile({ name: 'goods.CSV', size: 1024 })).toBeNull()
  })

  it('拒绝非 csv 扩展名', () => {
    expect(checkCsvFile({ name: 'goods.xlsx', size: 1024 })).toContain('只支持 .csv')
    expect(checkCsvFile({ name: '', size: 1 })).toContain('只支持 .csv')
  })

  it('拒绝超限文件并给出实际体积', () => {
    const message = checkCsvFile({ name: 'goods.csv', size: CSV_MAX_BYTES + 1 })
    expect(message).toContain('不能超过 2.00 MB')
    expect(message).toContain('2.00 MB')
  })

  it('自定义上限生效', () => {
    expect(checkCsvFile({ name: 'goods.csv', size: 2048 }, 1024)).toContain('不能超过 1.0 KB')
  })
})
