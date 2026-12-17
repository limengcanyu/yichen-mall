import { describe, expect, it } from 'vitest'
import { BANNER_GRADIENTS, previewBg } from './bannerPreview'

describe('previewBg', () => {
  it('按下标取渐变', () => {
    expect(previewBg(0)).toBe(BANNER_GRADIENTS[0])
    expect(previewBg(2)).toBe(BANNER_GRADIENTS[2])
  })

  it('越界循环而不是返回空', () => {
    expect(previewBg(BANNER_GRADIENTS.length)).toBe(BANNER_GRADIENTS[0])
    expect(previewBg(BANNER_GRADIENTS.length * 2 + 1)).toBe(BANNER_GRADIENTS[1])
  })

  it('非法下标回退第一个渐变', () => {
    expect(previewBg(-1)).toBe(BANNER_GRADIENTS[0])
    expect(previewBg(Number.NaN)).toBe(BANNER_GRADIENTS[0])
  })
})
