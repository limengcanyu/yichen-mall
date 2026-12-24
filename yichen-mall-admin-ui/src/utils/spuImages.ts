/**
 * 商品相册与详情图（M49）的前端纯逻辑。
 *
 * 与后端 `SpuImageService` 同一套口径：相册 ≤ 9 张、详情图 ≤ 20 张，
 * 地址需以 `http://`、`https://` 或 `/` 开头、单条 ≤ 512 字符、组内不重复。
 * 前端这套只用于「即时提示与禁用上传位」，**服务端仍是权威**（后端会再校验一遍）。
 */

export type ImageKind = 'album' | 'detail'

/** 相册上限：H5 轮播指示点超过 9 个就看不清了 */
export const MAX_ALBUM = 9
/** 详情图上限 */
export const MAX_DETAIL = 20
/** 单条地址上限，与 pms_spu_image.url 一致 */
export const MAX_URL_LENGTH = 512

export function maxOf(kind: ImageKind): number {
  return kind === 'detail' ? MAX_DETAIL : MAX_ALBUM
}

export function labelOf(kind: ImageKind): string {
  return kind === 'detail' ? '详情图' : '相册'
}

/** 还能不能再加一张（达到上限即 false，上传位应当隐藏或禁用） */
export function canAdd(kind: ImageKind, list: readonly string[]): boolean {
  return list.length < maxOf(kind)
}

/**
 * 校验单条地址，返回错误文案；合法返回 null。
 * 与后端 `SpuImageService.validate` 的文案保持一致，避免前后端提示两套话术。
 */
export function validateUrl(url: string): string | null {
  const value = (url ?? '').trim()
  if (!value) return '图片地址不能为空'
  if (value.length > MAX_URL_LENGTH) return `图片地址过长（最多 ${MAX_URL_LENGTH} 字符）`
  if (!value.startsWith('http://') && !value.startsWith('https://') && !value.startsWith('/')) {
    return '图片地址需以 http://、https:// 或 / 开头'
  }
  return null
}

/**
 * 追加一张图片：去空白、校验、去重、查上限。任何一步不过都**原样返回**（调用方不写入），
 * 并给出原因，避免「传了没加进去但界面没提示」。
 */
export function addImage(
  kind: ImageKind,
  list: readonly string[],
  url: string,
): { list: string[]; error: string | null } {
  const value = (url ?? '').trim()
  const invalid = validateUrl(value)
  if (invalid) return { list: [...list], error: invalid }
  if (list.includes(value)) {
    return { list: [...list], error: `${labelOf(kind)}内有重复图片：${value}` }
  }
  if (!canAdd(kind, list)) {
    return { list: [...list], error: `${labelOf(kind)}最多 ${maxOf(kind)} 张` }
  }
  return { list: [...list, value], error: null }
}

/** 删除第 index 张；越界返回原列表副本 */
export function removeImage(list: readonly string[], index: number): string[] {
  if (index < 0 || index >= list.length) return [...list]
  return [...list.slice(0, index), ...list.slice(index + 1)]
}

/**
 * 移动第 index 张：`delta` 为 -1 上移 / 1 下移。越界或非法 delta 返回原列表副本。
 * 顺序即买家看到的顺序，服务端不重排，所以这里必须与数组顺序一致。
 */
export function moveImage(list: readonly string[], index: number, delta: -1 | 1): string[] {
  const target = index + delta
  if (index < 0 || index >= list.length || target < 0 || target >= list.length) {
    return [...list]
  }
  const next = [...list]
  const [moved] = next.splice(index, 1)
  next.splice(target, 0, moved)
  return next
}

/**
 * 上传位下方的提示文案。
 */
export function uploadTip(kind: ImageKind, list: readonly string[]): string {
  const max = maxOf(kind)
  const label = labelOf(kind)
  if (!list.length) return `选填，最多 ${max} 张，第一张作为${kind === 'album' ? '封面' : '首图'}`
  if (list.length >= max) return `已满 ${max} 张，删除后可再上传`
  return `已上传 ${list.length}/${max} 张`
}

/**
 * 买家侧轮播用图：相册非空就用相册，否则用主图单张，都没有返回空数组。
 * H5 详情页据此决定「轮播 / 单图 / 首字占位」三种形态，与后端「不造数据」的约定配套。
 */
export function galleryOf(mainImage: string | null | undefined, images: readonly string[] | null | undefined): string[] {
  if (images && images.length) return [...images]
  const main = (mainImage ?? '').trim()
  return main ? [main] : []
}
