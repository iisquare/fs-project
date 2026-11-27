import { describe, expect, it } from 'vitest'
import { imageTitle } from './ImageTitle'

describe('imageTitle', () => {
  it('uses the image name as the normal title', () => {
    expect(imageTitle('架构图')).toBe('架构图')
  })

  it('appends the concrete error after the image name', () => {
    expect(imageTitle('架构图', '图片加载失败')).toBe('架构图：图片加载失败')
    expect(imageTitle('截图', '图片不可用或没有访问权限')).toBe('截图：图片不可用或没有访问权限')
  })

  it('falls back to a generic image name', () => {
    expect(imageTitle('', '图片加载失败')).toBe('图片：图片加载失败')
  })
})
