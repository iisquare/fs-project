import { execFile } from 'child_process'
import { statSync } from 'fs'
import { pathToFileURL } from 'url'
import { ClipboardItem, clipboard, nativeImage, net } from 'electron'
import { MAX_CHAT_IMAGE_SIZE } from './images'
import { externalUrl } from './external-url'

const COMMAND_TIMEOUT = 15_000
const MAX_COMMAND_OUTPUT = 64 * 1024

export interface ClipboardImageSource {
  path?: string
  url?: string
}

/**
 * 把本机文件 / 文件夹放进系统文件剪贴板。
 *
 * Electron 没有跨平台的「写入文件列表」接口：Windows 必须写 CF_HDROP，macOS 必须写
 * NSPasteboard 的 file URL。两处都借系统自带组件完成，路径通过 base64 / 参数传入，
 * 不拼 shell 命令；Linux 则写入桌面环境约定的文件 URI 格式。
 */
export async function copyFileToClipboard(path: string): Promise<void> {
  const target = String(path ?? '').trim()
  if (!target) throw new Error('文件路径为空')
  if ('win32' === process.platform) {
    await copyWindowsFile(target)
    return
  }
  if ('darwin' === process.platform) {
    await copyMacFile(target)
    return
  }
  await copyLinuxFile(target)
}

/**
 * 把本地或远程图片写入图片剪贴板。
 *
 * 统一转成 PNG 再写：剪贴板消费方对原始格式支持不一致，转成 PNG 后 Word、聊天窗口、
 * 截图工具等都能直接粘贴。远程图片与正文展示使用同一套地址口径，只接受 http(s)。
 */
export async function copyImageToClipboard(source: ClipboardImageSource): Promise<void> {
  const raw = String(source?.path ?? source?.url ?? '').trim()
  if (!raw) throw new Error('图片来源为空')

  let image
  if (source.path) {
    const stat = statSync(raw)
    if (!stat.isFile()) throw new Error('目标不是文件')
    if (stat.size > MAX_CHAT_IMAGE_SIZE) throw new Error('图片超过 20MB')
    image = nativeImage.createFromPath(raw)
  } else {
    image = await remoteImage(raw)
  }
  if (image.isEmpty()) throw new Error('图片无法解码')
  const png = image.toPNG()
  if (!png.length) throw new Error('图片编码失败')
  await clipboard.write([
    new ClipboardItem({
      'image/png': new Blob([new Uint8Array(png)], { type: 'image/png' })
    })
  ])
}

async function remoteImage(raw: string): Promise<Electron.NativeImage> {
  const url = externalUrl(raw)
  if (!url || !/^https?:/i.test(url)) throw new Error('只支持 http / https 图片地址')
  const response = await net.fetch(url, { signal: AbortSignal.timeout(COMMAND_TIMEOUT) })
  if (!response.ok) throw new Error(`下载失败（HTTP ${response.status}）`)

  const declaredSize = Number(response.headers.get('content-length') ?? 0)
  if (declaredSize > MAX_CHAT_IMAGE_SIZE) throw new Error('图片超过 20MB')
  const type = String(response.headers.get('content-type') ?? '')
    .split(';', 1)[0]
    .trim()
    .toLowerCase()
  if (type && !type.startsWith('image/') && 'application/octet-stream' !== type) {
    throw new Error('地址返回的不是图片')
  }

  const buffer = Buffer.from(await response.arrayBuffer())
  if (buffer.length > MAX_CHAT_IMAGE_SIZE) throw new Error('图片超过 20MB')
  return nativeImage.createFromBuffer(buffer)
}

async function copyWindowsFile(path: string): Promise<void> {
  const script = `
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Windows.Forms
$path = [Text.Encoding]::UTF8.GetString(
  [Convert]::FromBase64String($env:FS_BOT_CLIPBOARD_FILE)
)
$files = New-Object System.Collections.Specialized.StringCollection
[void]$files.Add($path)
[System.Windows.Forms.Clipboard]::SetFileDropList($files)
`
  await runCommand(
    'powershell.exe',
    [
      '-NoProfile',
      '-NonInteractive',
      '-STA',
      '-EncodedCommand',
      Buffer.from(script, 'utf16le').toString('base64')
    ],
    { FS_BOT_CLIPBOARD_FILE: Buffer.from(path, 'utf8').toString('base64') }
  )
}

async function copyMacFile(path: string): Promise<void> {
  const script = `
use framework "AppKit"
on run argv
  set encodedPath to item 1 of argv
  set pathData to current application's NSData's alloc()'s initWithBase64EncodedString:encodedPath options:0
  set pathText to current application's NSString's alloc()'s initWithData:pathData encoding:4
  set fileURL to current application's NSURL's fileURLWithPath:pathText
  set pasteboard to current application's NSPasteboard's generalPasteboard()
  pasteboard's clearContents()
  if not (pasteboard's writeObjects:{fileURL}) then error "NSPasteboard writeObjects failed"
end run
`
  await runCommand('osascript', ['-e', script, '--', Buffer.from(path, 'utf8').toString('base64')])
}

async function copyLinuxFile(path: string): Promise<void> {
  const uri = pathToFileURL(path).toString()
  try {
    await clipboard.write([
      new ClipboardItem({
        'text/uri-list': new Blob([`${uri}\r\n`]),
        'x-special/gnome-copied-files': new Blob([`copy\n${uri}`]),
        'text/plain': new Blob([path])
      })
    ])
  } catch {
    // 部分桌面环境只接受标准 URI 列表，去掉文件管理器的私有类型再试一次。
    await clipboard.write([
      new ClipboardItem({
        'text/uri-list': new Blob([`${uri}\r\n`]),
        'text/plain': new Blob([path])
      })
    ])
  }
}

function runCommand(
  file: string,
  args: string[],
  extraEnv: Record<string, string> = {}
): Promise<void> {
  return new Promise((resolve, reject) => {
    execFile(
      file,
      args,
      {
        env: { ...process.env, ...extraEnv },
        timeout: COMMAND_TIMEOUT,
        maxBuffer: MAX_COMMAND_OUTPUT,
        windowsHide: true
      },
      (error, stdout, stderr) => {
        if (!error) {
          resolve()
          return
        }
        const detail = String(stderr || stdout || error.message).trim()
        reject(new Error(detail || '系统剪贴板不可用'))
      }
    )
  })
}
