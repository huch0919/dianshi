import { createRouter, createWebHistory } from 'vue-router'
import ParentHome from '../pages/ParentHome.vue'
import TeacherHome from '../pages/TeacherHome.vue'
import DemandFormPage from '../modules/parent/demand/DemandFormPage.vue'
import MatchResultPage from '../modules/parent/matching/MatchResultPage.vue'
import TrialBookingPage from '../modules/parent/trial/TrialBookingPage.vue'
import OrderPage from '../modules/parent/order/OrderPage.vue'
import OrderDetailPage from '../modules/parent/order/OrderDetailPage.vue'
import ReviewPage from '../modules/parent/review/ReviewPage.vue'
import ParentSafetyCenterPage from '../modules/parent/safety/SafetyCenterPage.vue'
import OnboardingPage from '../modules/teacher/onboarding/OnboardingPage.vue'
import ProfilePage from '../modules/teacher/profile/ProfilePage.vue'
import EarningsPage from '../modules/teacher/earnings/EarningsPage.vue'
import CreditPage from '../modules/teacher/credit/CreditPage.vue'
import TeacherSafetyCenterPage from '../modules/teacher/safety/SafetyCenterPage.vue'
import OpsHome from '../modules/ops/OpsHome.vue'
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
    { path: '/parent/demand', component: DemandFormPage, meta: { role: 'PARENT', title: '孩子建档' } },
    { path: '/parent/matching', component: MatchResultPage, meta: { role: 'PARENT', title: '匹配结果' } },
    { path: '/parent/trial', component: TrialBookingPage, meta: { role: 'PARENT', title: '预约试课' } },
    { path: '/parent/order', component: OrderPage, meta: { role: 'PARENT', title: '购买课时包' } },
    { path: '/parent/order/:orderNo', component: OrderDetailPage, meta: { role: 'PARENT', title: '订单详情' } },
    { path: '/parent/review', component: ReviewPage, meta: { role: 'PARENT', title: '家长与学生双评' } },
    { path: '/parent/safety', component: ParentSafetyCenterPage, meta: { role: 'PARENT', title: '安全中心' } },
    { path: '/teacher', component: TeacherHome, meta: { role: 'TEACHER', title: '教师端' } },
    { path: '/teacher/onboarding', component: OnboardingPage, meta: { role: 'TEACHER', title: '教师入驻' } },
    { path: '/teacher/profile', component: ProfilePage, meta: { role: 'TEACHER', title: '教师档案' } },
    { path: '/teacher/earnings', component: EarningsPage, meta: { role: 'TEACHER', title: '收入明细' } },
    { path: '/teacher/credit', component: CreditPage, meta: { role: 'TEACHER', title: '信用与积分' } },
    { path: '/teacher/safety', component: TeacherSafetyCenterPage, meta: { role: 'TEACHER', title: '安全中心' } },
    { path: '/ops', component: OpsHome, meta: { role: 'OPS', title: '运营工作台' } }
  ]
})

router.beforeEach((to) => {
  if (to.meta.role) {
    resolveRole(to.meta.role)
  }
  document.title = to.meta.title ? `${to.meta.title} · 点师` : '点师'
})
