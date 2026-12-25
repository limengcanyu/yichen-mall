/**
 * 供应商主数据与补货拆单的展示口径（M57）。
 *
 * 纯函数集中在这里：页面只负责取数，文案/校验/标签口径只有一份，单测直接覆盖本文件。
 */
import type { ReplenishCreatedOrder, SupplierRow } from '../api'

/** 手填编码允许的字符：2~32 位字母/数字/下划线/中划线，且以字母或数字开头（与后端一致）。 */
export const SUPPLIER_CODE_PATTERN = /^[A-Z0-9][A-Z0-9_-]{1,31}$/

/** 系统自动号段 `SUP+数字`，手填不得占用（`SUP001` 也算）。 */
export const RESERVED_SUPPLIER_CODE = /^SUP\d+$/

/** 去空白并转大写：后端也会归一，前端先转是为了校验结果与落库值一致。 */
export function normalizeSupplierCode(raw: string | null | undefined): string {
  return (raw ?? '').trim().toUpperCase()
}

/**
 * 编码校验：空表示「自动生成」，不报错；其余返回中文错误消息，无错返回空串。
 */
export function validateSupplierCode(raw: string | null | undefined): string {
  const code = normalizeSupplierCode(raw)
  if (!code) return ''
  if (code.length > 32) return '编码最多 32 位'
  if (!SUPPLIER_CODE_PATTERN.test(code)) {
    return '只能是 2~32 位字母、数字、下划线或中划线，且以字母或数字开头'
  }
  if (RESERVED_SUPPLIER_CODE.test(code)) {
    return 'SUP+数字 是系统自动号段，请换一个'
  }
  return ''
}

/** 列表与下拉里的供应商名：未指定时统一显示「未指定供应商」。 */
export function supplierLabel(name: string | null | undefined): string {
  const value = (name ?? '').trim()
  return value || '未指定供应商'
}

export function supplierStatusText(status: number | null | undefined): string {
  return status === 0 ? '停用' : '启用'
}

/** el-tag 的 type：停用用 info，避免和错误色混淆。 */
export function supplierTagType(status: number | null | undefined): 'success' | 'info' {
  return status === 0 ? 'info' : 'success'
}

/**
 * SKU / 补货行上的供应商展示文本：未指定 → 「未指定」，停用 → 追加「· 已停用」。
 * 停用只做提示，补货仍会照常生成（货还得补，只是该找备用供应商）。
 */
export function skuSupplierText(row: {
  supplierName?: string | null
  supplierInactive?: boolean | null
}): string {
  const base = supplierLabel(row.supplierName)
  return row.supplierInactive ? `${base} · 已停用` : base
}

/** 补货行是否要打「供应商已停用」的警告样式。 */
export function skuSupplierWarn(row: { supplierInactive?: boolean | null }): boolean {
  return row.supplierInactive === true
}

/** 拆单摘要：`2 张 · 华东数码供应链 / 未指定供应商`，只有一张时返回空串（列表不占位）。 */
export function splitSummary(orders: ReplenishCreatedOrder[] | null | undefined): string {
  if (!orders || orders.length <= 1) return ''
  return `${orders.length} 张 · ${orders.map(order => supplierLabel(order.supplierName)).join(' / ')}`
}

/**
 * el-option 的 `label`（选中后回填到输入框的那串）：只放名称，
 * SKU 行的列宽装不下「编码 · 名称」，编码放在下拉项内部展示。
 */
export function supplierSelectLabel(row: Pick<SupplierRow, 'name' | 'status'>): string {
  return `${row.name}${row.status === 0 ? '（已停用）' : ''}`
}

/** 下拉项内部的完整文案：编码 + 名称，停用的追加标记（仍可选中，历史关系要能保留）。 */
export function supplierOptionLabel(row: Pick<SupplierRow, 'code' | 'name' | 'status'>): string {
  const code = row.code ? `${row.code} · ` : ''
  return `${code}${row.name}${row.status === 0 ? '（已停用）' : ''}`
}
