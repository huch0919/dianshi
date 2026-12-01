<script setup lang="ts">
import type { paths } from '../shared/api/generated/parent'

const modules = [
  { name: '需求与匹配', status: 'M2 接入' },
  { name: '试课与下单', status: 'M3 接入' },
  { name: '消课与评价', status: 'M4 接入' },
  { name: '数据导出', status: 'M6 接入' }
]

type ParentPaths = paths
void (0 as unknown as ParentPaths)
</script>

<template>
  <section>
    <h1>家长端</h1>
    <p>骨架页：角色路由与契约类型已接入，业务模块按里程碑落地。</p>
    <ul>
      <li v-for="item in modules" :key="item.name">{{ item.name }} — {{ item.status }}</li>
    </ul>
  </section>
</template>
