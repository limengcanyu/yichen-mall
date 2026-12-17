/** 运营位无配图时的兜底渐变（与管理端预览、买家前台保持一致） */
export const BANNER_GRADIENTS = [
  'linear-gradient(135deg,#6366f1,#4338ca)',
  'linear-gradient(135deg,#f97316,#ef4444)',
  'linear-gradient(135deg,#0ea5e9,#2563eb)',
  'linear-gradient(135deg,#10b981,#059669)',
  'linear-gradient(135deg,#ec4899,#db2777)',
]

/** 按下标取渐变，越界循环，保证任意条数都有底色 */
export function previewBg(index: number): string {
  if (!Number.isFinite(index) || index < 0) return BANNER_GRADIENTS[0]
  return BANNER_GRADIENTS[index % BANNER_GRADIENTS.length]
}
