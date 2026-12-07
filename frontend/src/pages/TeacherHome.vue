<script setup lang="ts">
import { RouterLink } from 'vue-router'

interface ModuleItem {
  name: string
  status: string
  links?: { label: string; to: string }[]
}

const modules: ModuleItem[] = [
  {
    name: '入驻与档案',
    status: 'M1 已接入',
    links: [
      { label: '入驻申请', to: '/teacher/onboarding' },
      { label: '我的档案', to: '/teacher/profile' }
    ]
  },
  { name: '接单与课表', status: 'M3 接入' },
  {
    name: '收入与结算',
    status: 'M4 已接入',
    links: [{ label: '收入明细', to: '/teacher/earnings' }]
  },
  {
    name: '信用与积分',
    status: 'M5 已接入',
    links: [{ label: '信用与积分', to: '/teacher/credit' }]
  },
  {
    name: '线下与安全',
    status: 'M6 已接入',
    links: [{ label: '安全中心', to: '/teacher/safety' }]
  },
  { name: '数据导出', status: 'M6 接入' }
]
</script>

<template>
  <section>
    <h1>教师端</h1>
    <p>角色路由与契约类型已接入，业务模块按里程碑落地。</p>
    <ul>
      <li v-for="item in modules" :key="item.name">
        {{ item.name }} — {{ item.status }}
        <span v-if="item.links" class="module-links">
          <RouterLink v-for="link in item.links" :key="link.to" :to="link.to">{{ link.label }}</RouterLink>
        </span>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.module-links {
  margin-left: 12px;
  display: inline-flex;
  gap: 12px;
}
.module-links a {
  color: #165dff;
  text-decoration: none;
}
.module-links a:hover {
  text-decoration: underline;
}
</style>
