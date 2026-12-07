<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useSettingsStore } from '@renderer/stores/settings'
import { useSkillStore } from '@renderer/stores/skill'
import { useThemeStore } from '@renderer/stores/theme'
import { useUpdateStore } from '@renderer/stores/update'
import { errorMessage } from '@renderer/utils/ErrorUtil'
import { desktopEmergencyShortcutLabel } from '../../../../shared/desktop'
import type { ThemeMode } from '../../../../shared/theme'
import {
  captureShortcut,
  DEFAULT_MESSAGE_SEARCH_SHORTCUT,
  shortcutLabel
} from '../../../../shared/shortcuts'

const settings = useSettingsStore()
const skillStore = useSkillStore()
const theme = useThemeStore()
const updateStore = useUpdateStore()
const platform = window.electron.process.platform
const isMac = platform === 'darwin'
const emergencyStopShortcut = desktopEmergencyShortcutLabel(platform)

const apiUrl = ref(String(import.meta.env.VITE_APP_API_URL || ''))
const websiteUrl = ref(String(import.meta.env.VITE_APP_WEBSITE_URL || ''))
const clientVersion = ref('')
const dataVersion = ref<number | null>(null)
const pageLoading = ref(false)
const pageError = ref('')
const desktopPermissionDialog = ref(false)
const shortcutSectionOpen = ref(false)
const shortcutDialog = ref(false)
const shortcutCandidate = ref('')
const shortcutError = ref('')
const shortcutCaptureRef = ref<HTMLButtonElement | null>(null)

const themeOptions: Array<{
  value: ThemeMode
  label: string
  description: string
}> = [
  {
    value: 'system',
    label: '跟随系统',
    description: '自动匹配操作系统的浅色或深色外观'
  },
  {
    value: 'light',
    label: '浅色',
    description: '始终使用明亮的界面'
  },
  {
    value: 'dark',
    label: '深色',
    description: '始终使用低亮度的界面'
  }
]

const messageSearchShortcutLabel = computed(() =>
  shortcutLabel(settings.messageSearchShortcut, platform)
)

const fixedShortcuts = computed(() => [
  {
    name: '发送消息',
    keys: 'Enter',
    description: '输入框有内容时发送；候选菜单或输入法组词打开时仍由它们先处理 Enter'
  },
  {
    name: '输入换行',
    keys: isMac ? 'Shift + Enter / ⌘ + Enter' : 'Shift + Enter / Ctrl + Enter',
    description: '保留多行输入习惯，不占用为可配置命令键'
  },
  {
    name: '查找结果切换',
    keys: 'Enter / Shift + Enter',
    description: '对话内查找打开后跳到下一条、上一条命中，属于查找面板内固定操作'
  },
  {
    name: '关闭菜单或浮层',
    keys: 'Esc',
    description: '关闭查找、菜单、选择框与弹层，属于通用取消操作'
  },
  {
    name: '调整对话缩放',
    keys: isMac ? '⌘ + 滚轮' : 'Ctrl + 滚轮',
    description: '仅在指针位于消息气泡上时生效'
  },
  {
    name: '桌面操作紧急停止',
    keys: emergencyStopShortcut,
    description: '桌面托管期间释放输入并终止任务；安全保护固定保留'
  }
])

/** 工作区外访问策略：请求批准 / 帮我批准 / 自动拒绝 / 完全访问权限 */
const policies = [
  {
    value: 'ask',
    label: '请求批准',
    description:
      '模型要读写工作区外的文件时逐次确认；执行命令每次都要确认（命令能改动的范围不限于工作目录），' +
      '拒绝后这一步失败但不中断本轮对话'
  },
  {
    value: 'auto',
    label: '帮我批准',
    description:
      '工作区外的读写与命令执行直接放行、不再询问（命令因此可以改到本机任何地方），适合完全信任当前项目时使用'
  },
  {
    value: 'deny',
    label: '自动拒绝',
    description:
      '工作区外一律拒绝，模型只能在本项目声明的目录内读写文件；命令一条也不执行（命令拦不住落点，索性不放行）'
  },
  {
    value: 'full',
    label: '完全访问权限',
    description: '工作区外与工作区内同等对待，完全放行'
  }
]

/** 桌面任务授权策略：默认每次任务先询问，也可明确设为自动允许 */
const desktopPolicies = [
  {
    value: 'ask',
    label: '请求授权',
    description:
      '每个桌面任务第一次操作前，在对话输入框上方请求批准；允许后当前任务不会为每个点击、输入或截图重复询问'
  },
  {
    value: 'auto',
    label: '自动允许',
    description: `桌面操作开启时直接放行当前任务，不显示任务授权横幅；桌面截图会发送给所选模型，鼠标键盘可直接操作本机。授权仍按任务收回，并保留停止按钮与 ${emergencyStopShortcut} 紧急停止`
  }
]

async function load(): Promise<void> {
  pageLoading.value = true
  pageError.value = ''
  try {
    const results = await Promise.allSettled([
      settings.fetchSettings(),
      skillStore.fetchInstalled(),
      theme.initialize()
    ])
    const failure = results.find(
      (item): item is PromiseRejectedResult => 'rejected' === item.status
    )
    if (failure) pageError.value = errorMessage(failure.reason, '系统设置加载失败')
    const versions = await window.ipc.appVersions()
    clientVersion.value = versions.clientVersion
    dataVersion.value = versions.dataVersion
  } catch (error) {
    if (!pageError.value) pageError.value = errorMessage(error, '系统设置加载失败')
  } finally {
    pageLoading.value = false
  }
}

onMounted(() => {
  void load()
})

async function changeAutoStart(value: unknown): Promise<void> {
  try {
    await settings.toggleAutoStart(value === true)
  } catch (error) {
    ElMessage.error(errorMessage(error, '开机启动设置失败'))
  }
}

async function changeTheme(value: ThemeMode): Promise<void> {
  if (theme.mode === value || theme.changing) return
  try {
    await theme.setMode(value)
  } catch (error) {
    ElMessage.error(errorMessage(error, '主题切换失败'))
  }
}

async function changeDesktopAutomation(value: unknown): Promise<void> {
  try {
    const enabled = value === true
    const status = await settings.setDesktopAutomationEnabled(enabled)
    if (!enabled) {
      desktopPermissionDialog.value = false
      ElMessage.success('桌面操作已关闭')
      return
    }
    if (status.permissionsChecked && !status.permissionsReady) {
      desktopPermissionDialog.value = true
      ElMessage.warning('桌面操作已开启，但系统权限尚未就绪')
      return
    }
    ElMessage.success(
      'auto' === settings.desktopApprovalPolicy
        ? '桌面操作已启用；桌面任务将自动允许'
        : '桌面操作已启用；桌面任务首次操作仍会请求授权'
    )
  } catch (error) {
    ElMessage.error(errorMessage(error, '桌面操作设置失败'))
  }
}

async function openDesktopPermissionSettings(
  key: 'accessibility' | 'screenRecording'
): Promise<void> {
  try {
    await settings.openDesktopPermissionSettings(key)
  } catch (error) {
    ElMessage.error(errorMessage(error, '无法打开系统权限设置'))
  }
}

function permissionStateLabel(state: string, granted: boolean): string {
  if (granted) return '已授权'
  if ('not-determined' === state) return '待授权'
  if ('restricted' === state) return '受系统限制'
  if ('denied' === state) return '已拒绝'
  return '未授权'
}

async function changeDesktopApprovalPolicy(value: unknown): Promise<void> {
  try {
    await settings.setDesktopApprovalPolicy('auto' === value ? 'auto' : 'ask')
    ElMessage.success(
      'auto' === value ? '桌面任务将自动允许，不再弹出授权横幅' : '桌面任务每次将请求授权'
    )
  } catch (error) {
    ElMessage.error(errorMessage(error, '桌面授权策略设置失败'))
  }
}

async function checkUpdate(): Promise<void> {
  const result = await updateStore.check(false)
  if (result && !result.latest) {
    ElMessage.info('服务端暂未发布当前系统的安装包')
  } else if (result && !result.hasUpdate && !result.forceUpgrade) {
    ElMessage.success(`当前已是最新版本 v${result.currentVersion}`)
  }
}

async function openShortcutDialog(): Promise<void> {
  shortcutCandidate.value = settings.messageSearchShortcut
  shortcutError.value = ''
  shortcutDialog.value = true
  await nextTick()
  shortcutCaptureRef.value?.focus()
}

function focusShortcutCapture(): void {
  shortcutCaptureRef.value?.focus()
}

function onShortcutKeydown(event: KeyboardEvent): void {
  if (event.isComposing || 229 === event.keyCode) return
  event.preventDefault()
  event.stopPropagation()
  if ('Escape' === event.key) {
    shortcutDialog.value = false
    return
  }
  if (
    ('Backspace' === event.key || 'Delete' === event.key) &&
    !event.ctrlKey &&
    !event.metaKey &&
    !event.altKey &&
    !event.shiftKey
  ) {
    shortcutCandidate.value = ''
    shortcutError.value = '保存后将不再使用快捷键，仍可从右上菜单打开查找'
    return
  }
  const captured = captureShortcut(event, platform)
  if (!captured.valid) {
    shortcutError.value = captured.reason
    return
  }
  shortcutCandidate.value = captured.binding
  shortcutError.value = ''
}

async function saveMessageSearchShortcut(): Promise<void> {
  try {
    await settings.setMessageSearchShortcut(shortcutCandidate.value)
    shortcutDialog.value = false
    ElMessage.success(
      shortcutCandidate.value
        ? `对话内查找快捷键已设为 ${shortcutLabel(shortcutCandidate.value, platform)}`
        : '已删除对话内查找快捷键，仍可从右上菜单打开'
    )
  } catch (error) {
    shortcutError.value = errorMessage(error, '快捷键保存失败')
  }
}

function clearMessageSearchShortcut(): void {
  shortcutCandidate.value = ''
  shortcutError.value = '保存后将不再使用快捷键，仍可从右上菜单打开查找'
  void nextTick(() => shortcutCaptureRef.value?.focus())
}

function restoreDefaultMessageSearchShortcut(): void {
  shortcutCandidate.value = DEFAULT_MESSAGE_SEARCH_SHORTCUT
  shortcutError.value = ''
  void nextTick(() => shortcutCaptureRef.value?.focus())
}
</script>

<template>
  <div v-loading="pageLoading" class="system-settings ui-page">
    <div class="ui-page-header">
      <div class="ui-page-header__copy">
        <h1 class="ui-page-title">系统设置</h1>
        <p class="ui-page-desc">管理客户端外观、启动、升级、快捷键、服务端连接与本地访问权限。</p>
      </div>
    </div>

    <el-alert
      v-if="pageError"
      class="page-alert"
      type="warning"
      :closable="false"
      show-icon
      :title="pageError"
    >
      <el-button text type="primary" size="small" @click="load">重试</el-button>
    </el-alert>

    <h2 class="section-title">外观</h2>
    <div class="settings-card theme-settings-card">
      <div class="setting-label theme-setting-label">
        <span class="setting-title">界面主题</span>
        <span class="setting-desc">
          当前显示为{{ theme.resolved === 'dark' ? '深色' : '浅色' }}；切换后立即应用并保存到本机。
        </span>
      </div>
      <div class="theme-options" role="radiogroup" aria-label="界面主题">
        <button
          v-for="option in themeOptions"
          :key="option.value"
          type="button"
          class="theme-option"
          :class="[`theme-option--${option.value}`, { 'is-selected': theme.mode === option.value }]"
          role="radio"
          :aria-checked="theme.mode === option.value"
          :disabled="theme.changing"
          @click="changeTheme(option.value)"
        >
          <span class="theme-preview" aria-hidden="true">
            <template v-if="option.value === 'system'">
              <span class="theme-preview__mini theme-preview__mini--light">
                <i />
                <i />
              </span>
              <span class="theme-preview__mini theme-preview__mini--dark">
                <i />
                <i />
              </span>
            </template>
            <template v-else>
              <span class="theme-preview__side" />
              <span class="theme-preview__main">
                <i />
                <i />
                <i />
              </span>
            </template>
            <span v-if="theme.mode === option.value" class="theme-option__check">
              <svg viewBox="0 0 16 16">
                <path
                  d="m3.6 8.2 2.8 2.7 6-5.8"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="1.8"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                />
              </svg>
            </span>
          </span>
          <span class="theme-option__copy">
            <strong>{{ option.label }}</strong>
            <small>{{ option.description }}</small>
          </span>
        </button>
      </div>
    </div>

    <h2 class="section-title">启动与更新</h2>
    <div class="settings-card">
      <div class="setting-item">
        <div class="setting-label">
          <span class="setting-title">开机启动</span>
          <span class="setting-desc">
            {{ settings.autoStartReason || '系统启动时自动运行安装后的 fs-bot' }}
          </span>
        </div>
        <el-switch
          :model-value="settings.autoStart"
          :disabled="!settings.autoStartSupported || settings.autoStartSaving"
          :loading="settings.autoStartSaving"
          @update:model-value="changeAutoStart"
        />
      </div>
      <el-divider />
      <div class="setting-item">
        <div class="setting-label">
          <span class="setting-title">检测更新</span>
          <span class="setting-desc">启动及定时检查新版本并主动提示，下载前仍需确认</span>
        </div>
        <el-switch
          :model-value="settings.autoUpgrade"
          @update:model-value="(val: any) => settings.toggleAutoUpgrade(val)"
        />
      </div>
      <el-divider />
      <div class="setting-item">
        <div class="setting-label">
          <span class="setting-title">更新渠道</span>
          <span class="setting-desc">服务端只返回所选渠道的已启用版本</span>
        </div>
        <el-radio-group
          :model-value="settings.updateChannel"
          @update:model-value="(value: any) => settings.setUpdateChannel(String(value))"
        >
          <el-radio-button value="stable">稳定版</el-radio-button>
          <el-radio-button value="beta">测试版</el-radio-button>
        </el-radio-group>
      </div>
      <el-divider />
      <div class="setting-item">
        <div class="setting-label">
          <span class="setting-title">检查更新</span>
          <span class="setting-desc">{{ updateStore.message }}</span>
        </div>
        <el-button type="primary" plain :loading="updateStore.checking" @click="checkUpdate">
          检查更新
        </el-button>
      </div>
    </div>

    <h2 class="section-title">服务端连接</h2>
    <div class="settings-card">
      <div class="setting-item">
        <div class="setting-label">
          <span class="setting-title">接口地址</span>
          <span class="setting-desc">智能体模块（应用 / 会话 / 技能 / 工具）的接口前缀</span>
        </div>
        <span class="setting-value">{{ apiUrl }}</span>
      </div>
      <el-divider />
      <div class="setting-item">
        <div class="setting-label">
          <span class="setting-title">控制台地址</span>
          <span class="setting-desc">注册、找回密码与后台管理入口</span>
        </div>
        <span class="setting-value">{{ websiteUrl }}</span>
      </div>
    </div>

    <h2 class="section-title">本地目录与权限</h2>
    <div class="settings-card">
      <div class="setting-item">
        <div class="setting-label">
          <span class="setting-title">技能目录</span>
          <span class="setting-desc"
            >服务端下发的技能包解压到这里，已安装 {{ skillStore.installed.length }} 个技能</span
          >
        </div>
        <span class="setting-value">{{ skillStore.root || '未初始化' }}</span>
      </div>
      <el-divider />
      <div class="setting-item">
        <div class="setting-label">
          <span class="setting-title">工作区权限</span>
          <span class="setting-desc"
            >按项目配置目录的读 / 写权限，文件访问全部由主进程按清单放行</span
          >
        </div>
        <el-button text type="primary" @click="$router.push('/project')">前往项目管理</el-button>
      </div>
    </div>

    <h2 class="section-title">本地访问策略</h2>
    <div class="settings-card">
      <div class="setting-item">
        <div class="setting-label">
          <span class="setting-title">桌面操作</span>
          <span class="setting-desc">
            {{
              settings.desktopAutomationReason ||
              (settings.desktopApprovalPolicy === 'auto'
                ? '允许CUA（Computer-Use Agent）桌面子 Agent 查看当前窗口并发起鼠标、键盘操作；当前策略为自动允许'
                : '允许CUA（Computer-Use Agent）桌面子 Agent 查看当前窗口并发起鼠标、键盘操作；每次任务仍需授权')
            }}
          </span>
        </div>
        <el-switch
          :model-value="settings.desktopAutomationEnabled"
          :disabled="!settings.desktopAutomationSupported || settings.desktopAutomationSaving"
          :loading="settings.desktopAutomationSaving"
          @update:model-value="changeDesktopAutomation"
        />
      </div>
      <div
        v-if="
          isMac &&
          settings.desktopAutomationSupported &&
          settings.desktopPermissions.length &&
          settings.desktopPermissionsChecked &&
          settings.desktopPermissionsReady
        "
        class="permission-ready"
      >
        <span class="permission-ready__dot" />
        系统权限已就绪：辅助功能、屏幕录制均已授权
      </div>
      <el-alert
        v-if="
          isMac &&
          settings.desktopAutomationSupported &&
          settings.desktopPermissions.length &&
          settings.desktopPermissionsChecked &&
          !settings.desktopPermissionsReady
        "
        class="desktop-permission-alert"
        type="warning"
        :closable="false"
        show-icon
        :title="
          settings.desktopPermissionsRestartRequired
            ? '屏幕录制权限需要重启 fs-bot 后生效'
            : '桌面操作已开启，但系统权限尚未就绪'
        "
      >
        <div class="permission-list">
          <div v-for="item in settings.desktopPermissions" :key="item.key" class="permission-row">
            <div class="permission-copy">
              <span class="permission-name">{{ item.name }}</span>
              <span class="permission-desc">{{ item.description }}</span>
            </div>
            <el-tag size="small" :type="item.granted ? 'success' : 'warning'" effect="plain">
              {{ permissionStateLabel(item.state, item.granted) }}
            </el-tag>
            <el-button
              v-if="!item.granted"
              text
              type="primary"
              size="small"
              @click="openDesktopPermissionSettings(item.key)"
            >
              去配置
            </el-button>
          </div>
        </div>
        <div class="permission-actions">
          <span v-if="settings.desktopPermissionsRestartRequired">
            授予屏幕录制权限后，请手动完全退出并重新打开
            fs-bot，再开启桌面操作。应用不会自动退出或重启。
          </span>
          <span v-else> 完成辅助功能配置后，请关闭并重新开启「桌面操作」开关以再次检测。 </span>
        </div>
      </el-alert>
    </div>

    <h3 class="subsection-title">桌面授权策略</h3>
    <div class="settings-card">
      <div class="setting-desc policy-desc">
        仅在「桌面操作」开启且系统权限就绪时生效。自动允许只控制任务首次操作是否停下来询问，
        不会改变项目中的 Desktop Agent
        开关，也不会让模型取得文件或命令工具。开启前请确认桌面画面可以发送给所选模型。
      </div>
      <el-radio-group
        class="policy-group"
        :model-value="settings.desktopApprovalPolicy"
        :disabled="
          !settings.desktopAutomationEnabled ||
          (isMac && settings.desktopPermissionsChecked && !settings.desktopPermissionsReady) ||
          settings.desktopApprovalPolicySaving
        "
        @update:model-value="changeDesktopApprovalPolicy"
      >
        <el-radio
          v-for="item in desktopPolicies"
          :key="item.value"
          class="policy-item"
          :value="item.value"
        >
          <span class="policy-label">{{ item.label }}</span>
          <span class="policy-text">{{ item.description }}</span>
        </el-radio>
      </el-radio-group>
    </div>

    <h3 class="subsection-title">工具调用策略</h3>
    <div class="settings-card">
      <div class="setting-desc policy-desc">
        模型调用的本地工具按这里的策略放行：读写文件越过项目声明的目录时过来判一次；
        执行命令每次都要判——命令能落到磁盘的任何地方，工作目录只是它的起点，
        不能因为「在工作区内」就放行。判定与执行都在主进程，界面只负责在你选择「请求批准」时把申请弹出来。
      </div>
      <el-radio-group
        class="policy-group"
        :model-value="settings.workspacePolicy"
        @update:model-value="(value: any) => settings.setWorkspacePolicy(String(value))"
      >
        <el-radio
          v-for="item in policies"
          :key="item.value"
          class="policy-item"
          :value="item.value"
        >
          <span class="policy-label">{{ item.label }}</span>
          <span class="policy-text">{{ item.description }}</span>
        </el-radio>
      </el-radio-group>
    </div>

    <el-dialog
      v-model="shortcutDialog"
      class="shortcut-dialog"
      width="min(520px, calc(100vw - 40px))"
      :close-on-click-modal="false"
      align-center
      @opened="focusShortcutCapture"
      @closed="shortcutError = ''"
    >
      <template #header>
        <div class="shortcut-dialog-header">
          <span class="shortcut-dialog-icon" aria-hidden="true">
            <svg viewBox="0 0 24 24">
              <rect
                x="3"
                y="5"
                width="18"
                height="14"
                rx="3"
                fill="none"
                stroke="currentColor"
                stroke-width="1.6"
              />
              <path
                d="M7 9.5h2M12 9.5h2M17 9.5h1M7 13h1M10 13h4M16 13h1M8 16.5h8"
                fill="none"
                stroke="currentColor"
                stroke-width="1.5"
                stroke-linecap="round"
              />
            </svg>
          </span>
          <div>
            <h3>设置对话内查找快捷键</h3>
            <p>点击下方按键区，然后直接按下新的组合键。</p>
          </div>
        </div>
      </template>

      <button
        ref="shortcutCaptureRef"
        type="button"
        class="shortcut-recorder"
        :class="{ 'is-empty': !shortcutCandidate }"
        @click="shortcutCaptureRef?.focus()"
        @keydown="onShortcutKeydown"
      >
        <span>{{ shortcutCandidate ? shortcutLabel(shortcutCandidate, platform) : '未设置' }}</span>
        <small> 需要包含 Ctrl / Cmd 或 Alt，可搭配字母、数字、空格、F1-F12；Backspace 清除 </small>
      </button>
      <p v-if="shortcutError" class="shortcut-dialog-error" role="alert">{{ shortcutError }}</p>
      <p class="shortcut-dialog-note">
        保存后生效，取消不会改动现有快捷键。修改只影响对话内查找；若组合键已被其它应用占用，
        系统可能优先响应其它程序，建议使用 Ctrl / Cmd + Shift + 字母这类较少冲突的组合。
      </p>

      <template #footer>
        <div class="shortcut-dialog-footer">
          <el-button
            text
            :disabled="DEFAULT_MESSAGE_SEARCH_SHORTCUT === shortcutCandidate"
            @click="restoreDefaultMessageSearchShortcut"
          >
            恢复默认
          </el-button>
          <el-button
            text
            type="danger"
            :disabled="!shortcutCandidate"
            @click="clearMessageSearchShortcut"
          >
            删除快捷键
          </el-button>
          <span class="shortcut-dialog-footer__spacer" />
          <el-button @click="shortcutDialog = false">取消</el-button>
          <el-button type="primary" @click="saveMessageSearchShortcut">保存</el-button>
        </div>
      </template>
    </el-dialog>

    <el-dialog
      v-if="isMac"
      v-model="desktopPermissionDialog"
      class="desktop-permission-dialog"
      width="min(600px, calc(100vw - 40px))"
      :close-on-click-modal="false"
      align-center
    >
      <template #header>
        <div class="permission-dialog-header">
          <span class="permission-dialog-icon" aria-hidden="true">
            <svg viewBox="0 0 24 24">
              <path
                d="M12 3 19 6v5.3c0 4.5-2.8 8.1-7 9.7-4.2-1.6-7-5.2-7-9.7V6l7-3Z"
                fill="none"
                stroke="currentColor"
                stroke-width="1.6"
                stroke-linejoin="round"
              />
              <path
                d="m9 12 2 2 4-4"
                fill="none"
                stroke="currentColor"
                stroke-width="1.7"
                stroke-linecap="round"
                stroke-linejoin="round"
              />
            </svg>
          </span>
          <div>
            <h3>配置桌面操作权限</h3>
            <p>桌面操作已经开启，还需要完成以下 macOS 系统授权。</p>
          </div>
        </div>
      </template>

      <div
        class="permission-summary"
        :class="{ 'is-restart': settings.desktopPermissionsRestartRequired }"
      >
        <span class="permission-summary__dot" />
        <div>
          <strong>
            {{
              settings.desktopPermissionsRestartRequired
                ? '需要重启 fs-bot'
                : `${settings.desktopPermissions.filter((item) => !item.granted).length} 项权限待处理`
            }}
          </strong>
          <span>
            {{
              settings.desktopPermissionsRestartRequired
                ? '屏幕录制权限只在应用重新启动后生效'
                : '应用不会主动修改权限，也不会自动退出'
            }}
          </span>
        </div>
      </div>

      <div class="permission-list permission-list--dialog">
        <div v-for="item in settings.desktopPermissions" :key="item.key" class="permission-row">
          <span class="permission-status-mark" :class="{ 'is-granted': item.granted }">
            <svg v-if="item.granted" viewBox="0 0 16 16" aria-hidden="true">
              <path
                d="m3.8 8.3 2.7 2.6 5.7-5.5"
                fill="none"
                stroke="currentColor"
                stroke-width="1.7"
                stroke-linecap="round"
                stroke-linejoin="round"
              />
            </svg>
            <span v-else />
          </span>
          <div class="permission-copy">
            <span class="permission-name">{{ item.name }}</span>
            <span class="permission-desc">{{ item.description }}</span>
          </div>
          <el-tag size="small" :type="item.granted ? 'success' : 'warning'" effect="plain" round>
            {{ permissionStateLabel(item.state, item.granted) }}
          </el-tag>
          <el-button
            v-if="!item.granted"
            type="primary"
            size="small"
            plain
            @click="openDesktopPermissionSettings(item.key)"
          >
            去授权
          </el-button>
        </div>
      </div>

      <div class="permission-dialog-note">
        <svg viewBox="0 0 16 16" aria-hidden="true">
          <circle cx="8" cy="8" r="6.2" fill="none" stroke="currentColor" stroke-width="1.2" />
          <path
            d="M8 7.1v4M8 4.8v.2"
            stroke="currentColor"
            stroke-width="1.4"
            stroke-linecap="round"
          />
        </svg>
        <span>
          {{
            settings.desktopPermissionsRestartRequired
              ? '完成屏幕录制授权后，请手动完全退出并重新打开 fs-bot，再尝试调用桌面 Agent。'
              : '完成配置后，关闭并重新开启桌面操作开关可再次检测。'
          }}
        </span>
      </div>

      <template #footer>
        <div class="permission-dialog-footer">
          <span>应用会保持运行，不会自动退出或重启。</span>
          <el-button type="primary" @click="desktopPermissionDialog = false"> 稍后配置 </el-button>
        </div>
      </template>
    </el-dialog>

    <div class="shortcut-section-heading">
      <h2 class="section-title">快捷键</h2>
      <button
        type="button"
        class="shortcut-section-toggle"
        :class="{ 'is-open': shortcutSectionOpen }"
        :aria-expanded="shortcutSectionOpen"
        aria-controls="shortcut-settings-content"
        @click="shortcutSectionOpen = !shortcutSectionOpen"
      >
        <span>{{ shortcutSectionOpen ? '收起' : '展开' }}</span>
        <svg viewBox="0 0 16 16" width="11" height="11" aria-hidden="true">
          <path
            d="m6 3.6 4.4 4.4L6 12.4"
            fill="none"
            stroke="currentColor"
            stroke-width="1.4"
            stroke-linecap="round"
            stroke-linejoin="round"
          />
        </svg>
      </button>
    </div>
    <div v-show="shortcutSectionOpen" id="shortcut-settings-content" class="settings-card">
      <div class="setting-desc policy-desc">
        对话内查找的快捷键可以修改；发送、换行、关闭浮层、缩放与紧急停止按默认方式使用。
      </div>
      <div class="setting-item shortcut-configurable">
        <div class="setting-label">
          <span class="setting-title">对话内查找</span>
          <span class="setting-desc">
            打开当前对话的关键词定位；点击右侧当前快捷键进入设置，失效时仍可从右上角「更多 →
            查找消息」进入
          </span>
        </div>
        <button
          type="button"
          class="shortcut-binding"
          :class="{ 'is-empty': !settings.messageSearchShortcut }"
          title="打开快捷键设置"
          @click="openShortcutDialog"
        >
          <span>{{ messageSearchShortcutLabel }}</span>
          <svg viewBox="0 0 16 16" width="12" height="12" aria-hidden="true">
            <path
              d="M3.1 12.9l.5-2.5 6.9-6.9a1.3 1.3 0 0 1 1.9 0l1 1a1.3 1.3 0 0 1 0 1.9l-6.9 6.9-2.5.5z"
              fill="none"
              stroke="currentColor"
              stroke-width="1.2"
              stroke-linejoin="round"
            />
          </svg>
        </button>
      </div>
      <el-divider />
      <template v-for="(item, index) in fixedShortcuts" :key="item.name">
        <el-divider v-if="index > 0" />
        <div class="setting-item shortcut-fixed-item">
          <div class="setting-label">
            <span class="setting-title">{{ item.name }}</span>
            <span class="setting-desc">{{ item.description }}</span>
          </div>
          <div class="shortcut-fixed-value">
            <kbd>{{ item.keys }}</kbd>
          </div>
        </div>
      </template>
    </div>

    <h2 class="section-title">版本信息</h2>
    <div class="settings-card">
      <div class="setting-item">
        <div class="setting-label">
          <span class="setting-title">客户端版本</span>
          <span class="setting-desc">当前安装的 fs-bot 应用版本</span>
        </div>
        <span class="setting-value">{{ clientVersion ? `v${clientVersion}` : '读取中...' }}</span>
      </div>
      <el-divider />
      <div class="setting-item">
        <div class="setting-label">
          <span class="setting-title">用户数据版本</span>
          <span class="setting-desc">当前账号本地数据库的 schema 版本</span>
        </div>
        <span class="setting-value">{{ dataVersion === null ? '未连接' : `v${dataVersion}` }}</span>
      </div>
    </div>
  </div>
</template>

<style lang="scss" scoped>
.page-alert {
  margin-bottom: 16px;
}

.theme-settings-card {
  padding: 18px 22px 20px;
}

.theme-setting-label {
  margin: 0 0 16px;
}

.theme-options {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}

.theme-option {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 10px;
  padding: 10px;
  border: 1px solid var(--ui-card-border);
  border-radius: 11px;
  background: color-mix(in srgb, var(--el-fill-color-lighter) 54%, transparent);
  color: var(--ev-c-text-1);
  font: inherit;
  text-align: left;
  cursor: pointer;
  transition:
    border-color 0.16s,
    background-color 0.16s,
    box-shadow 0.16s;

  &:hover:not(:disabled) {
    border-color: var(--el-color-primary-light-5);
    background: var(--el-fill-color-lighter);
  }

  &:focus-visible {
    border-color: var(--el-color-primary);
    outline: none;
    box-shadow: 0 0 0 3px var(--el-color-primary-light-9);
  }

  &.is-selected {
    border-color: color-mix(in srgb, var(--el-color-primary) 72%, var(--el-border-color));
    background: var(--el-color-primary-light-9);
    box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--el-color-primary) 18%, transparent);
  }

  &:disabled {
    cursor: wait;
    opacity: 0.72;
  }
}

.theme-preview {
  position: relative;
  display: flex;
  height: 62px;
  overflow: hidden;
  border: 1px solid rgb(0 0 0 / 10%);
  border-radius: 7px;
  background: #f4f6f8;

  &::after {
    position: absolute;
    inset: 0;
    content: '';
    border: 1px solid rgb(255 255 255 / 45%);
    border-radius: inherit;
    pointer-events: none;
  }
}

.theme-preview__side {
  flex: none;
  width: 28%;
  background: #e9edf1;
  border-right: 1px solid #dce1e6;
}

.theme-preview__main {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 6px;
  padding: 11px 9px;

  i {
    display: block;
    height: 4px;
    border-radius: 999px;
    background: #c9d0d8;

    &:first-child {
      width: 62%;
      height: 6px;
      background: #aeb8c3;
    }

    &:last-child {
      width: 74%;
    }
  }
}

.theme-option--dark .theme-preview {
  border-color: rgb(255 255 255 / 10%);
  background: #141414;

  &::after {
    border-color: rgb(255 255 255 / 7%);
  }

  .theme-preview__side {
    background: #0d0d0d;
    border-right-color: #303030;
  }

  .theme-preview__main i {
    background: #55585c;

    &:first-child {
      background: #85898e;
    }
  }
}

.theme-option--system .theme-preview {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 7px;
  padding: 8px;
  border-color: #dbe0e5;
  background: #eef1f4;
}

.theme-preview__mini {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 5px;
  padding: 8px 7px;
  overflow: hidden;
  border-radius: 5px;

  &::before {
    width: 5px;
    height: 5px;
    content: '';
    border-radius: 50%;
    background: currentColor;
  }

  i {
    display: block;
    width: 88%;
    height: 3px;
    border-radius: 999px;
    background: currentColor;
    opacity: 0.48;

    &:last-child {
      width: 62%;
    }
  }

  &--light {
    color: #87919d;
    background: #fbfcfd;
    box-shadow: inset 0 0 0 1px #d8dee5;
  }

  &--dark {
    color: #8d96a3;
    background: #171b22;
    box-shadow: inset 0 0 0 1px #343c48;
  }
}

.theme-option__check {
  position: absolute;
  top: 6px;
  right: 6px;
  z-index: 2;
  display: grid;
  width: 20px;
  height: 20px;
  place-items: center;
  border-radius: 50%;
  background: var(--el-color-primary);
  color: #fff;
  box-shadow: 0 2px 7px rgb(0 0 0 / 24%);

  svg {
    width: 13px;
    height: 13px;
  }
}

.theme-option__copy {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 2px;

  strong {
    font-size: 13px;
    font-weight: 600;
    line-height: 1.35;
  }

  small {
    color: var(--ev-c-text-3);
    font-size: 11.5px;
    line-height: 1.5;
  }
}

.settings-card {
  padding: 14px 22px;
  background: var(--ui-surface);
  border: 1px solid var(--ui-card-border);
  border-radius: var(--ui-card-radius);
  box-shadow: var(--ui-card-shadow);

  :deep(.el-divider--horizontal) {
    margin: 0;
    border-top-color: var(--ui-divider);
  }
}

.section-title {
  margin: 28px 0 12px 2px;
  font-size: 14px;
  font-weight: 600;
  color: var(--ev-c-text-1);

  &:first-of-type {
    margin-top: 0;
  }
}

.shortcut-section-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin: 28px 2px 12px;

  .section-title {
    margin: 0;
  }
}

.shortcut-section-toggle {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 6px;
  border: 0;
  border-radius: 5px;
  background: transparent;
  color: var(--ev-c-text-3);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
  transition:
    color 0.16s,
    background-color 0.16s;

  svg {
    transform: rotate(90deg);
    transition: transform 0.16s;
  }

  &:hover,
  &:focus-visible {
    background: var(--el-fill-color-light);
    color: var(--el-color-primary);
    outline: none;
  }

  &.is-open svg {
    transform: rotate(-90deg);
  }
}

.subsection-title {
  margin: 24px 0 10px 2px;
  font-size: 13px;
  font-weight: 600;
  color: var(--ev-c-text-2);
}

.setting-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 13px 10px;
  margin: 0 -10px;
  gap: 16px;
  border-radius: 9px;
  transition: background-color 0.2s;

  &:hover {
    background: color-mix(in srgb, var(--ui-surface-hover) 76%, transparent);
  }
}

.setting-label {
  display: flex;
  flex-direction: column;

  .setting-title {
    font-size: 14px;
    font-weight: 500;
    color: var(--ev-c-text-1);
  }

  .setting-desc {
    font-size: 12px;
    line-height: 1.6;
    color: var(--ev-c-text-3);
    margin-top: 4px;
  }
}

.setting-value {
  max-width: 50%;
  font-size: 13px;
  color: var(--ev-c-text-2);
  word-break: break-all;
  text-align: right;
}

.policy-desc {
  margin: 14px 0 14px;
  font-size: 13px;
  line-height: 1.65;
  color: var(--ev-c-text-3);
}

.permission-ready {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 0 10px 12px;
  font-size: 12px;
  color: var(--el-color-success);
}

.permission-ready__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
}

.desktop-permission-alert {
  margin: 2px 10px 14px;
}

.permission-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 10px;
}

.permission-row {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 34px;
}

.permission-copy {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;
}

.permission-name {
  font-size: 13px;
  color: var(--ev-c-text-1);
}

.permission-desc {
  margin-top: 1px;
  font-size: 12px;
  color: var(--ev-c-text-3);
}

.permission-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--ui-divider);
  font-size: 12px;
  line-height: 1.6;
  color: var(--ev-c-text-3);
}

.shortcut-configurable {
  align-items: flex-start;

  .setting-label {
    flex: 1;
    min-width: 0;
  }
}

.shortcut-binding {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-width: 82px;
  height: 28px;
  padding: 0 9px;
  border: 1px solid var(--el-border-color-light);
  border-radius: 6px;
  background: var(--el-fill-color-lighter);
  color: var(--el-text-color-primary);
  font: inherit;
  font-size: 12px;
  font-weight: 550;
  cursor: pointer;
  transition:
    color 0.16s,
    border-color 0.16s,
    background-color 0.16s;

  &:hover,
  &:focus-visible {
    border-color: var(--el-color-primary-light-5);
    background: var(--el-color-primary-light-9);
    color: var(--el-color-primary);
    outline: none;
  }

  &.is-empty {
    border-style: dashed;
    color: var(--el-text-color-placeholder);
  }
}

.shortcut-fixed-item {
  align-items: flex-start;

  .setting-label {
    flex: 1;
    min-width: 0;
  }
}

.shortcut-fixed-value {
  display: flex;
  flex: none;
  align-items: center;
  gap: 8px;

  kbd {
    min-height: 27px;
    padding: 4px 8px;
    border: 1px solid var(--el-border-color-lighter);
    border-bottom-width: 2px;
    border-radius: 6px;
    background: var(--el-fill-color-lighter);
    color: var(--el-text-color-regular);
    font-family: inherit;
    font-size: 11.5px;
    line-height: 1.4;
    white-space: nowrap;
  }
}

:global(.shortcut-dialog.el-dialog) {
  overflow: hidden;
  border: 1px solid var(--ui-card-border);
  border-radius: 18px;
  box-shadow: var(--ui-dialog-shadow);
}

:global(.shortcut-dialog .el-dialog__header) {
  padding: 22px 24px 0;
}

:global(.shortcut-dialog .el-dialog__body) {
  padding: 18px 24px 8px;
}

:global(.shortcut-dialog .el-dialog__footer) {
  padding: 14px 24px 20px;
}

.shortcut-dialog-header {
  display: flex;
  align-items: center;
  gap: 14px;
  text-align: left;

  h3 {
    margin: 0;
    font-size: 18px;
    font-weight: 650;
    line-height: 1.3;
    color: var(--ev-c-text-1);
  }

  p {
    margin: 4px 0 0;
    font-size: 13px;
    line-height: 1.5;
    color: var(--ev-c-text-3);
  }
}

.shortcut-dialog-icon {
  display: grid;
  flex: none;
  width: 42px;
  height: 42px;
  place-items: center;
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
  border: 1px solid var(--el-color-primary-light-7);
  border-radius: 12px;

  svg {
    width: 24px;
    height: 24px;
  }
}

.shortcut-recorder {
  display: flex;
  width: 100%;
  min-height: 92px;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 7px;
  padding: 14px;
  border: 1px dashed var(--el-color-primary-light-5);
  border-radius: 12px;
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
  font: inherit;
  cursor: pointer;
  transition:
    border-color 0.16s,
    background-color 0.16s,
    box-shadow 0.16s;

  > span {
    font-size: 22px;
    font-weight: 650;
    letter-spacing: 0.02em;
  }

  small {
    max-width: 360px;
    color: var(--ev-c-text-3);
    font-size: 11.5px;
    line-height: 1.55;
    text-align: center;
  }

  &:focus-visible {
    border-style: solid;
    border-color: var(--el-color-primary);
    outline: none;
    box-shadow: 0 0 0 3px var(--el-color-primary-light-8);
  }

  &.is-empty {
    border-color: var(--el-border-color);
    background: var(--el-fill-color-lighter);
    color: var(--el-text-color-placeholder);
  }
}

.shortcut-dialog-error {
  margin-top: 9px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--el-color-danger);
}

.shortcut-dialog-note {
  margin-top: 10px;
  font-size: 11.5px;
  line-height: 1.6;
  color: var(--ev-c-text-3);
}

.shortcut-dialog-footer {
  display: flex;
  width: 100%;
  align-items: center;
}

.shortcut-dialog-footer__spacer {
  flex: 1;
}

:global(.desktop-permission-dialog.el-dialog) {
  overflow: hidden;
  border: 1px solid var(--ui-card-border);
  border-radius: 18px;
  box-shadow: var(--ui-dialog-shadow);
}

:global(.desktop-permission-dialog .el-dialog__header) {
  padding: 22px 24px 0;
}

:global(.desktop-permission-dialog .el-dialog__body) {
  padding: 18px 24px 8px;
}

:global(.desktop-permission-dialog .el-dialog__footer) {
  padding: 14px 24px 20px;
}

.permission-dialog-header {
  display: flex;
  align-items: center;
  gap: 14px;
  text-align: left;

  h3 {
    margin: 0;
    font-size: 18px;
    font-weight: 650;
    line-height: 1.3;
    color: var(--ev-c-text-1);
  }

  p {
    margin: 4px 0 0;
    font-size: 13px;
    line-height: 1.5;
    color: var(--ev-c-text-3);
  }
}

.permission-dialog-icon {
  display: grid;
  flex: none;
  width: 42px;
  height: 42px;
  place-items: center;
  color: var(--el-color-warning-dark-2);
  background: var(--el-color-warning-light-9);
  border: 1px solid var(--el-color-warning-light-7);
  border-radius: 12px;

  svg {
    width: 24px;
    height: 24px;
  }
}

.permission-summary {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin-bottom: 14px;
  padding: 12px 14px;
  background: var(--el-fill-color-lighter);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 11px;

  &.is-restart {
    background: var(--el-color-warning-light-9);
    border-color: var(--el-color-warning-light-7);
  }

  div {
    display: flex;
    flex-direction: column;
    min-width: 0;
  }

  strong {
    font-size: 13px;
    font-weight: 600;
    color: var(--ev-c-text-1);
  }

  span {
    margin-top: 2px;
    font-size: 12px;
    line-height: 1.5;
    color: var(--ev-c-text-3);
  }
}

.permission-summary__dot {
  flex: none;
  width: 8px;
  height: 8px;
  margin-top: 5px;
  background: var(--el-color-warning);
  border-radius: 50%;
  box-shadow: 0 0 0 4px var(--el-color-warning-light-8);
}

.permission-list--dialog {
  gap: 10px;

  .permission-row {
    min-height: 62px;
    padding: 10px 12px;
    background: var(--ui-surface);
    border: 1px solid var(--ui-card-border);
    border-radius: 11px;
  }

  .permission-name {
    font-size: 14px;
    font-weight: 550;
  }
}

.permission-status-mark {
  display: grid;
  flex: none;
  width: 28px;
  height: 28px;
  place-items: center;
  color: var(--ev-c-text-3);
  background: var(--el-fill-color-light);
  border-radius: 50%;

  &.is-granted {
    color: var(--el-color-success);
    background: var(--el-color-success-light-9);
  }

  svg {
    width: 16px;
    height: 16px;
  }

  span {
    width: 7px;
    height: 7px;
    background: currentColor;
    border-radius: 50%;
  }
}

.permission-dialog-note {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-top: 14px;
  padding: 11px 13px;
  font-size: 12px;
  line-height: 1.65;
  color: var(--ev-c-text-2);
  background: var(--el-fill-color-lighter);
  border-radius: 9px;

  svg {
    flex: none;
    width: 16px;
    height: 16px;
    margin-top: 1px;
    color: var(--el-color-warning);
  }
}

.permission-dialog-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 18px;

  span {
    font-size: 12px;
    line-height: 1.5;
    color: var(--ev-c-text-3);
    text-align: left;
  }
}

@media (max-width: 520px) {
  .theme-settings-card {
    padding-right: 14px;
    padding-left: 14px;
  }

  .theme-options {
    grid-template-columns: 1fr;
  }

  .theme-option {
    display: grid;
    grid-template-columns: 112px minmax(0, 1fr);
    align-items: center;
  }

  .permission-dialog-header {
    align-items: flex-start;
  }

  .permission-list--dialog .permission-row {
    flex-wrap: wrap;
  }

  .permission-list--dialog .permission-copy {
    flex-basis: calc(100% - 42px);
  }

  .permission-dialog-footer {
    align-items: stretch;
    flex-direction: column;

    :deep(.el-button) {
      width: 100%;
      margin-left: 0;
    }
  }
}

.policy-group {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 2px;
}

.policy-item {
  width: 100%;
  height: auto;
  margin-right: 0;
  padding: 10px 12px;
  align-items: flex-start;
  border: 1px solid transparent;
  border-radius: 10px;
  transition:
    background 0.2s,
    border-color 0.2s;

  &:hover {
    background: var(--el-fill-color-lighter);
  }

  &.is-checked {
    background: color-mix(in srgb, var(--el-color-primary) 4%, var(--el-bg-color));
    border-color: color-mix(in srgb, var(--el-color-primary) 14%, var(--el-border-color-lighter));
  }

  :deep(.el-radio__label) {
    display: flex;
    flex-direction: column;
    gap: 2px;
    white-space: normal;
  }

  /* 单选圆点与标题首行共用同一条垂直中线，说明文字继续向下排列。 */
  :deep(.el-radio__input) {
    align-self: flex-start;
    margin-top: 3px;
  }

  .policy-label {
    font-size: 14px;
    line-height: 20px;
    color: var(--ev-c-text-1);
  }

  .policy-text {
    font-size: 12px;
    line-height: 1.7;
    color: var(--ev-c-text-3);
  }
}
</style>
