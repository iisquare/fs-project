<script setup lang="ts">
import { computed, ref } from 'vue';
import * as ElementPlusIcons from '@element-plus/icons-vue';
import { useUserStore } from '@/stores/user';
import icons from '@/assets/icons';
import RbacApi from '@/api/admin/RbacApi';
import { useRoute } from 'vue-router';
import { useCounterStore } from '@/stores/counter';
import ElementUtil from '@/utils/ElementUtil';
import { page } from '@/router/config';

const user = useUserStore()
const route = useRoute()
const counter = useCounterStore()
const menuCollapse = ref(false)
const menus = computed(() => {
  const apps: any = user.apps
  const menus: any = user.menu
  const path = route.path.replace(/(^[/#]*)|([/#]*$)/, '')
  const paths = path.split('/')
  if (paths.length === 3) {
    return apps[paths[0]] ? menus[apps[paths[0]]].children : []
  } else {
    return apps['frame'] ? menus[apps['frame']].children : []
  }
})
const menuActive = computed(() => {
  const url = (function find (menus, path) {
    const map: any = {}
    for (const key in menus) {
      const menu = menus[key]
      map[menu.url] = menu
    }
    const keys = Object.keys(map).sort((a, b) => b.length - a.length)
    for (const key of keys) {
      if (!path.includes(key)) continue
      if (map[key].children && map[key].children.length > 0) {
        return find(map[key].children, path)
      } else {
        return map[key].id + ''
      }
    }
    return ''
  })(menus.value, route.path)
  return url
})
const breadcrumb = computed(() => {
  const result: any = []
  route.matched.forEach(item => {
    result.push(item)
  })
  return result
})
const handleLogout = () => {
  ElementUtil.confirm('确定要退出登录吗？').then(() => {
    RbacApi.logout().then(() => {
      setTimeout(() => {
        window.location.reload()
      }, 16)
    })
  }).catch(() => {})
}
</script>

<template>
  <el-container class="fs-layout">
    <el-aside :class="['fs-aside', menuCollapse && 'fs-aside-collapse', 'fs-menu-dark']">
      <el-container>
        <el-header class="logo flex-start">
          <router-link :to="{ path: '/' }" class="flex-start">
            <el-space>
              <layout-icon name="layout.icon" :class="['logo-icon', counter.routing && 'fs-spin']" />
              <span>FS Project</span>
            </el-space>
          </router-link>
        </el-header>
        <el-main>
          <el-menu popper-class="fs-menu-dark" :collapse="menuCollapse" :default-active="menuActive">
            <LayoutMenuItem :menus="menus" />
          </el-menu>
        </el-main>
      </el-container>
    </el-aside>
    <el-container>
      <el-header class="flex-between fs-header">
        <el-space>
          <el-icon @click="menuCollapse = !menuCollapse" class="fs-pointer">
            <ElementPlusIcons.Expand v-if="menuCollapse" /><ElementPlusIcons.Fold v-else />
          </el-icon>
          <el-breadcrumb :separator-icon="ElementPlusIcons.ArrowRight">
            <el-breadcrumb-item
              v-for="(item, index) in breadcrumb"
              :key="item.name"
              :to="item.meta.to">{{ item.meta.title }}</el-breadcrumb-item>
          </el-breadcrumb>
        </el-space>
        <el-space>
          <router-link
            class="fs-bot-link"
            :to="page.fsBot"
            target="_blank"
            rel="noopener noreferrer"
            title="在新窗口查看 fs-bot 产品介绍"
          >
            <el-icon><ElementPlusIcons.Monitor /></el-icon>
            <span>fs-bot</span>
          </router-link>
          <span class="header-divider" aria-hidden="true"></span>
          <el-dropdown placement="bottom-end">
            <el-space class="fs-pointer">
              <el-icon :size="20"><ElementPlusIcons.Avatar /></el-icon>
              <span>{{ user.info.name }}</span>
            </el-space>
            <template #dropdown>
              <el-dropdown-menu class="dropdown">
                <el-dropdown-item>
                  <router-link to="/account/profile">
                    <el-icon><ElementPlusIcons.User /></el-icon>
                    <span>个人信息</span>
                  </router-link>
                </el-dropdown-item>
                <el-dropdown-item>
                  <router-link to="/account/password">
                    <el-icon><ElementPlusIcons.FirstAidKit /></el-icon>
                    <span>修改密码</span>
                  </router-link>
                </el-dropdown-item>
                <el-dropdown-item divided>
                  <a href="https://cn.vuejs.org/guide/introduction.html" target="_blank">
                    <el-icon></el-icon>
                    <span>Vue3</span>
                  </a>
                </el-dropdown-item>
                <el-dropdown-item>
                  <a href="https://pinia.vuejs.org/zh/introduction.html" target="_blank">
                    <el-icon></el-icon>
                    <span>Pinia</span>
                  </a>
                </el-dropdown-item>
                <el-dropdown-item>
                  <a href="https://router.vuejs.org/zh/introduction.html" target="_blank">
                    <el-icon></el-icon>
                    <span>Vue Router</span>
                  </a>
                </el-dropdown-item>
                <el-dropdown-item divided>
                  <a href="https://github.com/iisquare/fs-project" target="_blank">
                    <el-icon v-html="icons.layout.github"></el-icon>
                    <span>GitHub</span>
                  </a>
                </el-dropdown-item>
                <el-dropdown-item>
                  <a href="https://element-plus.org/zh-CN/component/overview.html" target="_blank">
                    <el-icon><ElementPlusIcons.ElementPlus /></el-icon>
                    <span>Element Plus</span>
                  </a>
                </el-dropdown-item>
                <el-dropdown-item divided>
                  <a href="javascript:;" @click="handleLogout">
                    <el-icon><ElementPlusIcons.SwitchButton /></el-icon>
                    <span>退出登录</span>
                  </a>
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </el-space>
      </el-header>
      <el-main :class="['fs-main', route.meta?.fit && 'fs-fit']">
        <RouterView />
      </el-main>
    </el-container>
  </el-container>
</template>

<style lang="scss" scoped>
.fs-aside {
  width: var(--fs-layout-aside-width);
  height: 100vh;
  overflow: hidden;
  transition: width 300ms;
  :deep(.el-main) {
    padding: 0;
    height: calc(100vh - var(--fs-layout-header-height));
    overflow-x: hidden;
    overflow-y: auto;
    .el-menu {
      border-right: none;
    }
  }
}
.fs-aside-collapse {
  width: var(--fs-layout-header-height);
  :deep(.el-menu--collapse) {
    width: 100%;
  }
  :deep(.el-menu--collapse .el-menu-item),
  :deep(.el-menu--collapse .el-sub-menu__title) {
    justify-content: center;
    padding: 0 !important;
  }
  .logo {
    justify-content: center;
    padding-left: 0;
    a {
      justify-content: center;
      width: 100%;
    }
    :deep(.el-space__item:last-child) {
      display: none;
    }
    span {
      display: none;
    }
  }
}
:deep(.el-header) {
  --el-header-height: var(--fs-layout-header-height);
  padding: 0;
  box-sizing: border-box;
}
.logo {
  padding-left: 16px;
  box-sizing: border-box;
  border-bottom: solid 1px #002140;
  a, a:hover {
    color: #fff;
  }
  .logo-icon {
    /* layout.icon 自带约 10% 安全边距（图形占 em 的 80%），用 40px 让图形仍是 32px */
    font-size: 40px;
    color: var(--fs-brand-color-light);
  }
  span {
    font-size: 20px;
    white-space: nowrap;
  }
}
.fs-header {
  padding: 0 15px;
  border-bottom: solid 1px var(--fs-layout-border-color);
}
.fs-bot-link {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 30px;
  padding: 0 11px;
  color: var(--el-text-color-regular);
  font-size: 12px;
  line-height: 1;
  background: var(--el-bg-color);
  border: 1px solid var(--fs-layout-border-color);
  border-radius: 999px;
  transition:
    color 0.2s,
    border-color 0.2s,
    background-color 0.2s;

  .el-icon {
    font-size: 15px;
  }

  &:hover,
  &:focus-visible {
    color: var(--el-color-primary);
    background: var(--el-color-primary-light-9);
    border-color: var(--el-color-primary-light-7);
  }
}
.header-divider {
  width: 1px;
  height: 16px;
  background: var(--fs-layout-border-color);
}
.dropdown {
  a, a:visited {
    color: #000;
    width: 100%;
    @include flex-start();
  }
}
.fs-main {
  height: calc(100vh - var(--fs-layout-header-height));
  overflow: auto;
  background-color: var(--fs-layout-background-color);
}
.fs-fit {
  padding: 0;
}
</style>
