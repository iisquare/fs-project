import { ElMessage, ElMessageBox } from 'element-plus'
import { localPath as toLocalPath } from '@renderer/core/LocalPath'

/**
 * 对话里的文件动作：打开与「在文件夹中显示」都交给主进程执行（系统默认程序 / 文件管理器），
 * 渲染进程只负责发起，并把结论讲清楚。
 *
 * 两种不成功要分开处理：路径不存在这类直接报错；可执行 / 脚本文件是主进程按安全默认拒绝的
 * （打开即运行），这里弹一次确认再带着 force 重来——对话里的路径可能来自模型输出，
 * 不能点一下就执行。
 *
 * `localPath` 用在同一件事的入口上：正文里的 Markdown 链接如果是本机路径，
 * 就不该继续走「外部浏览器打开」那条路（见 components/Chat/ChatMarkdown.vue）。
 */
const FileActionUtil = {
  /** 用系统默认程序打开本机文件 / 目录（目录交给文件管理器） */
  async open(projectId: string, path: string): Promise<void> {
    const target = String(path ?? '').trim()
    if (!target) return
    const project = String(projectId ?? '')
    let result = await window.ipc.workspace.open(project, target)
    if (!result.ok && result.unsafe) {
      try {
        await ElMessageBox.confirm(
          `${result.path}\n\n这是可执行 / 脚本文件，用系统默认程序打开会真的运行它。确认打开吗？`,
          '确认打开',
          { type: 'warning', confirmButtonText: '仍然打开', cancelButtonText: '取消' }
        )
      } catch {
        return
      }
      result = await window.ipc.workspace.open(project, target, true)
    }
    if (!result.ok) ElMessage.error(result.message || `打开失败：${target}`)
  },

  /** 在系统文件管理器中定位文件；文件已删除但目录还在时，直接打开所在目录 */
  async reveal(projectId: string, path: string): Promise<void> {
    const target = String(path ?? '').trim()
    if (!target) return
    const result = await window.ipc.workspace.reveal(String(projectId ?? ''), target)
    if (!result.ok) ElMessage.error(result.message || `无法定位：${target}`)
  },

  /** 复制文件 / 文件夹本体，粘贴到资源管理器等应用时是文件而不是一段路径文本 */
  async copyFile(projectId: string, path: string, label = '文件'): Promise<void> {
    const target = String(path ?? '').trim()
    if (!target) return
    const result = await window.ipc.workspace.copyFile(String(projectId ?? ''), target)
    if (!result.ok) {
      ElMessage.error(result.message || `复制${label}失败`)
      return
    }
    ElMessage.success(`已复制${label}`)
  },

  /** 复制图片内容，粘贴到聊天、文档或图片编辑器时得到可直接使用的图片 */
  async copyImage(
    projectId: string,
    source: { path?: string; url?: string },
    label = '图片'
  ): Promise<void> {
    const result = await window.ipc.workspace.copyImage(String(projectId ?? ''), source)
    if (!result.ok) {
      ElMessage.error(result.message || `复制${label}失败`)
      return
    }
    ElMessage.success(`已复制${label}`)
  },

  /**
   * 把本机文件 / 文件夹拖出窗口（拖到资源管理器、聊天窗口、编辑器……）。
   *
   * 必须在 `dragstart` 里调：渲染进程自己发起不了原生拖放（浏览器那套给不出本机路径），
   * 这里先拦掉浏览器的默认行为，再把路径交给主进程用 `webContents.startDrag` 发起
   * （见 preload 的 startDrag）。与打开 / 定位同一套口径：用户自己拖出来的动作，不做权限判定，
   * 也不必为可执行文件加确认——复制出去不等于运行。
   *
   * 拖的也是同一批路径：拖回本应用的对话列（消息区 / 输入区）就是一条 @ 引用，落到别的应用就是交给它处理。
   */
  dragOut(event: DragEvent, projectId: string, path: string): void {
    const target = String(path ?? '').trim()
    if (!target) return
    event.preventDefault()
    window.ipc.workspace.startDrag(String(projectId ?? ''), target)
  },

  /**
   * 链接地址 → 本机路径：本机路径返回原样的路径，外部地址返回空串（调用方按原来的口径处理）。
   *
   * 认三种写法：`file:///D:/a/b.md`、Windows 盘符与 UNC 共享（`D:\a\b.md`、`\\server\share\a.md`）、
   * 其余不带协议的（`src/App.vue`，按工作区目录解析）。带协议的一律不算本机路径——http(s)、mailto
   * 与知识库图片的 kb: 都走各自那条路。
   */
  localPath(href: string): string {
    return toLocalPath(href)
  }
}

export default FileActionUtil
