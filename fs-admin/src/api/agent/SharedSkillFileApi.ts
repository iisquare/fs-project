import api from '@/core/Api'
import base from './Api'
import { useUserStore } from '@/stores/user'

function downloadFilename(disposition: string, fallback: string): string {
  const encoded = /filename\*=UTF-8''([^;]+)/i.exec(disposition)?.[1]
  if (encoded) {
    try {
      return decodeURIComponent(encoded)
    } catch {
      // 继续使用普通 filename 或兜底名称
    }
  }
  const quoted = /filename="([^"]+)"/i.exec(disposition)?.[1]
  return quoted || fallback
}

async function requestDownload(url: string, path: string, fallback: string) {
  const user = useUserStore()
  try {
    const response = await api.$axios.get(url, {
      params: { path },
      responseType: 'blob',
      headers: {
        Accept: 'application/octet-stream, application/zip, application/json',
        ...(user.info.token ? { 'X-Auth-Token': user.info.token } : {})
      }
    })
    const contentType = String((response.headers as any)['content-type'] ?? '')
    const disposition = String((response.headers as any)['content-disposition'] ?? '')
    const attachment = /filename\*?=/i.test(disposition)
    // 共享空间里的 JSON 文件同样返回 application/json；附件响应优先按文件处理，
    // 只有非附件且带业务响应字段的内容才视为接口错误。
    if (!attachment && contentType.includes('application/json') && response.data instanceof Blob) {
      const text = await response.data.text()
      let parsed: any = null
      let validJson = false
      try {
        parsed = JSON.parse(text)
        validJson = true
      } catch {
        // 非标准 JSON 错误体继续按文本处理
      }
      if (
        parsed &&
        'object' === typeof parsed &&
        ('code' in parsed || 'message' in parsed)
      ) {
        throw parsed
      }
      if (!validJson) throw { code: 500, message: text || '下载失败', data: text }
    }
    return {
      blob: response.data as Blob,
      filename: downloadFilename(disposition, fallback)
    }
  } catch (problem: any) {
    const payload = problem?.response?.data
    if (payload instanceof Blob) {
      const text = await payload.text()
      if (text) {
        let parsed: unknown
        try {
          parsed = JSON.parse(text)
        } catch {
          // 非 JSON 错误体按纯文本处理
        }
        if (parsed && 'object' === typeof parsed) throw parsed
        throw { code: problem?.response?.status ?? 500, message: text, data: text }
      }
    }
    throw problem
  }
}

export default {
  list (path = '') {
    return base.post('/skillShared/files/list', { path })
  },
  mkdir (path: string) {
    return base.post('/skillShared/files/mkdir', { path })
  },
  remove (path: string, tips = {}) {
    return base.post('/skillShared/files/delete', { path }, tips)
  },
  copy (from: string, to: string, overwrite = false) {
    return base.post('/skillShared/files/copy', { from, to, overwrite })
  },
  move (from: string, to: string, overwrite = false) {
    return base.post('/skillShared/files/move', { from, to, overwrite })
  },
  usage () {
    return base.get('/skillShared/files/usage')
  },
  upload (path: string, file: File) {
    return base.form('/skillShared/files/upload', { path, file })
  },
  async download (path: string): Promise<{ blob: Blob; filename: string }> {
    return requestDownload(
      '/agent/skillShared/files/download',
      path,
      path.split('/').pop() || 'download'
    )
  },
  async downloadDirectory (path: string): Promise<{ blob: Blob; filename: string }> {
    return requestDownload(
      '/agent/skillShared/files/downloadDirectory',
      path,
      (path.split('/').pop() || '共享技能空间') + '.zip'
    )
  }
}
