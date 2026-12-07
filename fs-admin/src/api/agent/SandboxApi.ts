import api from '@/core/Api'
import base from './Api'
import { useUserStore } from '@/stores/user'

function downloadFilename(disposition: string, fallback: string): string {
  const encoded = /filename\*=UTF-8''([^;]+)/i.exec(disposition)?.[1]
  if (encoded) {
    try {
      return decodeURIComponent(encoded)
    } catch {
      // 服务端偶尔可能给出不完整编码，继续使用普通 filename 或兜底名称
    }
  }
  const quoted = /filename="([^"]+)"/i.exec(disposition)?.[1]
  return quoted || fallback
}

async function requestDownload(
  url: string,
  path: string,
  fallback: string,
  method: 'get' | 'post' = 'get',
  requireContent = false
) {
  const user = useUserStore()
  try {
    const config = {
      responseType: 'blob' as const,
      headers: {
        Accept: 'application/octet-stream, application/zip, application/json',
        ...(user.info.token ? { 'X-Auth-Token': user.info.token } : {})
      }
    }
    const response = 'post' === method
      ? await api.$axios.post(url, { path }, config)
      : await api.$axios.get(url, { ...config, params: { path } })
    const contentType = String((response.headers as any)['content-type'] ?? '')
    const disposition = String((response.headers as any)['content-disposition'] ?? '')
    const attachment = /filename\*?=/i.test(disposition)
    if (
      204 === response.status ||
      !(response.data instanceof Blob) ||
      (requireContent && 0 === response.data.size)
    ) {
      throw {
        code: response.status || 204,
        message: '下载响应为空，请关闭或排除浏览器下载扩展后重试'
      }
    }
    // JSON 文件本身也使用 application/json。带附件响应头时它是待下载文件，
    // 不能按接口错误体解析；只有非附件 JSON 且确实像业务响应时才抛出。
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
    return base.post('/agentic/workspace/list', { path })
  },
  mkdir (path: string) {
    return base.post('/agentic/workspace/mkdir', { path })
  },
  remove (path: string, tips = {}) {
    return base.post('/agentic/workspace/delete', { path }, tips)
  },
  copy (from: string, to: string, overwrite = false) {
    return base.post('/agentic/workspace/copy', { from, to, overwrite })
  },
  move (from: string, to: string, overwrite = false) {
    return base.post('/agentic/workspace/move', { from, to, overwrite })
  },
  usage () {
    return base.post('/agentic/workspace/usage', {})
  },
  restart () {
    return base.post('/agentic/workspace/restart', {})
  },
  upload (path: string, file: File) {
    return base.form('/agentic/workspace/upload', { path, file })
  },
  async download (path: string): Promise<{ blob: Blob; filename: string }> {
    return requestDownload(
      '/agent/agentic/workspace/download',
      path,
      path.split('/').pop() || 'download'
    )
  },
  async downloadDirectory (path: string): Promise<{ blob: Blob; filename: string }> {
    return requestDownload(
      '/agent/agentic/workspace/archive',
      path,
      (path.split('/').pop() || '个人空间') + '.zip',
      'post',
      true
    )
  }
}
