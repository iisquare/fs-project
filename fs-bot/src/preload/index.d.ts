import type { ClientMeta } from '../shared/client'
import type {
  MessageExportRequest,
  MessageExportResult,
  MessagePreviewPayload,
  MessagePreviewRequest,
  MessagePrintRequest,
  MessagePrintResult
} from '../shared/message-export'
import type {
  DesktopAgentUnavailableNotice,
  DesktopApprovalPolicy,
  DesktopAutomationStatus,
  DesktopPermissionKey
} from '../shared/desktop'
import type { ThemeMode, ThemeStatus } from '../shared/theme'

export type {
  DesktopApprovalPolicy,
  DesktopAgentUnavailableNotice,
  DesktopAutomationStatus,
  DesktopPermissionKey,
  DesktopPermissionState,
  DesktopPermissionStatus
} from '../shared/desktop'

/** 项目工作区目录权限：只读 / 只写 / 读写 */
export type WorkspacePermission = 'read' | 'write' | 'readwrite'

/** 工作区外文件的访问策略：请求批准 / 帮我批准 / 自动拒绝 / 完全访问权限 */
export type WorkspacePolicy = 'ask' | 'auto' | 'deny' | 'full'

export interface ClientElectronAPI {
  process: {
    platform: string
  }
}

/** 一次本地访问想做什么：读文件 / 写文件 / 执行命令 */
export type WorkspaceNeed = 'read' | 'write' | 'command'

export interface WorkspaceEntry {
  name: string
  path: string
  dir: boolean
  size: number
  updatedAt: number
  ext: string
  permission: WorkspacePermission | null
}

/** 工作区文件清单项：root 是命中的工作区目录，供界面展示相对路径 */
export interface WorkspaceFile {
  name: string
  path: string
  root: string
  ext: string
  dir: boolean
}

export interface WorkspaceMatch {
  path: string
  /** 命中的起始行（从 1 开始） */
  line: number
  /** 命中的结束行：单行命中与 line 相同，多行命中给出一段范围（展示成 `12-15`） */
  endLine: number
  text: string
}

/** 一次文本替换的回执：替换了几处、按哪种口径命中、行尾与 BOM 有没有被动过 */
export interface WorkspaceReplaceResult {
  path: string
  count: number
  /** literal = find 整段按字面量命中；segments = 按空白切段、各段按原顺序命中 */
  match: 'literal' | 'segments'
  startLine: number
  endLine: number
  /** 被替换掉的原文（折叠空白后截断，多处时是头一处） */
  before: string
  /** 换上去的新文（折叠空白后截断） */
  after: string
  eol: 'lf' | 'crlf'
  bom: boolean
  size: number
}

/** 引用一段本地路径的结果：文件给内容、目录给清单 */
export interface WorkspaceReference {
  path: string
  dir: boolean
  size: number
  text: string
  truncated: boolean
}

/** 对话正文里的本机图片：鉴权后拿到展示地址，地址里不带本机路径 */
export interface WorkspaceImage {
  path: string
  url: string
  size: number
}

/** 上传本机文件到文件服务（图床）的回执：文件标识与文件信息，随后按 id 引用该文件 */
export interface WorkspaceFileUpload {
  path: string
  id: string
  name: string
  type: string
  suffix: string
  size: number
}

/** 打开 / 定位本机文件的结果：ok 为 false 时 message 是不能照做的原因 */
export interface WorkspaceOpenResult {
  ok: boolean
  /** 归一后的路径（定位失败时是调用方给的那一段） */
  path: string
  /** 拒绝的原因是「可执行 / 脚本文件」：界面确认后带 force 再来一次 */
  unsafe?: boolean
  message?: string
}

/** 复制到系统剪贴板的回执 */
export interface WorkspaceCopyResult {
  ok: boolean
  source: string
  message?: string
}

/** 工作区外的访问申请：界面弹窗后按 id 答复 */
export interface WorkspaceApproval {
  id: string
  projectId: string
  path: string
  need: WorkspaceNeed | 'desktop'
  /** 缺省按工作区访问处理；desktop 使用独立的短期任务授权，不修改工作区策略 */
  kind?: 'workspace' | 'desktop'
  /** 桌面操作申请的动作、标题与说明 */
  action?: string
  title?: string
  detail?: string
  /** 执行命令时带上的命令原文 */
  command?: string
  /** 发起这次访问的会话：界面据此把申请交回那段对话 */
  conversationId?: string
  /** 发起申请的专业子 Agent 会话：只用于精确取消 */
  sourceSessionId?: string
}

/** 本地命令的执行结果：退出码为 null 表示被信号终止或没能启动 */
export interface WorkspaceCommandResult {
  command: string
  cwd: string
  code: number | null
  signal: string
  timedOut: boolean
  /** 用户按了停止：进程树已被收掉，这不是命令自己的结束 */
  cancelled: boolean
  duration: number
  stdout: string
  stderr: string
}

/** 浏览器自动化的统一结果：text 交给模型，截图路径可直接用 Markdown 展示 */
export interface BrowserOperationResult {
  text: string
  url: string
  title: string
  screenshot?: string
}

export interface DesktopOperationResult {
  text: string
  screenshot?: string
  image?: string
  width?: number
  height?: number
}

export interface InstalledSkill {
  name: string
  path: string
  fileCount: number
  size: number
  meta: {
    skillId: number
    skillName: string
    versionId: number
    versionName: string
    installedAt: number
  } | null
  /** 技能摘要：SKILL.md 里 YAML 的 description，没有就取第一段正文 */
  summary: string
}

/** 定时任务同步到主进程的最小字段 */
export interface ScheduleEntry {
  id: string
  cron: string
  enabled: boolean
}

/** 系统登录项的真实状态：supported 为 false 时不会被当前环境写入 */
export interface AutoStartStatus {
  supported: boolean
  registered: boolean
  enabled: boolean
  reason: string
}

export interface UpdateProgress {
  received: number
  total: number
  percent: number
}

export interface UpdateStateStatus {
  state: 'none' | 'installed-unconfirmed' | 'install-failed'
  currentVersion: string
  targetVersion: string
  fromVersion: string
  startedAt: number
}

export interface UpdateControlStatus {
  state: 'idle' | 'downloading' | 'paused' | 'cancelled' | 'installing' | 'error'
  received: number
  total: number
  percent: number
  message: string
}

/** 技能包内的一个文件：相对技能目录的路径（用 / 分隔）与大小 */
export interface SkillFileEntry {
  path: string
  size: number
}

declare global {
  interface Window {
    electron: ClientElectronAPI
    ipc: {
      /** 拖入的文件 / 文件夹的绝对路径：取不到路径的项（不是磁盘上的文件）已过滤掉 */
      filePaths: (files: File[]) => string[]
      setLoginSize: () => Promise<void>
      setNormalSize: () => Promise<void>
      minimize: () => Promise<void>
      maximize: () => Promise<void>
      close: () => Promise<void>
      /** 通知主进程一轮回复已完成；窗口在后台时提示任务栏 */
      notifyReplyCompleted: (conversationId: string) => void
      quit: () => Promise<void>
      /** 写完退出检查点后通知主进程放行 app.quit */
      quitReady: () => Promise<void>
      /** 主进程准备退出时触发；回调结束后必须调用 quitReady */
      onPrepareQuit: (callback: () => void) => () => void
      isMaximized: () => Promise<boolean>
      appVersions: () => Promise<{
        clientVersion: string
        dataVersion: number | null
        platform: string
        architecture: string
      }>
      clientMeta: () => Promise<ClientMeta>
      /** 主进程直发请求命中版本闸门时触发，回调返回取消注册函数 */
      onClientUpgradeRequired: (callback: () => void) => () => void
      update: {
        downloadAndInstall: (request: {
          url: string
          token: string
          fileName: string
          fileSize: number
          sha512: string
          version: string
          currentVersion: string
          platform: string
          architecture: string
          delta?: {
            blockSize: number
            blocks: Array<{ checksum: string; size: number }>
          } | null
        }) => Promise<{ path: string; sha512: string }>
        status: () => Promise<UpdateStateStatus>
        controlStatus: () => Promise<UpdateControlStatus>
        pause: () => Promise<UpdateControlStatus>
        cancel: () => Promise<UpdateControlStatus>
        reportHealthy: () => Promise<UpdateStateStatus>
        onProgress: (callback: (progress: UpdateProgress) => void) => () => void
      }
      autoStart: {
        get: () => Promise<AutoStartStatus>
        set: (enabled: boolean) => Promise<AutoStartStatus>
      }
      onMaximizeChange: (callback: (isMaximized: boolean) => void) => void
      togglePin: (pin: boolean) => Promise<void>
      /** 右侧文件区展开 / 收起与宽度：主进程据此增减窗口宽度 */
      setFilesPanel: (visible: boolean, width: number) => Promise<void>
      db: {
        initUser: (
          serial: string,
          userId: string,
          dbSecret: string
        ) => Promise<{ success: boolean }>
        select: (
          table: string,
          where?: Record<string, unknown>,
          orderBy?: string,
          limit?: number
        ) => Promise<{ code: number; message: string; data: unknown[] }>
        insert: (
          table: string,
          data: Record<string, unknown>
        ) => Promise<{ code: number; message: string; data: unknown }>
        update: (
          table: string,
          where: Record<string, unknown>,
          data: Record<string, unknown>
        ) => Promise<{ code: number; message: string; data: null }>
        upsert: (
          table: string,
          data: Record<string, unknown>
        ) => Promise<{ code: number; message: string; data: unknown }>
        saveMessages: (
          conversationId: string,
          messages: Array<Record<string, unknown>>,
          leafId: string,
          updatedAt?: string
        ) => Promise<{ code: number; message: string; data: { changes: number } }>
        delete: (
          table: string,
          where: Record<string, unknown>
        ) => Promise<{ code: number; message: string; data: null }>
        /** 在一个事务里执行多条删除 */
        deleteBatch: (
          deletes: Array<{
            table: string
            where?: Record<string, unknown>
            in?: Record<string, unknown[]>
          }>
        ) => Promise<{
          code: number
          message: string
          data: { changes: number }
        }>
        /** 关键词检索：columns 逐列按 LIKE 匹配，另有等值（where）与集合（in）条件 */
        search: (
          table: string,
          columns: string[],
          keyword: string,
          options?: {
            where?: Record<string, unknown>
            in?: Record<string, unknown[]>
            orderBy?: string
            limit?: number
          }
        ) => Promise<{ code: number; message: string; data: unknown[] }>
      }
      config: {
        getSettings: () => Promise<Record<string, string | number | boolean>>
        updateSetting: (
          key: string,
          value: string | number | boolean
        ) => Promise<{ success: boolean }>
        listLoginHistory: () => Promise<string[]>
        saveLoginHistory: (serial: string) => Promise<string[]>
        removeLoginHistory: (serial: string) => Promise<string[]>
      }
      theme: {
        get: () => Promise<ThemeStatus>
        set: (mode: ThemeMode) => Promise<ThemeStatus>
        /** 主进程应用主题或操作系统外观变化时触发，回调返回取消注册函数 */
        onChange: (callback: (status: ThemeStatus) => void) => () => void
      }
      schedule: {
        sync: (tasks: ScheduleEntry[]) => Promise<void>
        stop: () => Promise<void>
        /** 主进程到点后给出任务标识；执行仍由渲染进程完成 */
        onTrigger: (callback: (ids: string[]) => void) => () => void
      }
      workspace: {
        /** 选一个本机路径：kind 决定选文件还是目录，取消返回空串 */
        pick: (kind?: 'file' | 'directory', title?: string) => Promise<string>
        pickPaths: (kind: 'file' | 'directory') => Promise<string[]>
        list: (
          projectId: string,
          path: string,
          conversationId?: string
        ) => Promise<WorkspaceEntry[]>
        read: (
          projectId: string,
          path: string,
          conversationId?: string
        ) => Promise<{ path: string; content: string; size: number }>
        /** 对话正文里的本机图片：鉴权后拿展示地址（chat-image://<随机标识>） */
        image: (projectId: string, path: string, conversationId?: string) => Promise<WorkspaceImage>
        reference: (
          projectId: string,
          path: string,
          conversationId?: string
        ) => Promise<WorkspaceReference>
        /** 用系统默认程序打开本机文件 / 目录（可执行文件先由主进程拒绝，确认后带 force 重试） */
        open: (projectId: string, path: string, force?: boolean) => Promise<WorkspaceOpenResult>
        /** 把本机文件 / 目录拖出窗口：在 dragstart 里调，真正的原生拖放由主进程发起 */
        startDrag: (projectId: string, path: string) => void
        /** 在系统文件管理器中定位这个文件 / 目录 */
        reveal: (projectId: string, path: string) => Promise<WorkspaceOpenResult>
        /** 把文件 / 文件夹本体复制到系统剪贴板 */
        copyFile: (projectId: string, path: string) => Promise<WorkspaceCopyResult>
        /** 把本地或远程图片内容复制到系统剪贴板 */
        copyImage: (
          projectId: string,
          source: { path?: string; url?: string }
        ) => Promise<WorkspaceCopyResult>
        write: (
          projectId: string,
          path: string,
          content: string,
          conversationId?: string
        ) => Promise<{ path: string; size: number }>
        mkdir: (
          projectId: string,
          path: string,
          conversationId?: string
        ) => Promise<{ path: string }>
        rename: (
          projectId: string,
          path: string,
          next: string,
          conversationId?: string
        ) => Promise<{ path: string }>
        /** 把系统剪贴板里的截图保存为临时 PNG，返回临时文件绝对路径 */
        saveClipboardImage: () => Promise<string>
        upload: (
          projectId: string,
          path: string,
          target: { url: string; token: string },
          conversationId?: string
        ) => Promise<WorkspaceFileUpload>
        remove: (
          projectId: string,
          path: string,
          conversationId?: string
        ) => Promise<{ path: string }>
        files: (projectId: string) => Promise<WorkspaceFile[]>
        /** 判定一组本机路径当前是文件还是目录：交付清单据此过滤目录，历史消息同样重新判定 */
        classify: (
          projectId: string,
          paths: string[]
        ) => Promise<Array<{ path: string; dir: boolean }>>
        search: (projectId: string, keyword: string) => Promise<WorkspaceMatch[]>
        /** 文本替换：在指定行范围内把 find 换成新文（find 与替换内容都支持多行与特殊字符） */
        replace: (
          projectId: string,
          path: string,
          find: string,
          replace: string,
          scope?: { startLine?: number; endLine?: number; all?: boolean },
          conversationId?: string
        ) => Promise<WorkspaceReplaceResult>
        /** 给模型的本机说明：运行环境 + 工作区目录、主目录、权限与访问策略（追加在系统提示词之后） */
        prompt: (projectId: string) => Promise<string>
        exec: (
          projectId: string,
          command: string,
          cwd?: string,
          timeout?: number,
          conversationId?: string
        ) => Promise<WorkspaceCommandResult>
        /** 停止生成：收掉这段会话还挂着的本地活儿（等答复的申请按拒绝处理、在跑的命令终止） */
        cancel: (conversationId: string) => Promise<{ stopped: number }>
        policy: () => Promise<WorkspacePolicy>
        setPolicy: (policy: WorkspacePolicy) => Promise<WorkspacePolicy>
        approve: (request: {
          id: string
          allow: boolean
          always?: boolean
        }) => Promise<{ success: boolean }>
        onApprovalRequest: (callback: (request: WorkspaceApproval) => void) => () => void
        /** 申请作废（主进程等到超时、按拒绝处理）：界面据此撤掉横幅 */
        onApprovalClosed: (callback: (request: { id: string }) => void) => () => void
      }
      automation: {
        browser: (request: {
          userId?: string | number
          projectId?: string
          conversationId?: string
          action: string
          args?: Record<string, unknown>
        }) => Promise<BrowserOperationResult>
        desktop: (request: {
          projectId?: string
          conversationId?: string
          sourceSessionId?: string
          action: string
          args?: Record<string, unknown>
        }) => Promise<DesktopOperationResult>
        desktopStatus: () => Promise<DesktopAutomationStatus>
        openDesktopPermissionSettings: (permission: DesktopPermissionKey) => Promise<void>
        setDesktopEnabled: (enabled: boolean) => Promise<DesktopAutomationStatus>
        onDesktopUnavailable: (
          callback: (notice: DesktopAgentUnavailableNotice) => void
        ) => () => void
        releaseDesktopUnavailable: () => Promise<boolean>
        setDesktopApprovalPolicy: (policy: DesktopApprovalPolicy) => Promise<DesktopApprovalPolicy>
      }
      agent: {
        open: (sessionId: string) => Promise<{
          opened: boolean
          sessionId: string
          focused: boolean
        }>
        publish: (sessionId: string, interaction: unknown) => void
        onUpdate: (
          callback: (update: { sessionId: string; interaction: unknown }) => void
        ) => () => void
        closeSelf: () => Promise<void>
        closeAll: () => Promise<void>
      }
      messageWindow: {
        /** 从主对话打开一条模型回复的独立预览窗口 */
        open: (request: MessagePreviewRequest) => Promise<{
          opened: boolean
          id: string
        }>
        /** 预览窗口按标识取回主进程内存里的内容快照 */
        load: (id: string) => Promise<MessagePreviewPayload | null>
        /** 退出登录时关闭全部回复预览窗口 */
        closeAll: () => Promise<void>
      }
      messageExport: {
        /** 在保存对话框里选择路径并导出 Word / PDF */
        save: (request: MessageExportRequest) => Promise<MessageExportResult>
        /** 使用系统打印对话框打印当前渲染正文 */
        print: (request: MessagePrintRequest) => Promise<MessagePrintResult>
      }
      icon: {
        /** 选图后返回可直接放进 img 的地址（取消返回空串） */
        pick: () => Promise<string>
      }
      skill: {
        path: () => Promise<string>
        list: () => Promise<InstalledSkill[]>
        install: (request: {
          baseUrl: string
          token: string
          skillId: number
          skillName: string
          versionId: number
          versionName: string
        }) => Promise<InstalledSkill>
        remove: (name: string) => Promise<{ success: boolean }>
        read: (name: string) => Promise<{ name: string; path: string; content: string }>
        /** 技能包内的文件清单（不含目录），相对技能目录的路径用 / 分隔 */
        files: (name: string) => Promise<{
          name: string
          path: string
          files: SkillFileEntry[]
        }>
        /** 读技能包内的文件：path 省略时读 SKILL.md，超长按上限截断 */
        file: (
          name: string,
          path?: string
        ) => Promise<{
          name: string
          path: string
          size: number
          content: string
          truncated: boolean
        }>
      }
      project: {
        /** 导出项目配置：弹保存对话框写入文件，取消时 path 为空串 */
        exportFile: (filename: string, content: string) => Promise<{ path: string }>
        /** 导入项目配置：弹选择对话框读回原文，取消时 path 与 content 都是空串 */
        importFile: () => Promise<{ path: string; content: string }>
      }
    }
  }
}
