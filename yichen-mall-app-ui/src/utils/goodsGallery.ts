/**
 * 商品相册与图文详情（M49）在买家侧的取图口径。
 *
 * 后端只负责「存了什么就返回什么」——相册为空时不造数据，所以「相册 → 主图 → 首字占位」
 * 这条回退链只在前端存在一份，就是本文件。管理端编辑表单另有一套 `spuImages.ts`（含上限与排序），
 * 两个前端各自独立、不跨包共享。
 */

/** 顶部轮播用图：相册非空用相册，否则主图单张，都没有返回空数组 */
export function galleryOf(
  mainImage?: string | null,
  images?: readonly string[] | null,
): string[] {
  const album = (images ?? []).map(url => (url ?? '').trim()).filter(Boolean)
  if (album.length) return album
  const main = (mainImage ?? '').trim()
  return main ? [main] : []
}

/** 「商品详情」区的竖排长图：详情图非空用详情图，否则回退主图，都没有返回空数组 */
export function detailGalleryOf(
  mainImage?: string | null,
  detailImages?: readonly string[] | null,
): string[] {
  const detail = (detailImages ?? []).map(url => (url ?? '').trim()).filter(Boolean)
  if (detail.length) return detail
  const main = (mainImage ?? '').trim()
  return main ? [main] : []
}

/**
 * 轮播角标文案：多于一张才显示 `当前/总数`，单图返回空串（Vant 自带的小圆点对单图没意义）。
 */
export function galleryCountText(index: number, total: number): string {
  if (total <= 1) return ''
  const current = Math.min(Math.max(index, 0), total - 1) + 1
  return `${current}/${total}`
}

/** 图全挂时与无图时的占位字：取商品名首字 */
export function firstCharOf(name?: string | null): string {
  const value = (name ?? '').trim()
  return value ? value.slice(0, 1) : '商'
}
