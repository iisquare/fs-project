<script setup lang="ts">
import { computed, ref } from 'vue';
import { Search } from '@element-plus/icons-vue';
import DateUtil from '@/utils/DateUtil';
import { useUserStore } from '@/stores/user';

const user = useUserStore()
const keyword = ref('')

const applications = computed(() => (user.menu || []).filter((item: any) => item.url !== '/'))
const filteredApplications = computed(() => {
  const query = keyword.value.trim().toLowerCase()
  if (!query) return applications.value
  return applications.value.filter((item: any) =>
    [item.name, item.description].some((text) => String(text || '').toLowerCase().includes(query))
  )
})

</script>

<template>
  <div class="card flex-between">
    <div class="flex-start left">
      <layout-icon name="layout.logo" class="brand-logo" />
      <div class="flex-column">
        <div class="title">{{ DateUtil.hello() }}，{{ user.info.name }}</div>
        <div class="description">技术中台、数据中台、AI中台、业务中台一体化服务平台</div>
      </div>
    </div>
    <div class="flex-end right">
      <el-space :size="60">
        <el-statistic title="应用" :value="user.menu.length - 1"></el-statistic>
        <el-statistic title="权限" :value="Object.keys(user.resource).length"></el-statistic>
      </el-space>
    </div>
  </div>
  <div class="apps">
    <div class="apps-toolbar">
      <div class="apps-heading">
        <span>全部应用</span>
        <small>{{ filteredApplications.length }} / {{ applications.length }}</small>
      </div>
      <el-input
        v-model="keyword"
        class="app-search"
        :prefix-icon="Search"
        placeholder="搜索应用名称或功能"
        clearable
        aria-label="搜索应用"
      />
    </div>
    <el-row v-if="filteredApplications.length" :gutter="20">
      <template v-for="item in filteredApplications" :key="item.id">
        <el-col :span="8">
          <router-link :to="item.url" :target="item.target">
            <el-card shadow="hover">
              <div class="main">
                <div class="logo">
                  <el-avatar :size="50"><LayoutIcon :name="item.icon" :size="36" /></el-avatar>
                </div>
                <div class="text flex-column">
                  <div class="title">{{ item.name }}</div>
                  <div class="description">{{ item.description }}</div>
                </div>
              </div>
              <template #footer>进入</template>
            </el-card>
          </router-link>
        </el-col>
      </template>
    </el-row>
    <el-empty v-else :image-size="76" description="没有找到匹配的应用">
      <el-button @click="keyword = ''">清空搜索</el-button>
    </el-empty>
  </div>
</template>

<style lang="scss" scoped>
.card {
  --fs-logo-start: #8edbff;
  --fs-logo-middle: #669cff;
  --fs-logo-end: #8a7cf7;
  width: 100%;
  height: 120px;
  overflow: hidden;
  background: linear-gradient(108deg, #fff 42%, #f4f9ff 100%);
  border-bottom: 1px solid #e8e8e8;
  .left {
    height: 100%;
    width: 50%;
    padding: 0 10px;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    .brand-logo {
      margin: 0 30px;
      font-size: 72px;
      color: var(--fs-brand-color);
    }
    .title {
      font-size: 20px;
      line-height: 28px;
      font-weight: 500;
      color: rgba(0, 0, 0, 0.85);
    }
    .description {
      padding: 10px 0;
      color: rgb(153 153 153);
    }
  }
  .right {
    height: 100%;
    width: 50%;
    padding: 0 60px;
    :deep(.el-statistic) {
      text-align: center;
      --el-statistic-title-font-size: 14px;
      --el-statistic-content-font-size: 24px;

      .el-statistic__number {
        color: var(--el-color-primary);
        font-weight: 600;
      }
    }
  }
}
.apps {
  padding: 30px;
  .apps-toolbar {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 20px;
    margin-bottom: 18px;
  }
  .apps-heading {
    display: flex;
    align-items: center;
    gap: 9px;
    color: var(--el-text-color-primary);
    font-size: 16px;
    font-weight: 600;

    small {
      display: inline-flex;
      align-items: center;
      height: 22px;
      padding: 0 8px;
      color: var(--el-text-color-secondary);
      font-size: 12px;
      font-weight: 400;
      background: #eef3f8;
      border-radius: 999px;
    }
  }
  .app-search {
    width: 280px;

    :deep(.el-input__wrapper) {
      background: #fff;
    }

  }
  :deep(.el-card) {
    margin-bottom: 20px;
    transition:
      border-color 180ms ease,
      box-shadow 180ms ease,
      transform 180ms ease;
    .el-card__footer {
      text-align: center;
      background: #fafafa;
    }
    &:hover {
      .el-card__footer {
        color: var(--el-color-primary);
      }
    }
    &.is-hover-shadow:hover {
      transform: translateY(-2px);
    }
  }
  .title {
    overflow: hidden;
    color: var(--el-color-primary);
    font-weight: 500;
    font-size: 16px;
    white-space: nowrap;
    text-overflow: ellipsis;
    margin-bottom: 10px;
  }
  .description {
    font-size: 14px;
    color: rgba(0, 0, 0, 0.45);
    height: 40px;
    line-height: 20px;
    vertical-align: middle;
    overflow: hidden;
  }
  .main {
    display: flex;
    align-items: start;
    justify-content: space-between;
  }
  .logo {
    flex: 0 0 80px;

    :deep(.el-avatar) {
      color: var(--el-color-primary);
      background: linear-gradient(145deg, #e9f3ff, #f6faff);
      border: 1px solid #d8e8fa;
      border-radius: 14px;
    }
  }
  .text {
    flex: 1 1 auto;
  }
}

@media (max-width: 760px) {
  .apps {
    padding: 24px 20px;
  }

  .apps-toolbar {
    align-items: stretch;
    flex-direction: column;
    gap: 12px;
  }

  .app-search {
    width: 100%;
  }
}
</style>
