<script setup lang="ts">
import { RouterLink, RouterView } from 'vue-router'
</script>

<template>
  <div class="shell">
    <header class="topbar">
      <strong>点师</strong>
      <nav>
        <RouterLink to="/parent">家长端</RouterLink>
        <RouterLink to="/teacher">教师端</RouterLink>
      </nav>
    </header>
    <main class="content">
      <RouterView />
    </main>
  </div>
</template>

<style scoped>
.shell {
  font-family: system-ui, sans-serif;
  color: #1f2329;
}
.topbar {
  display: flex;
  align-items: center;
  gap: 24px;
  padding: 12px 20px;
  border-bottom: 1px solid #e5e6eb;
}
nav {
  display: flex;
  gap: 16px;
}
.content {
  padding: 24px;
}
</style>
