<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { FolderOpened, Plus, Refresh, Search } from '@element-plus/icons-vue'
import { useRouter } from 'vue-router'
import SkillApi from '@/api/agent/SkillApi'
import WorkspaceFiles from '@/components/Agentic/WorkspaceFiles.vue'
import ApiUtil from '@/utils/ApiUtil'
import DateUtil from '@/utils/DateUtil'
import { useUserStore } from '@/stores/user'

interface SharedSkillRow {
  id: number
  skillId: number
  skillName: string
  description: string
  skillStatus: number
  roleIds: number[]
  roles?: Array<{ id: number; name: string }>
  installedTime: number
  updatedTime: number
  versionId: number
  installedVersion: { id: number; name: string; description: string } | null
  error: string
}

interface SkillVersionOption {
  id: number
  name: string
  description: string
  fileSize: number
  createdTime: number
}

interface WorkspaceFilesExpose {
  refresh: () => void | Promise<void>
}

const router = useRouter()
const user = useUserStore()
const canWriteFiles = computed(() => user.hasPermit('agent:skill:modify'))
const canDeleteFiles = computed(() => user.hasPermit('agent:skill:delete'))
const workspaceFilesRef = ref<WorkspaceFilesExpose | null>(null)
const loading = ref(false)
const rows = ref<SharedSkillRow[]>([])
const selection = ref<SharedSkillRow[]>([])
const loadError = ref('')
const keyword = ref('')
const statusFilter = ref<'all' | 'ready' | 'error'>('all')
const installVisible = ref(false)
const installing = ref(false)
const candidates = ref<any[]>([])
const candidateLoading = ref(false)
const candidateKeyword = ref('')
const candidateError = ref('')
const selectedSkillId = ref<number | null>(null)
const versionOptions = ref<SkillVersionOption[]>([])
const versionLoading = ref(false)
const selectedVersionId = ref<number | null>(null)
const manageVisible = ref(true)
const filePaneWidth = ref<number | string>(300)
const splitterResizing = ref(false)
const versionDialogVisible = ref(false)
const versionTarget = ref<SharedSkillRow | null>(null)
const dialogVersions = ref<SkillVersionOption[]>([])
const dialogVersionId = ref<number | null>(null)
const dialogVersionLoading = ref(false)
const versionChanging = ref(false)

const installedBySkillId = computed(
  () => new Map(rows.value.map((item): [number, SharedSkillRow] => [Number(item.skillId), item]))
)
const readyCount = computed(() => rows.value.filter((item) => !item.error).length)
const issueCount = computed(() => rows.value.filter((item) => !!item.error).length)
const filteredRows = computed(() => {
  const query = keyword.value.trim().toLowerCase()
  return rows.value.filter((item) => {
    if ('ready' === statusFilter.value && item.error) return false
    if ('error' === statusFilter.value && !item.error) return false
    if (!query) return true
    return [
      item.skillName,
      item.description,
      item.error,
      ...(item.roles ?? []).map((role) => role.name)
    ].some((value) => String(value ?? '').toLowerCase().includes(query))
  })
})
const candidateRows = computed(() => {
  const query = candidateKeyword.value.trim().toLowerCase()
  return candidates.value.filter((item) => {
    if (!query) return true
    return [
      item.name,
      item.description,
      ...(item.roles ?? []).map((role: any) => role.name)
    ].some((value) => String(value ?? '').toLowerCase().includes(query))
  })
})
const selectedSkill = computed(() =>
  candidates.value.find((item) => Number(item.id) === Number(selectedSkillId.value))
)
const selectedVersion = computed(() =>
  versionOptions.value.find((item) => Number(item.id) === Number(selectedVersionId.value)) ?? null
)
const dialogVersion = computed(() =>
  dialogVersions.value.find((item) => Number(item.id) === Number(dialogVersionId.value)) ?? null
)
const dialogVersionChanged = computed(() =>
  Number(dialogVersionId.value ?? 0) !== Number(versionTarget.value?.versionId ?? 0)
)
let installVersionRequest = 0
let dialogVersionRequest = 0

async function load(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    const result: any = await SkillApi.sharedList({ error: false, warning: false })
    rows.value = ApiUtil.data(result)?.rows ?? []
    selection.value = []
  } catch (error: any) {
    loadError.value = ApiUtil.message(error) || '共享技能加载失败'
  } finally {
    loading.value = false
  }
}

async function refreshAll(): Promise<void> {
  await Promise.all([
    load(),
    Promise.resolve(workspaceFilesRef.value?.refresh())
  ])
}

async function loadCandidates(): Promise<void> {
  candidateLoading.value = true
  candidateError.value = ''
  try {
    const result: any = await SkillApi.list(
      { page: 1, pageSize: 200, status: 1 },
      { error: false, warning: false }
    )
    candidates.value = ApiUtil.data(result)?.rows ?? []
  } catch (error: any) {
    candidateError.value = ApiUtil.message(error) || '技能候选加载失败'
  } finally {
    candidateLoading.value = false
  }
}

async function openInstall(): Promise<void> {
  installVersionRequest += 1
  installVisible.value = true
  selectedSkillId.value = null
  selectedVersionId.value = null
  versionOptions.value = []
  versionLoading.value = false
  candidateError.value = ''
  candidateKeyword.value = ''
  candidates.value = []
  await loadCandidates()
}

async function loadVersionOptions(skillId: number, target: 'install' | 'dialog'): Promise<void> {
  const requestId = target === 'install'
    ? ++installVersionRequest
    : ++dialogVersionRequest
  const isCurrentRequest = () =>
    requestId === (target === 'install' ? installVersionRequest : dialogVersionRequest)
  const loading = target === 'install' ? versionLoading : dialogVersionLoading
  loading.value = true
  if (target === 'install') {
    versionOptions.value = []
    selectedVersionId.value = null
  } else {
    dialogVersions.value = []
    dialogVersionId.value = null
  }
  try {
    const result: any = await SkillApi.sharedVersions(skillId, { error: false, warning: false })
    const rows = ApiUtil.data(result)?.rows ?? []
    if (
      !isCurrentRequest() ||
      (target === 'install' && Number(selectedSkillId.value) !== Number(skillId)) ||
      (target === 'dialog' && Number(versionTarget.value?.skillId) !== Number(skillId))
    ) return
    if (target === 'install') {
      versionOptions.value = rows
      selectedVersionId.value = rows.length ? Number(rows[0].id) : null
    } else {
      dialogVersions.value = rows
      const installed = Number(versionTarget.value?.versionId ?? 0)
      const current = rows.find((item: SkillVersionOption) => Number(item.id) === installed)
      dialogVersionId.value = current?.id ?? (rows.length ? Number(rows[0].id) : null)
    }
  } catch (error: any) {
    if (isCurrentRequest()) {
      ElMessage.error(ApiUtil.message(error) || '技能版本加载失败')
    }
  } finally {
    if (isCurrentRequest()) loading.value = false
  }
}

async function selectCandidate(item: any): Promise<void> {
  selectedSkillId.value = Number(item.id)
  await loadVersionOptions(selectedSkillId.value, 'install')
}

async function install(): Promise<void> {
  if (!selectedSkillId.value || !selectedVersionId.value || installing.value) return
  installing.value = true
  try {
    await SkillApi.sharedInstall(
      selectedSkillId.value,
      selectedVersionId.value,
      { error: false, warning: false }
    )
    ElMessage.success(`已安装「${selectedSkill.value?.name || '技能'}」`)
    installVisible.value = false
    await refreshAll()
  } catch (error: any) {
    ElMessage.error(ApiUtil.message(error) || '安装共享技能失败')
  } finally {
    installing.value = false
  }
}

async function remove(items: any[]): Promise<void> {
  if (!items.length) return
  try {
    await ElMessageBox.confirm(
      `确认从共享空间卸载 ${items.length} 个技能？共享空间内同名技能目录及文件将一并删除，技能与版本记录不会被删除。`,
      '卸载共享技能',
      {
        type: 'warning',
        confirmButtonText: '卸载',
        cancelButtonText: '取消',
        distinguishCancelAndClose: true
      }
    )
    await SkillApi.sharedRemove(
      items.map((item) => item.id),
      { error: false, warning: false }
    )
    ElMessage.success('已从共享空间卸载')
    await refreshAll()
  } catch (error: any) {
    if ('cancel' === error || 'close' === error) return
    ElMessage.error(ApiUtil.message(error) || '卸载共享技能失败')
  }
}

async function openVersionChange(row: any): Promise<void> {
  versionTarget.value = row
  versionDialogVisible.value = true
  await loadVersionOptions(row.skillId, 'dialog')
}

async function changeVersion(): Promise<void> {
  const row = versionTarget.value
  if (!row || !dialogVersionId.value || versionChanging.value) return
  versionChanging.value = true
  try {
    await SkillApi.sharedInstall(
      row.skillId,
      dialogVersionId.value,
      { error: false, warning: false }
    )
    ElMessage.success('共享技能版本已更新')
    versionDialogVisible.value = false
    await refreshAll()
  } catch (error: any) {
    ElMessage.error(ApiUtil.message(error) || '更换共享技能版本失败')
  } finally {
    versionChanging.value = false
  }
}

function roleRows(row: any): Array<{ id: number; name: string }> {
  return Array.isArray(row.roles) ? row.roles : []
}

function installedCandidate(row: any): SharedSkillRow | null {
  return installedBySkillId.value.get(Number(row?.id)) ?? null
}

function roleText(row: any): string {
  const roles = roleRows(row)
  return roles.length ? roles.map((role) => role.name).join('、') : '全部登录用户'
}

function formatVersionSize(bytes: number): string {
  const size = Number(bytes) || 0
  if (!size) return '0 B'
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
  return `${(size / 1024 / 1024).toFixed(1)} MB`
}

function versionMeta(item: SkillVersionOption): string {
  return [
    formatVersionSize(item.fileSize),
    item.createdTime ? DateUtil.format(item.createdTime, 'YYYY-MM-DD HH:mm') : ''
  ].filter(Boolean).join(' · ')
}

function isCurrentDialogVersion(id: number): boolean {
  return Number(id) === Number(versionTarget.value?.versionId ?? 0)
}

function openVersions(row: any): void {
  void router.push({
    path: '/agent/plugin/skillVersion',
    query: { skillId: String(row.skillId) }
  })
}

onMounted(load)
</script>

<template>
  <div class="shared-skill-page">
    <section class="shared-overview">
      <div class="overview-copy">
        <div class="overview-title-row">
          <h1>共享技能空间</h1>
          <el-tag size="small" effect="plain" round>固定版本挂载</el-tag>
        </div>
        <p>
          安装时固定启用版本并完成共享卷物化。新版本发布后需显式更新，
          用户运行流程时只按技能授权角色挂载已安装版本。
        </p>
      </div>
      <div class="overview-stats">
        <div class="stat-item">
          <strong>{{ rows.length }}</strong>
          <span>已安装</span>
        </div>
        <div class="stat-item is-success">
          <strong>{{ readyCount }}</strong>
          <span>可挂载</span>
        </div>
        <div class="stat-item" :class="{ 'is-danger': issueCount > 0 }">
          <strong>{{ issueCount }}</strong>
          <span>需处理</span>
        </div>
      </div>
    </section>

    <el-splitter
      class="shared-workbench"
      :class="{
        'is-manage-hidden': !manageVisible,
        'is-resizing': splitterResizing
      }"
      @resize-start="splitterResizing = true"
      @resize-end="splitterResizing = false"
    >
      <el-splitter-panel class="shared-table-split-panel" :min="360">
        <section class="shared-table-pane">
        <div class="shared-table-toolbar">
          <el-space wrap :size="8">
            <el-button
              v-permit="'agent:skill:add'"
              type="primary"
              :icon="Plus"
              @click="openInstall"
            >
              安装技能
            </el-button>
            <el-button
              v-permit="'agent:skill:delete'"
              type="danger"
              plain
              :disabled="selection.length === 0"
              @click="remove(selection)"
            >
              批量卸载
            </el-button>
          </el-space>
          <el-space wrap :size="8">
            <el-input
              v-model="keyword"
              class="shared-search"
              clearable
              :prefix-icon="Search"
              placeholder="搜索技能或角色"
            />
            <el-select v-model="statusFilter" class="shared-filter">
              <el-option label="全部状态" value="all" />
              <el-option label="可挂载" value="ready" />
              <el-option label="需处理" value="error" />
            </el-select>
            <el-button
              :icon="FolderOpened"
              @click="manageVisible = !manageVisible"
            >
              {{ manageVisible ? '隐藏文件' : '显示文件' }}
            </el-button>
            <el-button :icon="Refresh" :loading="loading" @click="refreshAll">刷新</el-button>
          </el-space>
        </div>

        <el-alert
          v-if="loadError"
          class="list-error"
          type="error"
          :title="loadError"
          :closable="false"
          show-icon
        >
          <el-button link type="primary" @click="load">重新加载</el-button>
        </el-alert>

        <div class="shared-table-body">
          <el-table
            v-loading="loading"
            :data="filteredRows"
            row-key="id"
            height="100%"
            border
            table-layout="auto"
            @selection-change="(value: SharedSkillRow[]) => (selection = value)"
          >
            <el-table-column type="selection" width="48" />
            <el-table-column prop="skillName" label="技能" min-width="220">
              <template #default="{ row }">
                <div class="skill-cell">
                  <div class="skill-name-row">
                    <span class="skill-name">{{ row.skillName || `技能 #${row.skillId}` }}</span>
                    <el-tag v-if="row.error" type="danger" size="small" effect="plain">
                      异常
                    </el-tag>
                    <el-tag v-else type="success" size="small" effect="plain">
                      可挂载
                    </el-tag>
                  </div>
                  <div class="skill-desc">{{ row.description || '暂无描述' }}</div>
                  <div v-if="row.error" class="skill-error">{{ row.error }}</div>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="当前版本" min-width="140">
              <template #default="{ row }">
                <el-tag v-if="row.installedVersion" size="small" effect="plain">
                  {{ row.installedVersion.name }}
                </el-tag>
                <span v-else class="empty-text">未固定版本</span>
              </template>
            </el-table-column>
            <el-table-column label="授权角色" min-width="210">
              <template #default="{ row }">
                <div v-if="roleRows(row).length" class="role-list">
                  <el-tag
                    v-for="role in roleRows(row)"
                    :key="role.id"
                    size="small"
                    effect="plain"
                  >
                    {{ role.name }}
                  </el-tag>
                </div>
                <span v-else class="all-users">全部登录用户</span>
              </template>
            </el-table-column>
            <el-table-column label="安装时间" width="170">
              <template #default="{ row }">{{ DateUtil.format(row.installedTime) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="230" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click.stop="openVersions(row)">版本</el-button>
                <el-button
                  v-permit="'agent:skill:add'"
                  link
                  type="primary"
                  @click.stop="openVersionChange(row)"
                >
                  换版本
                </el-button>
                <el-button
                  v-permit="'agent:skill:delete'"
                  link
                  type="danger"
                  @click.stop="remove([row])"
                >
                  卸载
                </el-button>
              </template>
            </el-table-column>
            <template #empty>
              <el-empty
                :description="keyword || 'all' !== statusFilter ? '没有匹配的共享技能' : '共享空间还没有安装技能'"
                :image-size="72"
              >
                <el-button
                  v-if="!keyword && 'all' === statusFilter"
                  v-permit="'agent:skill:add'"
                  type="primary"
                  @click="openInstall"
                >
                  安装第一个技能
                </el-button>
              </el-empty>
            </template>
          </el-table>
        </div>
        </section>
      </el-splitter-panel>

      <el-splitter-panel
        v-if="manageVisible"
        v-model:size="filePaneWidth"
        class="shared-file-split-panel"
        :min="300"
        :max="720"
      >
        <aside class="shared-space-manage">
          <WorkspaceFiles
            ref="workspaceFilesRef"
            mode="shared"
            space-name="共享空间"
            :can-write="canWriteFiles"
            :can-delete="canDeleteFiles"
          />
        </aside>
      </el-splitter-panel>
    </el-splitter>

    <el-dialog
      v-model="installVisible"
      title="安装技能到共享空间"
      width="900px"
      class="shared-install-dialog"
      destroy-on-close
    >
      <div class="dialog-note">
        先选择技能，再选择要固定的启用版本。安装完成后，共享文件区会自动刷新。
      </div>
      <div class="install-grid">
        <section class="install-column install-skill-column">
          <div class="install-section-head">
            <div>
              <strong>选择技能</strong>
              <span>启用技能均可重新选择，已安装技能可更换固定版本</span>
            </div>
            <el-tag size="small" effect="plain">{{ candidateRows.length }} 个可选</el-tag>
          </div>
          <el-input
            v-model="candidateKeyword"
            clearable
            :prefix-icon="Search"
            placeholder="搜索技能名称、描述或授权角色"
          />
          <el-alert
            v-if="candidateError"
            class="candidate-error"
            type="error"
            :title="candidateError"
            :closable="false"
            show-icon
          >
            <el-button link type="primary" @click="loadCandidates">重新加载</el-button>
          </el-alert>
          <div v-loading="candidateLoading" class="candidate-panel">
            <button
              v-for="item in candidateRows"
              :key="item.id"
              type="button"
              class="candidate-row"
              :class="{ 'is-selected': Number(item.id) === Number(selectedSkillId) }"
              @click="selectCandidate(item)"
            >
              <span class="candidate-radio" aria-hidden="true" />
              <span class="candidate-main">
                <span class="candidate-title-row">
                  <strong>{{ item.name }}</strong>
                  <el-tag
                    v-for="role in roleRows(item).slice(0, 2)"
                    :key="role.id"
                    size="small"
                    effect="plain"
                  >
                    {{ role.name }}
                  </el-tag>
                  <span v-if="!roleRows(item).length" class="candidate-all-users">
                    全部登录用户
                  </span>
                  <el-tag v-if="installedCandidate(item)" size="small" type="success" effect="plain">
                    已安装
                    {{ installedCandidate(item)?.installedVersion?.name || '' }}
                  </el-tag>
                </span>
                <span class="candidate-desc">{{ item.description || '暂无描述' }}</span>
              </span>
            </button>
            <el-empty
              v-if="!candidateLoading && !candidateRows.length"
              description="没有可安装的技能"
              :image-size="64"
            />
          </div>
        </section>

        <section class="install-column install-version-column">
          <div class="install-section-head">
            <div>
              <strong>选择版本</strong>
              <span>安装后会固定该版本，直到再次更换</span>
            </div>
            <el-tag v-if="selectedSkill" size="small" effect="plain">
              {{ selectedSkill.name }}
            </el-tag>
          </div>
          <template v-if="selectedSkill">
            <div class="selected-skill-context">
              <span>正在安装</span>
              <strong>{{ selectedSkill.name }}</strong>
              <small>{{ roleText(selectedSkill) }}</small>
            </div>
            <div
              v-loading="versionLoading"
              class="version-card-list install-version-list"
              role="radiogroup"
              aria-label="安装版本"
            >
              <button
                v-for="(item, index) in versionOptions"
                :key="item.id"
                type="button"
                class="version-card"
                :class="{ 'is-selected': Number(item.id) === Number(selectedVersionId) }"
                role="radio"
                :aria-checked="Number(item.id) === Number(selectedVersionId)"
                @click="selectedVersionId = Number(item.id)"
              >
                <span class="version-card-radio" aria-hidden="true"><span /></span>
                <span class="version-card-content">
                  <span class="version-card-title">
                    <strong>{{ item.name }}</strong>
                    <el-tag v-if="0 === index" size="small" effect="plain">默认</el-tag>
                  </span>
                  <span class="version-card-desc">{{ item.description || '暂无版本说明' }}</span>
                  <span class="version-card-meta">{{ versionMeta(item) }}</span>
                </span>
              </button>
              <el-empty
                v-if="!versionLoading && !versionOptions.length"
                description="该技能没有启用版本"
                :image-size="56"
              >
                <span class="version-empty">请先在版本管理中上传并启用版本</span>
              </el-empty>
            </div>
          </template>
          <div v-else class="version-placeholder">
            <el-icon><FolderOpened /></el-icon>
            <strong>先从左侧选择技能</strong>
            <span>选择后可直接比较并点选可用版本</span>
          </div>
        </section>
      </div>
      <template #footer>
        <div class="install-footer">
          <span v-if="selectedSkill" class="selected-summary">
            已选择：{{ selectedSkill.name }}
            {{ selectedVersion ? ` · ${selectedVersion.name}` : '' }}
            · {{ roleText(selectedSkill) }}
          </span>
          <span v-else class="selected-summary">请选择一个技能和安装版本</span>
          <el-space>
            <el-button @click="installVisible = false">取消</el-button>
            <el-button
              type="primary"
              :loading="installing"
              :disabled="!selectedSkillId || !selectedVersionId"
              @click="install"
            >
              安装到共享空间
            </el-button>
          </el-space>
        </div>
      </template>
    </el-dialog>

    <el-dialog
      v-model="versionDialogVisible"
      title="更换共享技能版本"
      width="600px"
      destroy-on-close
    >
      <div class="dialog-note">
        当前固定版本：{{ versionTarget?.installedVersion?.name || '未固定版本' }}。
        更换后，新版本会立即用于后续 runtime 挂载，共享文件区会自动刷新。
      </div>
      <div
        v-loading="dialogVersionLoading"
        class="version-card-list change-version-list"
        role="radiogroup"
        aria-label="更换安装版本"
      >
        <button
          v-for="item in dialogVersions"
          :key="item.id"
          type="button"
          class="version-card"
          :class="{ 'is-selected': Number(item.id) === Number(dialogVersionId) }"
          role="radio"
          :aria-checked="Number(item.id) === Number(dialogVersionId)"
          @click="dialogVersionId = Number(item.id)"
        >
          <span class="version-card-radio" aria-hidden="true"><span /></span>
          <span class="version-card-content">
            <span class="version-card-title">
              <strong>{{ item.name }}</strong>
              <el-tag v-if="isCurrentDialogVersion(item.id)" size="small" effect="plain">
                当前版本
              </el-tag>
            </span>
            <span class="version-card-desc">{{ item.description || '暂无版本说明' }}</span>
            <span class="version-card-meta">{{ versionMeta(item) }}</span>
          </span>
        </button>
        <el-empty
          v-if="!dialogVersionLoading && !dialogVersions.length"
          description="没有可安装的启用版本"
          :image-size="56"
        />
      </div>
      <template #footer>
        <div class="change-footer">
          <span class="change-hint">
            {{ dialogVersion && dialogVersionChanged
              ? `将切换到 ${dialogVersion.name}`
              : '当前已安装所选版本' }}
          </span>
          <el-space>
            <el-button @click="versionDialogVisible = false">取消</el-button>
            <el-button
              type="primary"
              :loading="versionChanging"
              :disabled="!dialogVersionId || !dialogVersionChanged"
              @click="changeVersion"
            >
              确认更换
            </el-button>
          </el-space>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<style lang="scss" scoped>
.shared-skill-page {
  display: flex;
  height: 100%;
  min-width: 0;
  min-height: 0;
  box-sizing: border-box;
  flex-direction: column;
  gap: 12px;
  overflow: hidden;
  padding: 16px;
}

:global(.shared-install-dialog) {
  max-width: calc(100vw - 32px);
}

:global(.shared-install-dialog .el-dialog__body) {
  max-height: calc(100vh - 220px);
  overflow: auto;
}

.shared-overview {
  display: flex;
  min-width: 0;
  flex: none;
  align-items: center;
  justify-content: space-between;
  gap: 28px;
  padding: 15px 18px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
  background:
    linear-gradient(120deg, var(--el-bg-color) 0%, var(--el-bg-color) 58%, var(--el-color-primary-light-9) 100%);
  box-shadow: 0 1px 2px rgb(15 23 42 / 3%);
}

.overview-copy {
  min-width: 0;
  max-width: 900px;

  p {
    max-width: 820px;
    margin: 6px 0 0;
    color: var(--el-text-color-secondary);
    font-size: 12px;
    line-height: 1.7;
  }
}

.overview-title-row {
  display: flex;
  align-items: center;
  gap: 9px;

  h1 {
    margin: 0;
    color: var(--el-text-color-primary);
    font-size: 18px;
    font-weight: 600;
    line-height: 1.4;
  }
}

.overview-stats {
  display: flex;
  flex: none;
  gap: 7px;
}

.stat-item {
  display: flex;
  min-width: 76px;
  box-sizing: border-box;
  flex-direction: column;
  align-items: center;
  padding: 8px 11px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 9px;
  background: rgb(255 255 255 / 72%);

  strong {
    color: var(--el-text-color-primary);
    font-size: 18px;
    line-height: 1.2;
  }

  span {
    margin-top: 2px;
    color: var(--el-text-color-placeholder);
    font-size: 11px;
  }

  &.is-success {
    border-color: var(--el-color-success-light-8);
    background: var(--el-color-success-light-9);

    strong {
      color: var(--el-color-success);
    }
  }

  &.is-danger {
    border-color: var(--el-color-danger-light-8);
    background: var(--el-color-danger-light-9);

    strong {
      color: var(--el-color-danger);
    }
  }
}

.shared-workbench {
  position: relative;
  min-width: 0;
  min-height: 0;
  flex: 1;
}

.shared-workbench :deep(.el-splitter-bar__dragger) {
  width: 18px !important;
  cursor: ew-resize !important;
}

.shared-workbench :deep(.el-splitter-bar__dragger::before) {
  width: 1px;
  background: transparent;
  transition: background-color 0.18s;
}

.shared-workbench :deep(.el-splitter-bar__dragger::after) {
  display: block;
  width: 4px;
  height: 40px;
  border-radius: 999px;
  background: var(--el-border-color);
  opacity: 1;
  transition:
    background-color 0.18s,
    box-shadow 0.18s;
}

.shared-workbench :deep(.el-splitter-bar__dragger:hover::before),
.shared-workbench :deep(.el-splitter-bar__dragger-active::before) {
  background: transparent;
}

.shared-workbench :deep(.el-splitter-bar__dragger:hover::after),
.shared-workbench :deep(.el-splitter-bar__dragger-active::after) {
  background: var(--el-color-primary-light-3);
}

.shared-workbench :deep(.el-splitter-bar__dragger-active::after) {
  transform: translate(-50%, -50%);
  background: var(--el-color-primary);
  box-shadow: 0 0 0 3px var(--el-color-primary-light-9);
}

.shared-workbench.is-resizing {
  user-select: none;
}

.shared-workbench.is-resizing :deep(.el-splitter__mask) {
  background: rgb(15 23 42 / 1%);
}

.shared-table-split-panel,
.shared-file-split-panel {
  min-width: 0;
  min-height: 0;
  box-sizing: border-box;
  overflow: hidden;
}

.shared-table-pane {
  display: flex;
  height: 100%;
  margin-right: 8px;
  min-width: 0;
  min-height: 0;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
  background: var(--el-bg-color);
  box-shadow: 0 1px 2px rgb(15 23 42 / 3%);
}

.shared-workbench.is-manage-hidden .shared-table-pane {
  margin-right: 0;
}

.shared-table-toolbar {
  display: flex;
  min-width: 0;
  min-height: 60px;
  box-sizing: border-box;
  flex: none;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
  padding: 10px 14px;
  border-bottom: 1px solid var(--el-border-color-lighter);
  background: linear-gradient(180deg, var(--el-fill-color-extra-light), var(--el-bg-color));
}

.shared-search {
  width: 220px;
}

.shared-filter {
  width: 120px;
}

.list-error {
  flex: none;
  margin: 12px 14px 0;
}

.shared-table-body {
  min-width: 0;
  min-height: 0;
  flex: 1;
  padding: 10px 12px 12px;

  :deep(.el-table) {
    border-radius: 8px;
  }

  :deep(.el-table__inner-wrapper) {
    border-radius: 8px;
  }
}

.shared-space-manage {
  display: flex;
  height: 100%;
  margin: 0 8px;
  min-width: 0;
  min-height: 0;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
  background: var(--el-bg-color);
  box-shadow: 0 1px 2px rgb(15 23 42 / 3%);
  container-type: inline-size;

  :deep(.workspace-files) {
    background: var(--el-bg-color);
  }

  :deep(.workspace-toolbar) {
    height: 60px;
    padding: 0 12px;
    background: linear-gradient(180deg, var(--el-fill-color-extra-light), var(--el-bg-color));
  }

  :deep(.workspace-path) {
    padding: 7px 12px;
    border-bottom: 1px solid var(--el-border-color-lighter);
    background: var(--el-fill-color-extra-light);
  }

  :deep(.workspace-row) {
    padding: 8px 12px;
  }

  :deep(.workspace-footer) {
    background: var(--el-fill-color-extra-light);
  }
}

.skill-cell {
  min-width: 0;

  .skill-name-row {
    display: flex;
    align-items: center;
    gap: 8px;
  }

  .skill-name {
    min-width: 0;
    overflow: hidden;
    color: var(--el-text-color-primary);
    font-weight: 500;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .skill-desc,
  .skill-error {
    margin-top: 4px;
    overflow: hidden;
    font-size: 12px;
    line-height: 1.5;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .skill-desc {
    color: var(--el-text-color-placeholder);
  }

  .skill-error {
    color: var(--el-color-danger);
  }
}

.role-list {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.all-users,
.empty-text {
  color: var(--el-text-color-placeholder);
  font-size: 12px;
}

.dialog-note {
  margin-bottom: 14px;
  padding: 11px 13px;
  border: 1px solid var(--el-color-primary-light-8);
  border-left: 3px solid var(--el-color-primary-light-5);
  border-radius: 8px;
  background: var(--el-color-primary-light-9);
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.7;
}

.install-grid {
  display: grid;
  min-height: 460px;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: 14px;
}

.install-column {
  display: flex;
  min-width: 0;
  min-height: 0;
  flex-direction: column;
  gap: 12px;
  padding: 14px;
  overflow: hidden;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
  box-shadow: 0 1px 2px rgb(15 23 42 / 3%);
}

.install-skill-column {
  background: var(--el-fill-color-extra-light);
}

.install-section-head {
  display: flex;
  min-width: 0;
  flex: none;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;

  > div {
    display: flex;
    min-width: 0;
    flex-direction: column;
    gap: 3px;
  }

  strong {
    color: var(--el-text-color-primary);
    font-size: 14px;
    font-weight: 600;
  }

  span {
    color: var(--el-text-color-placeholder);
    font-size: 11px;
  }
}

.candidate-error {
  flex: none;
}

.candidate-panel {
  min-height: 0;
  flex: 1;
  overflow: auto;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-bg-color);
}

.candidate-row {
  display: flex;
  width: 100%;
  min-width: 0;
  align-items: flex-start;
  gap: 10px;
  padding: 11px 12px;
  border: none;
  border-bottom: 1px solid var(--el-border-color-lighter);
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
  transition:
    background-color 0.16s,
    box-shadow 0.16s;

  &:last-child {
    border-bottom: none;
  }

  &:hover {
    background: var(--el-fill-color-lighter);
  }

  &.is-selected {
    background: var(--el-color-primary-light-9);
    box-shadow: inset 3px 0 0 var(--el-color-primary);
  }

  &:focus-visible {
    position: relative;
    z-index: 1;
    outline: 2px solid var(--el-color-primary-light-5);
    outline-offset: -2px;
  }
}

.candidate-radio,
.version-card-radio {
  display: inline-flex;
  width: 16px;
  height: 16px;
  box-sizing: border-box;
  flex: none;
  align-items: center;
  justify-content: center;
  border: 1px solid var(--el-border-color-darker);
  border-radius: 50%;
  background: var(--el-bg-color);
}

.candidate-radio {
  margin-top: 2px;

  .candidate-row.is-selected & {
    border-color: var(--el-color-primary);
    box-shadow: inset 0 0 0 4px var(--el-color-primary);
  }
}

.candidate-main {
  min-width: 0;
  flex: 1;
}

.candidate-title-row {
  display: flex;
  min-width: 0;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;

  strong {
    color: var(--el-text-color-primary);
    font-size: 13px;
  }
}

.candidate-all-users,
.candidate-desc {
  color: var(--el-text-color-placeholder);
  font-size: 12px;
}

.candidate-desc {
  display: -webkit-box;
  margin-top: 5px;
  overflow: hidden;
  line-height: 1.5;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.selected-skill-context {
  display: grid;
  flex: none;
  grid-template-columns: auto minmax(0, 1fr);
  gap: 3px 8px;
  padding: 10px 11px;
  border: 1px solid var(--el-color-primary-light-8);
  border-radius: 8px;
  background: var(--el-color-primary-light-9);

  span {
    color: var(--el-text-color-placeholder);
    font-size: 11px;
  }

  strong,
  small {
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  strong {
    color: var(--el-text-color-primary);
    font-size: 13px;
    font-weight: 500;
  }

  small {
    grid-column: 2;
    color: var(--el-text-color-secondary);
    font-size: 11px;
  }
}

.version-card-list {
  display: flex;
  min-height: 0;
  flex-direction: column;
  gap: 8px;
}

.install-version-list {
  flex: 1;
  overflow: auto;
  padding-right: 2px;
}

.change-version-list {
  max-height: min(430px, calc(100vh - 300px));
  overflow: auto;
}

.version-card {
  display: flex;
  width: 100%;
  min-width: 0;
  box-sizing: border-box;
  flex: none;
  align-items: flex-start;
  gap: 10px;
  padding: 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 9px;
  background: var(--el-bg-color);
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
  transition:
    border-color 0.16s,
    background-color 0.16s,
    box-shadow 0.16s;

  &:hover {
    border-color: var(--el-color-primary-light-5);
    background: var(--el-fill-color-lighter);
  }

  &.is-selected {
    border-color: var(--el-color-primary-light-3);
    background: var(--el-color-primary-light-9);
    box-shadow: 0 0 0 1px var(--el-color-primary-light-7);
  }

  &:focus-visible {
    outline: 2px solid var(--el-color-primary-light-5);
    outline-offset: 2px;
  }
}

.version-card-radio {
  margin-top: 1px;

  > span {
    display: block;
    width: 8px;
    height: 8px;
    border-radius: 50%;
    background: transparent;
  }

  .version-card.is-selected & {
    border-color: var(--el-color-primary);

    > span {
      background: var(--el-color-primary);
    }
  }
}

.version-card-content {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 5px;
}

.version-card-title {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 7px;

  strong {
    min-width: 0;
    overflow: hidden;
    color: var(--el-text-color-primary);
    font-size: 13px;
    font-weight: 600;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}

.version-card-desc {
  display: -webkit-box;
  overflow: hidden;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.55;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.version-card-meta {
  color: var(--el-text-color-placeholder);
  font-size: 11px;
}

.version-placeholder {
  display: flex;
  min-height: 0;
  flex: 1;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 7px;
  border: 1px dashed var(--el-border-color);
  border-radius: 9px;
  background: var(--el-fill-color-extra-light);
  color: var(--el-text-color-placeholder);

  .el-icon {
    color: var(--el-color-primary-light-5);
    font-size: 30px;
  }

  strong {
    color: var(--el-text-color-secondary);
    font-size: 13px;
    font-weight: 500;
  }

  span {
    font-size: 11px;
  }
}

.version-empty {
  color: var(--el-color-warning);
  font-size: 12px;
}

.install-footer,
.change-footer {
  display: flex;
  min-width: 0;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.selected-summary,
.change-hint {
  min-width: 0;
  overflow: hidden;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.change-hint {
  color: var(--el-text-color-regular);
}

@container (max-width: 330px) {
  .shared-space-manage :deep(.workspace-toolbar) {
    gap: 6px;
    padding: 0 10px;
  }

  .shared-space-manage :deep(.workspace-secondary-action) {
    width: 30px;
    padding: 0;
  }

  .shared-space-manage :deep(.workspace-secondary-action span) {
    display: none;
  }
}

@media (max-width: 980px) {
  .install-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .install-column {
    min-height: 340px;
  }
}

@media (max-width: 760px) {
  .shared-skill-page {
    gap: 10px;
    padding: 10px;
  }

  .shared-overview {
    align-items: stretch;
    flex-direction: column;
    gap: 12px;
  }

  .overview-stats .stat-item {
    flex: 1;
  }

  .shared-table-toolbar {
    align-items: stretch;
    flex-direction: column;
  }

  .shared-search,
  .shared-filter {
    width: 100%;
  }

  .install-footer,
  .change-footer {
    align-items: stretch;
    flex-direction: column;
  }

  .selected-summary,
  .change-hint {
    white-space: normal;
  }
}
</style>
