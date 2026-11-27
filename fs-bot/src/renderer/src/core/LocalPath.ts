/**
 * 链接 / 图片地址 → 本机路径：本机路径返回原样的路径，外部地址返回空串。
 *
 * 认三种写法：`file:///D:/a/b.md`、Windows 盘符与 UNC 共享（`D:\a\b.md`、`\\server\share\a.md`）、
 * 其余不带协议的（`src/App.vue`，按工作区目录解析）。带协议的一律不算本机路径——http(s)、mailto
 * 与知识库图片的 kb: 都走各自那条路。
 *
 * 文件链接（`FileActionUtil.localPath`）与正文图片（`core/Markdown.ts` 的本机图片识别）共用这一处，
 * 免得两边的路径口径各算一遍、慢慢对不上。
 */
export function localPath(href: string): string {
  const value = String(href ?? '').trim()
  if (!value || value.startsWith('#')) return ''
  // 盘符与 UNC 长得也像「协议 + 冒号」，先单独认下来，否则会被下面的协议判断筛掉
  if (/^[a-z]:[\\/]/i.test(value) || value.startsWith('\\\\')) return value
  if ('file:' === value.slice(0, 5).toLowerCase()) {
    try {
      // file:///D:/a/b.md → /D:/a/b.md：去掉开头那个斜杠才是 Windows 认得的形式
      const path = decodeURIComponent(new URL(value).pathname)
      return /^\/[a-z]:/i.test(path) ? path.slice(1) : path
    } catch {
      return ''
    }
  }
  return /^[a-z][a-z0-9+.-]*:/i.test(value) ? '' : value
}

/**
 * 正文里直接显示的绝对路径：模型经常把路径写成普通文本或行内代码，而不是 Markdown 链接。
 * 从光标所在文本节点里取出包含该位置的一段，交给上面的 localPath 统一归一。
 *
 * 路径可以含空格与中文；遇到引号、括号或常见中英文句读即收住，尾部空白与标点再去掉。
 * URL 前面的协议片段不认（`https://` 里的 `s:/` 不会当成盘符）。
 */
const DISPLAY_PATH_START =
  /(?<![\p{L}\p{N}])(?:file:\/\/\/[A-Za-z]:[\\/]|file:\/\/\/|[A-Za-z]:[\\/]|\\\\|(?<![\p{L}\p{N}:/\\])\/(?!\/))/giu
const DISPLAY_PATH_STOP = new Set('\r\n"\'`<>|?*（）()【】[],，；;：:！!？?。、')
const DISPLAY_PATH_TAIL = /[\s.,，。；;：:！!？?、]+$/u
const DISPLAY_PATH_FILE_TAIL = /\.[A-Za-z0-9]{1,12}(?=\s|$)/g

export interface LocalPathMatch {
  /** 原文中的起止位置，右端不含 */
  start: number
  end: number
  /** 归一后的本机路径 */
  path: string
}

export function localPathsInText(text: string): LocalPathMatch[] {
  const value = String(text ?? '')
  if (!value) return []
  const starts = Array.from(value.matchAll(DISPLAY_PATH_START))
  const matches: LocalPathMatch[] = []
  starts.forEach((match, index) => {
    const start = match.index ?? 0
    const nextStart = starts[index + 1]?.index ?? value.length
    let end = start + match[0].length
    for (const char of value.slice(end, nextStart)) {
      if (DISPLAY_PATH_STOP.has(char)) break
      end += char.length
    }
    const candidate = value.slice(start, end)
    let raw = candidate.replace(DISPLAY_PATH_TAIL, '')
    // 文件名后缀后若跟着空格和说明文字，只取到后缀，避免把后面的句子一起包进悬停区域。
    const fileTail = Array.from(raw.matchAll(DISPLAY_PATH_FILE_TAIL)).at(-1)
    if (fileTail?.index !== undefined) raw = raw.slice(0, fileTail.index + fileTail[0].length)
    const path = localPath(raw)
    if (path) matches.push({ start, end: start + raw.length, path })
  })
  return matches
}

export function localPathAt(text: string, offset: number): string {
  const value = String(text ?? '')
  if (!value || offset < 0 || offset > value.length) return ''
  const match = localPathsInText(value).find((item) => offset >= item.start && offset <= item.end)
  return match?.path ?? ''
}
