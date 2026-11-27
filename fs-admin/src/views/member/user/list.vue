<script setup lang="ts">
import { onMounted, ref } from 'vue';
import type { FormInstance, TableInstance } from 'element-plus';
import RouteUtil from '@/utils/RouteUtil'
import { useRoute, useRouter } from 'vue-router';
import UserApi from '@/api/member/UserApi';
import RoleApi from '@/api/member/RoleApi';
import ApiUtil from '@/utils/ApiUtil';
import DateUtil from '@/utils/DateUtil';
import TableUtil from '@/utils/TableUtil';

const route = useRoute()
const router = useRouter()
const tableRef = ref<TableInstance>()
const loading = ref(false)
const searchable = ref(true)
const columns = ref([
  { prop: 'id', label: 'ID' },
  { prop: 'serial', label: '账号' },
  { prop: 'name', label: '名称' },
  { prop: 'email', label: '邮箱' },
  { prop: 'phone', label: '手机' },
  { prop: 'sort', label: '排序' },
  { prop: 'statusText', label: '状态' },
  { prop: 'role', label: '角色', slot: 'role' },
  { prop: 'lockedTime', label: '锁定时间', formatter: DateUtil.render },
  { prop: 'createdTime', label: '创建时间', formatter: DateUtil.render, hide: true },
  { prop: 'updatedTime', label: '修改时间', formatter: DateUtil.render, hide: true },
  { prop: 'deletedTime', label: '删除时间', formatter: DateUtil.render, hide: true },
  { prop: 'loginIp', label: '登录IP', hide: true },
  { prop: 'loginTime', label: '登录时间', formatter: DateUtil.render, hide: true },
  { prop: 'description', label: '描述', hide: true },
])
const config = ref({
  ready: false,
  sorts: {},
  status: {},
})
const rows = ref([])
const filterRef = ref<FormInstance>()
const filters = ref(RouteUtil.query2filter(route, { advanced: false, roleIds: [], deleted: '' }))
const pagination = ref(RouteUtil.pagination(filters.value))
const selection: any = ref([])
const handleRefresh = (filter2query: boolean, keepPage: boolean) => {
  tableRef.value?.clearSelection()
  Object.assign(filters.value, RouteUtil.pagination2filter(pagination.value, keepPage))
  filter2query && RouteUtil.filter2query(route, router, filters.value)
  loading.value = true
  UserApi.list(filters.value).then((result: any) => {
    RouteUtil.result2pagination(pagination.value, result)
    rows.value = result.data.rows
  }).catch(() => {}).finally(() => {
    loading.value = false
  })
}
onMounted(() => {
  handleRefresh(false, true)
  UserApi.config().then(result => {
    Object.assign(config.value, { ready: true }, ApiUtil.data(result))
  }).catch(() => {})
})
const infoVisible = ref(false)
const formVisible = ref(false)
const formLoading = ref(false)
const form: any = ref({})
const formRef: any = ref<FormInstance>()
const rules = ref({
  serial: [{ required: true, message: '请输入账号', trigger: 'blur' }],
  name: [{ required: true, message: '请输入账号名称', trigger: 'blur' }],
  status: [{ required: true, message: '请选择状态', trigger: 'change' }]
})
const handleAdd = () => {
  form.value = {
    status: '1',
    roleIds: [],
  }
  formVisible.value = true
}
const handleShow = (scope: any) => {
  form.value = Object.assign({}, scope.row)
  infoVisible.value = true
}
const handleEdit = (scope: any) => {
  form.value = Object.assign({}, scope.row, {
    status: scope.row.status + '',
    lockedTime: DateUtil.format(scope.row.lockedTime),
    // 授权角色以逗号分隔维护在用户实体中，接口已转换为数组返回
    roleIds: scope.row.roleIds ? scope.row.roleIds : (scope.row.roles ? scope.row.roles.map((item: any) => item.id) : [])
  })
  formVisible.value = true
}
const handleSubmit = () => {
  formRef.value?.validate((valid: boolean) => {
    if (!valid || formLoading.value) return
    formLoading.value = true
    UserApi.save(form.value, { success: true }).then(result => {
      handleRefresh(false, true)
      formVisible.value = false
    }).catch(() => {}).finally(() => {
      formLoading.value = false
    })
  })
}
const handleDelete = () => {
  TableUtil.selection(selection.value).then((ids: any) => {
    loading.value = true
    UserApi.delete(ids, { success: true }).then(() => {
      handleRefresh(false, true)
    }).catch(() => {
      loading.value = false
    })
  }).catch(() => {})
}
</script>

<template>
  <el-card :bordered="false" shadow="never" class="fs-table-search" v-show="searchable">
    <form-search ref="filterRef" :model="filters">
      <form-search-item label="" prop="deleted">
        <form-deleted v-model="filters.deleted" @change="handleRefresh(true, false)" />
      </form-search-item>
      <form-search-item label="帐号" prop="serial">
        <el-input v-model="filters.serial" clearable />
      </form-search-item>
      <form-search-item label="名称" prop="name">
        <el-input v-model="filters.name" clearable />
      </form-search-item>
      <form-search-item actions>
        <el-button type="primary" @click="handleRefresh(true, false)" :loading="loading">查询</el-button>
        <el-button @click="filterRef?.resetFields()">重置</el-button>
        <button-advanced v-model="filters.advanced" />
      </form-search-item>
      <template v-if="filters.advanced">
        <form-search-item label="邮箱" prop="email">
          <el-input v-model="filters.email" clearable />
        </form-search-item>
        <form-search-item label="手机" prop="phone">
          <el-input v-model="filters.phone" clearable />
        </form-search-item>
        <form-search-item label="角色" prop="roleIds">
          <form-select v-model="filters.roleIds" :callback="RoleApi.list" multiple clearable />
        </form-search-item>
        <form-search-item label="状态" prop="status">
          <el-select v-model="filters.status" placeholder="请选择" clearable>
            <el-option v-for="(value, key) in config.status" :key="key" :value="key" :label="value" />
          </el-select>
        </form-search-item>
        <form-search-item label="注册IP" prop="createdIp">
          <el-input v-model="filters.createdIp" clearable />
        </form-search-item>
        <form-search-item label="登录IP" prop="loginIp">
          <el-input v-model="filters.loginIp" clearable />
        </form-search-item>
        <form-search-item label="ID" prop="id" :span="12">
          <el-input v-model="filters.id" clearable />
        </form-search-item>
        <form-search-item label="创建开始时间" prop="createdTimeBegin">
          <form-date-picker v-model="filters.createdTimeBegin" placeholder="开始时间" />
        </form-search-item>
        <form-search-item label="创建结束时间" prop="createdTimeEnd">
          <form-date-picker v-model="filters.createdTimeEnd" placeholder="结束时间" />
        </form-search-item>
        <form-search-item label="修改开始时间" prop="updatedTimeBegin">
          <form-date-picker v-model="filters.updatedTimeBegin" placeholder="开始时间" />
        </form-search-item>
        <form-search-item label="修改结束时间" prop="updatedTimeEnd">
          <form-date-picker v-model="filters.updatedTimeEnd" placeholder="结束时间" />
        </form-search-item>
        <form-search-item label="登录开始时间" prop="loginTimeBegin">
          <form-date-picker v-model="filters.loginTimeBegin" placeholder="开始时间" />
        </form-search-item>
        <form-search-item label="登录结束时间" prop="loginTimeEnd">
          <form-date-picker v-model="filters.loginTimeEnd" placeholder="结束时间" />
        </form-search-item>
        <form-search-item label="锁定开始时间" prop="lockedTimeBegin">
          <form-date-picker v-model="filters.lockedTimeBegin" placeholder="开始时间" />
        </form-search-item>
        <form-search-item label="锁定结束时间" prop="lockedTimeEnd">
          <form-date-picker v-model="filters.lockedTimeEnd" placeholder="结束时间" />
        </form-search-item>
        <form-search-item label="删除开始时间" prop="deletedTimeBegin">
          <form-date-picker v-model="filters.deletedTimeBegin" placeholder="开始时间" />
        </form-search-item>
        <form-search-item label="删除结束时间" prop="deletedTimeEnd">
          <form-date-picker v-model="filters.deletedTimeEnd" placeholder="结束时间" />
        </form-search-item>
      </template>
    </form-search>
  </el-card>
  <el-card :bordered="false" shadow="never" class="fs-table-card">
    <div class="fs-table-toolbar flex-between">
      <el-space>
        <button-add v-permit="'member:user:add'" @click="handleAdd" />
        <button-delete v-permit="'member:user:delete'" :disabled="selection.length === 0" @click="handleDelete" />
      </el-space>
      <el-space>
        <button-search @click="searchable = !searchable" />
        <button-refresh @click="handleRefresh(true, true)" :loading="loading" />
        <TableColumnSetting v-model="columns" :table="tableRef" :loading="loading" />
        <TableSort v-model="filters.sort" :columns="columns" :sortable="config.sorts" :loading="loading" @change="handleRefresh(true, true)" />
      </el-space>
    </div>
    <el-table
      ref="tableRef"
      :data="rows"
      :row-key="(record: any) => record.id"
      :border="true"
      v-loading="loading"
      table-layout="auto"
      @selection-change="(s: any) => selection = s"
    >
      <el-table-column type="selection" />
      <TableColumn :columns="columns">
        <template #role="scope">
          <el-space><el-tag v-for="item in scope.row.roles" :key="item.id">{{ item.name }}</el-tag></el-space>
        </template>
      </TableColumn>
      <el-table-column label="操作">
        <template #default="scope">
          <el-button link @click="handleShow(scope)" v-permit="'member:user:'">查看</el-button>
          <el-button link @click="handleEdit(scope)" v-if="scope.row.deletedTime == 0" v-permit="'member:user:modify'">编辑</el-button>
        </template>
      </el-table-column>
    </el-table>
    <TablePagination v-model="pagination" :loading="loading" @change="handleRefresh(true, true)" />
  </el-card>
  <el-drawer v-model="infoVisible" :title="'信息查看 - ' + form.id">
    <el-form :model="form" label-width="auto">
      <el-form-item label="账号">{{ form.serial }}</el-form-item>
      <el-form-item label="名称">{{ form.name }}</el-form-item>
      <el-form-item label="邮箱">{{ form.email }}</el-form-item>
      <el-form-item label="手机">{{ form.phone }}</el-form-item>
      <el-form-item label="排序">{{ form.sort }}</el-form-item>
      <el-form-item label="状态">{{ form.statusText }}</el-form-item>
      <el-form-item label="角色">
        <el-space><el-tag v-for="item in form.roles" :key="item.id">{{ item.name }}</el-tag></el-space>
      </el-form-item>
      <el-form-item label="描述">{{ form.description ? form.description : '暂无' }}</el-form-item>
      <el-form-item label="锁定时间">{{ DateUtil.format(form.lockedTime) }}</el-form-item>
      <el-form-item label="登录IP">{{ form.loginIp }}</el-form-item>
      <el-form-item label="登录时间">{{ DateUtil.format(form.loginTime) }}</el-form-item>
      <el-form-item label="创建者">{{ form.createdUserInfo?.name }}</el-form-item>
      <el-form-item label="创建时间">{{ DateUtil.format(form.createdTime) }}</el-form-item>
      <el-form-item label="注册IP">{{ form.createdIp }}</el-form-item>
      <el-form-item label="修改者">{{ form.updatedUserInfo?.name }}</el-form-item>
      <el-form-item label="修改时间">{{ DateUtil.format(form.updatedTime) }}</el-form-item>
      <el-form-item label="删除者">{{ form.deletedUserInfo?.name }}</el-form-item>
      <el-form-item label="删除时间">{{ DateUtil.format(form.deletedTime) }}</el-form-item>
    </el-form>
  </el-drawer>
  <el-drawer v-model="formVisible" :close-on-click-modal="false" :show-close="false" :destroy-on-close="true">
    <template #header="{ close, titleId, titleClass }">
      <h4 :id="titleId" :class="titleClass">{{ '信息' + (form.id ? ('修改 - ' + form.id) : '添加') }}</h4>
      <el-space>
        <el-button type="primary" @click="handleSubmit" :loading="formLoading">确定</el-button>
        <el-button @click="close">取消</el-button>
      </el-space>
    </template>
    <el-form ref="formRef" :model="form" :rules="rules" label-width="auto">
      <el-form-item label="账号" prop="serial">
        <el-input v-model="form.serial" :disabled="form.id ? true : false" />
      </el-form-item>
      <el-form-item label="名称" prop="name">
        <el-input v-model="form.name" />
      </el-form-item>
      <el-form-item label="邮箱" prop="email">
        <el-input v-model="form.email" />
      </el-form-item>
      <el-form-item label="手机" prop="phone">
        <el-input v-model="form.phone" />
      </el-form-item>
      <el-form-item label="密码">
        <el-input type="password" v-model="form.password" show-password placeholder="留空时不对密码做任何处理" />
      </el-form-item>
      <el-form-item label="排序">
        <el-input-number v-model="form.sort" />
      </el-form-item>
      <el-form-item label="状态" prop="status">
        <el-select v-model="form.status" placeholder="请选择">
          <el-option v-for="(value, key) in config.status" :key="key" :value="key" :label="value" />
        </el-select>
      </el-form-item>
      <el-form-item label="角色" prop="roleIds">
        <form-select v-model="form.roleIds" :callback="RoleApi.list" multiple clearable />
      </el-form-item>
      <el-form-item label="锁定">
        <form-date-picker v-model="form.lockedTime" placeholder="非空时锁定指定时长" />
      </el-form-item>
      <el-form-item label="描述">
        <el-input type="textarea" v-model="form.description" />
      </el-form-item>
    </el-form>
  </el-drawer>
</template>

<style lang="scss" scoped>
</style>
