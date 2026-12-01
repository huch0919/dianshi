import { createRouter, createWebHistory } from 'vue-router'
import ParentHome from '../pages/ParentHome.vue'
import TeacherHome from '../pages/TeacherHome.vue'
import { resolveRole, type AppRole } from './roles'

declare module 'vue-router' {
  interface RouteMeta {
    role?: AppRole
    title?: string
  }
}

export const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/parent' },
    { path: '/parent', component: ParentHome, meta: { role: 'PARENT', title: '家长端' } },
    { path: '/teacher', component: TeacherHome, meta: { role: 'TEACHER', title: '教师端' } }
  ]
})

router.beforeEach((to) => {
  if (to.meta.role) {
    resolveRole(to.meta.role)
  }
  document.title = to.meta.title ? `${to.meta.title} · 点师` : '点师'
})
