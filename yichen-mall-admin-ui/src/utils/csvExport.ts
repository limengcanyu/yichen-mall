/**
 * 商品批量导入导出的前端纯逻辑（M44）。
 *
 * 后端口径：`GET /admin/spus/export` 返回 text/csv（带 UTF-8 BOM），文件名走 Content-Disposition；
 * 导入单文件 ≤2MB、只收 .csv。这里只做「文件名解析 / 体积换算 / 上传前校验」这类可单测的判断。
 */

/** 后端不允许的导入体积上限（与 SpuImportService 的 2MB 保持一致）。 */
export const CSV_MAX_BYTES = 2 * 1024 * 1024

/**
 * 从 Content-Disposition 取文件名：优先 RFC 5987 的 `filename*=UTF-8''xxx`，其次 `filename="xxx"`。
 * 取不到返回 null，由调用方兜底。
 */
export function fileNameFromDisposition(disposition?: string | null): string | null {
  if (!disposition) {
    return null
  }
  const encoded = /filename\*=UTF-8''([^;]+)/i.exec(disposition)
  if (encoded && encoded[1]) {
    const raw = encoded[1].trim()
    try {
      return decodeURIComponent(raw)
    } catch {
      return raw
    }
  }
  const plain = /filename="?([^";]+)"?/i.exec(disposition)
  const name = plain && plain[1] ? plain[1].trim() : ''
  return name || null
}

/** 兜底文件名：`spus-20261223-1530.csv`（后端没给 Content-Disposition 时用）。 */
export function fallbackExportName(now: Date = new Date()): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  const date = `${now.getFullYear()}${pad(now.getMonth() + 1)}${pad(now.getDate())}`
  const time = `${pad(now.getHours())}${pad(now.getMinutes())}`
  return `spus-${date}-${time}.csv`
}

/** 字节数转可读体积，用于「已选文件」提示。 */
export function prettyBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) {
    return '0 B'
  }
  if (bytes < 1024) {
    return `${bytes} B`
  }
  if (bytes < 1024 * 1024) {
    return `${(bytes / 1024).toFixed(1)} KB`
  }
  return `${(bytes / 1024 / 1024).toFixed(2)} MB`
}

/**
 * 上传前的本地校验：返回错误文案，通过返回 null。
 * 只查「扩展名 + 体积」这两条不需要读文件内容的规则，行数/表头交给后端预览。
 */
export function checkCsvFile(file: { name: string; size: number }, maxBytes: number = CSV_MAX_BYTES): string | null {
  const name = (file.name || '').toLowerCase()
  if (!name.endsWith('.csv')) {
    return '只支持 .csv 文件，请先另存为 CSV 再上传'
  }
  if (file.size > maxBytes) {
    return `文件不能超过 ${prettyBytes(maxBytes)}，当前 ${prettyBytes(file.size)}`
  }
  return null
}

/** 触发浏览器下载（Blob → a[download] → click → 释放 URL）。 */
export function saveBlob(blob: Blob, fileName: string): void {
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = fileName
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  URL.revokeObjectURL(url)
}
