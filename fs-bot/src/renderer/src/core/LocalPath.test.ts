import { describe, expect, it } from 'vitest'
import { localPathAt, localPathsInText } from './LocalPath'

describe('localPathAt', () => {
  it('recognizes a Windows path displayed as plain text', () => {
    const text = 'PPT 已生成：C:\\Users\\Ouyang\\Desktop\\汇报.pptx（16:9，可直接编辑）。'
    expect(localPathAt(text, text.indexOf('Ouyang'))).toBe('C:\\Users\\Ouyang\\Desktop\\汇报.pptx')
  })

  it('keeps spaces and Chinese characters inside a path', () => {
    const text = '结果保存在 D:\\项目 文件\\最终 报告.pptx，请查收。'
    expect(localPathAt(text, text.indexOf('最终'))).toBe('D:\\项目 文件\\最终 报告.pptx')
  })

  it('recognizes UNC and file URLs without the offset requirement leaking', () => {
    const unc = '已写入 \\\\server\\share\\报告.docx '
    const file = '位置 file:///D:/project/a.md'
    expect(localPathAt(unc, unc.indexOf('share'))).toBe('\\\\server\\share\\报告.docx')
    expect(localPathAt(file, file.indexOf('project'))).toBe('D:/project/a.md')
  })

  it('recognizes macOS and Linux absolute paths', () => {
    const mac = '报告保存在 /Users/Ouyang/Documents/项目 文件/最终报告.pptx，请查收。'
    const linux = '日志位于 /var/log/my app/output.log'
    const file = '位置 file:///Users/Ouyang/Documents/report.md'
    expect(localPathAt(mac, mac.indexOf('Documents'))).toBe(
      '/Users/Ouyang/Documents/项目 文件/最终报告.pptx'
    )
    expect(localPathAt(linux, linux.indexOf('output.log'))).toBe('/var/log/my app/output.log')
    expect(localPathAt(file, file.indexOf('Documents'))).toBe('/Users/Ouyang/Documents/report.md')
  })

  it('does not treat web URLs or unrelated text as local paths', () => {
    const text = '参考 https://example.com/s:/project/a.md'
    expect(localPathAt(text, text.indexOf('example'))).toBe('')
    expect(localPathAt('参考 https://example.com/Users/foo/a.md', 28)).toBe('')
    expect(localPathAt('没有文件路径', 2)).toBe('')
  })

  it('returns every displayed path with the exact source range', () => {
    const text = 'D:\\a\\one.md 和 \\\\server\\share\\two.md'
    const matches = localPathsInText(text)
    expect(matches.map((item) => item.path)).toEqual(['D:\\a\\one.md', '\\\\server\\share\\two.md'])
    expect(matches.map((item) => text.slice(item.start, item.end))).toEqual([
      'D:\\a\\one.md',
      '\\\\server\\share\\two.md'
    ])
  })
})
