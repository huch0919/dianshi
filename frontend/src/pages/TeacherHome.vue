<script setup lang="ts">
import type { paths } from '../shared/api/generated/teacher'

const modules = [
  { name: '入驻与档案', status: 'M1 接入' },
  { name: '接单与课表', status: 'M3 接入' },
  { name: '收入与结算', status: 'M4 接入' },
  { name: '数据导出', status: 'M6 接入' }
]

type TeacherPaths = paths
void (0 as unknown as TeacherPaths)
</script>

<template>
  <section>
    <h1>教师端</h1>
    <p>骨架页：角色路由与契约类型已接入，业务模块按里程碑落地。</p>
    <ul>
      <li v-for="item in modules" :key="item.name">{{ item.name }} — {{ item.status }}</li>
    </ul>
  </section>
</template>
