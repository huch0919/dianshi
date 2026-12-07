<script setup lang="ts">
import { RouterLink } from 'vue-router'
import type { paths } from '../shared/api/generated/parent'

interface ModuleItem {
  name: string
  status: string
  links?: { label: string; to: string }[]
}

const modules: ModuleItem[] = [
  {
    name: '需求与匹配',
    status: 'M2 已接入',
    links: [
      { label: '孩子建档', to: '/parent/demand' },
      { label: '匹配结果', to: '/parent/matching' }
    ]
  },
  {
    name: '试课与下单',
    status: 'M3 已接入',
    links: [
      { label: '预约试课', to: '/parent/trial' },
      { label: '购买课时包', to: '/parent/order' }
    ]
  },
  {
    name: '消课与评价',
    status: 'M5 已接入',
    links: [{ label: '家长与学生双评', to: '/parent/review' }]
  },
  {
    name: '线下与安全',
    status: 'M6 已接入',
    links: [{ label: '安全中心', to: '/parent/safety' }]
  },
  { name: '数据导出', status: 'M6 接入' }
]

type ParentPaths = paths
void (0 as unknown as ParentPaths)
</script>

<template>
  <section>
    <h1>家长端</h1>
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
