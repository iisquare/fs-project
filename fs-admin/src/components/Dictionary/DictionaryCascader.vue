<script setup lang="ts">
/**
 * 字典级联选择器 - 基于字典数据源的级联选择组件，支持懒加载和层级限制。
 *
 * @v-model  {*}         选中值（双向绑定主值），多选时为数组
 * @prop     {String}     dictionary     - 字典标识（必填），用于从后端加载字典数据
 * @prop     {Boolean}    multiple       - 是否多选，默认 false
 * @prop     {Boolean}    clearable      - 是否可清空，默认 false
 * @prop     {Boolean}    filterable     - 是否可搜索，默认 false；懒加载时启用远程关键词检索
 * @prop     {Boolean}    lazy           - 是否懒加载，默认 false
 * @prop     {Boolean}    checkStrictly  - 是否严格选择（父子不关联），默认 false
 * @prop     {Boolean}    showAllLevels  - 是否显示完整路径，默认 true
 * @prop     {String}     placeholder    - 占位文本，默认"请选择"
 * @prop     {Number}     level          - 层级限制(0=不限制)，通过 v-model:level 传入，默认 0
 *
 * @example
 * <dictionary-cascader v-model="selected" dictionary="AREA" />
 * <dictionary-cascader v-model="selected" dictionary="DEPT" :lazy="true" filterable v-model:level="3" />
 */
import DictionaryApi from '@/api/member/DictionaryApi';
import { computed, nextTick, onMounted, ref } from 'vue';
import type { CascaderOption, CascaderProps } from 'element-plus'

interface DictionaryOption extends CascaderOption {
  id: number
  parentId: number | null
  label: string
  value: string
  leaf: boolean
  matched: boolean
  children?: DictionaryOption[]
}

const props = defineProps({
  multiple: { type: Boolean, default: false },
  clearable: { type: Boolean, default: false },
  filterable: { type: Boolean, default: false },
  dictionary: { type: String, required: true },
  placeholder: { type: String, default: '请选择' },
  showAllLevels: { type: Boolean, default: true },
  checkStrictly: { type: Boolean, default: false },
  lazy: { type: Boolean, default: false },
})

const model: any = defineModel()
const level = defineModel('level', { type: Number, default: 0 })
const options = ref<DictionaryOption[]>([])
const searchOptions = ref<DictionaryOption[]>([])
const searchMode = ref(false)
let filterSerial = 0
let searchCheckedPaths: any[][] = []

const normalizeOption = (item: any): DictionaryOption => {
  const id = Number(item.id)
  const value = item.value ?? String(id)
  return {
    id,
    parentId: item.parentId === null || item.parentId === undefined ? null : Number(item.parentId),
    label: item.label || String(value),
    value: String(value),
    leaf: Boolean(item.leaf),
    matched: Boolean(item.matched),
  }
}

const cascaderProps = computed<CascaderProps>(() => ({
  multiple: props.multiple,
  checkStrictly: props.checkStrictly,
  lazy: props.lazy && !searchMode.value,
  lazyLoad(node, resolve) {
    const params = {
      dictionary: props.dictionary,
      parentId: node.data?.id ?? 0,
    }
    DictionaryApi.options(params).then((result: any) => {
      resolve(result.data.map((item: any) => {
        const depth = node.level + 1
        item.leaf = item.leaf || (level.value > 0 && depth >= level.value)
        return item
      }))
    }).catch(() => resolve([]))
  },
}))

const displayOptions = computed(() => searchMode.value ? searchOptions.value : options.value)

const reload = () => {
  const params = {
    dictionary: props.dictionary
  }
  if (props.lazy) { // 懒加载由组件在展开时请求，不预取整棵字典树
    // 组件自身会自动加载相应层级，无需手动处理或后端兼容
  } else { // 加载全部字典项
    DictionaryApi.options(params).then((result: any) => {
      options.value = level.value > 0 ? limitLevel(result.data, 1) : result.data
    }).catch(() => {
      options.value = []
    })
  }
}

/** 非懒加载时也按层级裁剪，避免业务字段选择到字典更深层。 */
const limitLevel = (list: any[], depth: number): any[] => {
  return (list ?? []).map((item: any) => {
    const reached = depth >= level.value
    return {
      ...item,
      leaf: reached || item.leaf,
      children: reached ? undefined : limitLevel(item.children ?? [], depth + 1),
    }
  })
}

/**
 * 远程搜索结果以“祖先链 + 命中节点”返回，这里还原成 Cascader 需要的临时树。
 * 非严格模式只展示可选择的叶子；达到层级上限的节点同样视为可选叶子。
 */
const buildSearchTree = (rows: any[]): DictionaryOption[] => {
  const roots: DictionaryOption[] = []
  const nodes = new Map<number, DictionaryOption>()
  for (const row of rows ?? []) {
    const ancestors = Array.isArray(row.ancestors) ? row.ancestors : []
    const depth = ancestors.length + 1
    if (level.value > 0 && depth > level.value) continue
    const option = normalizeOption(row)
    const effectiveLeaf = option.leaf || (level.value > 0 && depth >= level.value)
    if (!props.checkStrictly && !effectiveLeaf) continue
    const chain = [...ancestors, row]
    let parent: DictionaryOption | undefined
    chain.forEach((raw, index) => {
      const current = normalizeOption(raw)
      const matched = index === chain.length - 1
      let node = nodes.get(current.id)
      if (!node) {
        node = { ...current, leaf: matched && effectiveLeaf, matched: false, children: [] }
        nodes.set(current.id, node)
        if (parent) parent.children!.push(node)
        else roots.push(node)
      }
      if (matched) {
        node.matched = true
        node.leaf = effectiveLeaf
      }
      parent = node
    })
  }
  for (const node of nodes.values()) {
    if (node.children?.length) node.leaf = false
    else delete node.children
  }
  return roots
}

const pathKey = (path: any[]) => JSON.stringify(path)

const normalizeModelPaths = (value: any): any[][] => {
  if (!Array.isArray(value)) return []
  return value.filter(Array.isArray).map(path => [...path])
}

/** 找出当前搜索结果树中实际可被 Element Plus 回显的已选项。 */
const collectSelectablePaths = (tree: DictionaryOption[]) => {
  const keys = new Set<string>()
  const visit = (nodes: DictionaryOption[], parents: any[]) => {
    for (const node of nodes) {
      const path = [...parents, node.value]
      if (props.checkStrictly || node.leaf) keys.add(pathKey(path))
      if (node.children?.length) visit(node.children, path)
    }
  }
  visit(tree, [])
  return keys
}

const restoreBrowse = () => {
  filterSerial += 1
  searchMode.value = false
  searchOptions.value = []
  searchCheckedPaths = []
}

const beforeFilter = async (value: string) => {
  if (!props.lazy) return true
  const keyword = (value || '').trim()
  const serial = ++filterSerial
  if (!keyword) {
    searchMode.value = false
    searchOptions.value = []
    return false
  }
  if (searchMode.value) searchOptions.value = []
  try {
    const result: any = await DictionaryApi.options({
      dictionary: props.dictionary,
      keyword,
      limit: 50,
      withAncestors: true,
    })
    if (serial !== filterSerial) return Promise.reject(new Error('search superseded'))
    const tree = buildSearchTree(result.data)
    const selectable = collectSelectablePaths(tree)
    searchCheckedPaths = normalizeModelPaths(model.value).filter(path => selectable.has(pathKey(path)))
    searchOptions.value = tree
    searchMode.value = true
    await nextTick()
    return true
  } catch (error) {
    if (serial === filterSerial) {
      restoreBrowse()
    }
    return Promise.reject(error)
  }
}

const filterMethod = (node: any, keyword: string) => {
  if (searchMode.value) return Boolean(node.data?.matched)
  return String(node.text ?? '').includes(keyword)
}

const handleVisibleChange = (visible: boolean) => {
  if (!visible && props.lazy) restoreBrowse()
}

/**
 * Element Plus 多选搜索只保留当前临时树中的选中节点。
 * 用前后快照做增量合并，确保跨关键词选择的已选项不会被后一次搜索覆盖。
 */
const handleModelUpdate = (value: any) => {
  if (!(props.lazy && props.filterable && props.multiple && searchMode.value && Array.isArray(value))) {
    model.value = value
    return
  }
  const current = normalizeModelPaths(value)
  const before = new Set(searchCheckedPaths.map(pathKey))
  const after = new Set(current.map(pathKey))
  const removed = new Set([...before].filter(key => !after.has(key)))
  const added = current.filter(path => !before.has(pathKey(path)))
  const merged = normalizeModelPaths(model.value).filter(path => !removed.has(pathKey(path)))
  const existing = new Set(merged.map(pathKey))
  for (const path of added) {
    const key = pathKey(path)
    if (!existing.has(key)) merged.push(path)
    existing.add(key)
  }
  model.value = merged
  searchCheckedPaths = current
}

const handleClear = () => {
  if (!props.lazy) return
  if (props.multiple) model.value = []
  restoreBrowse()
}

onMounted(async () => {
  reload()
})
</script>

<template>
  <el-cascader
    :model-value="model"
    :options="displayOptions"
    :props="cascaderProps"
    :clearable="props.clearable"
    :filterable="props.filterable"
    :filter-method="filterMethod"
    :before-filter="beforeFilter"
    :debounce="250"
    :placeholder="props.placeholder"
    :show-all-levels="props.showAllLevels"
    @update:model-value="handleModelUpdate"
    @visible-change="handleVisibleChange"
    @clear="handleClear"
  />
</template>

<style lang="scss" scoped>
</style>
