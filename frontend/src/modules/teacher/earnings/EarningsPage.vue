<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { ApiError } from '../../../shared/api/http'
import {
  ensureTeacherToken,
  listEarnings,
  listTeacherLessons,
  type EarningsPage,
  type TeacherLesson
} from '../../../shared/api/teacherApi'

type TabKey = 'earnings' | 'lessons'

const LESSON_STATUS_LABELS: Record<string, string> = {
  SCHEDULED: '已排课',
  STARTED: '上课中',
  FINISHED: '已完课',
  PENDING_CONFIRM: '待家长确认',
  CONFIRMED: '已确认',
  PENDING_ARBITRATION: '待仲裁',
  SETTLED: '已结算',
  CANCELED: '已取消'
}

const NO_SHOW_LABELS: Record<string, string> = {
  GUARDIAN: '家长爽约',
  TEACHER: '教师爽约',
  PLATFORM: '平台责任'
}

const activeTab = ref<TabKey>('earnings')
const earnings = ref<EarningsPage | null>(null)
const lessons = ref<TeacherLesson[]>([])
const loading = ref(false)
const pageError = ref('')

const items = computed(() => earnings.value?.items ?? [])
/** 本周期净收入合计（分 → 元展示） */
const periodNetTotalFen = computed(() => earnings.value?.periodNetTotal ?? 0)

function fenToYuan(fen: number | null | undefined): string {
  if (typeof fen !== 'number' || !Number.isFinite(fen)) return '-'
  return (fen / 100).toFixed(2)
}

function formatDateTime(value: string | null | undefined): string {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

function lessonStatusLabel(status: string | undefined): string {
  return status ? LESSON_STATUS_LABELS[status] ?? status : '-'
}

function lessonBadgeClass(status: string | undefined): string {
  switch (status) {
    case 'PENDING_CONFIRM':
      return 'badge badge-pending'
    case 'CONFIRMED':
    case 'SETTLED':
      return 'badge badge-approved'
    case 'PENDING_ARBITRATION':
      return 'badge badge-rejected'
    default:
      return 'badge badge-muted'
  }
}

/** 爽约标记：noShowParty 为具体责任方时展示（NONE/空表示正常履约） */
function noShowLabel(lesson: TeacherLesson): string {
  const party = lesson.noShowParty
  return party && party !== 'NONE' ? NO_SHOW_LABELS[party] ?? party : ''
}

onMounted(async () => {
  loading.value = true
  try {
    await ensureTeacherToken()
    const [earningsPage, lessonList] = await Promise.all([listEarnings(), listTeacherLessons()])
    earnings.value = earningsPage
    lessons.value = lessonList
  } catch (err) {
    pageError.value = err instanceof ApiError ? err.message : '收入明细加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
})
</script>

<template>
  <section>
    <h1>收入明细</h1>
    <p v-if="pageError" class="banner banner-error">{{ pageError }}</p>
    <p v-if="loading" class="muted">加载中…</p>

    <template v-if="!loading">
      <div class="tab-row">
        <button type="button" :class="{ active: activeTab === 'earnings' }" @click="activeTab = 'earnings'">
          收入明细
        </button>
        <button type="button" :class="{ active: activeTab === 'lessons' }" @click="activeTab = 'lessons'">
          课次列表
        </button>
      </div>

      <!-- 收入明细页签：汇总卡 + 三项分列台账 -->
      <template v-if="activeTab === 'earnings'">
        <div class="card summary-card">
          <div class="summary-label">本周期净收入（已扣除平台服务费）</div>
          <div class="summary-amount">¥{{ fenToYuan(periodNetTotalFen) }}</div>
          <p class="muted summary-meta">
            共 {{ items.length }} 条结算台账 · 服务费率区间 8%–12%（按教师服务分档位计） · 家长确认消课后 T+1 结算
          </p>
        </div>

        <div class="card">
          <h2>结算台账</h2>
          <table v-if="items.length > 0" class="data-table">
            <thead>
              <tr>
                <th>台账编号</th>
                <th>课次编号</th>
                <th>课时金额</th>
                <th>平台服务费</th>
                <th>到手金额</th>
                <th>结算时间</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in items" :key="item.ledgerNo ?? item.lessonNo">
                <td>{{ item.ledgerNo }}</td>
                <td>{{ item.lessonNo }}</td>
                <td>¥{{ fenToYuan(item.grossAmount) }}</td>
                <td class="fee">-¥{{ fenToYuan(item.platformFee) }}</td>
                <td class="net">¥{{ fenToYuan(item.netAmount) }}</td>
                <td>{{ formatDateTime(item.settledAt) }}</td>
              </tr>
            </tbody>
          </table>
          <p v-else class="muted">暂无结算记录：家长确认消课后 T+1 生成台账。</p>
        </div>
      </template>

      <!-- 课次列表页签：状态、时间、待确认截止时间、爽约标记 -->
      <template v-else>
        <div class="card">
          <h2>我的课次</h2>
          <table v-if="lessons.length > 0" class="data-table">
            <thead>
              <tr>
                <th>课次编号</th>
                <th>订单号</th>
                <th>状态</th>
                <th>上课时间</th>
                <th>确认截止</th>
                <th>学生</th>
                <th>爽约标记</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="lesson in lessons" :key="lesson.lessonNo">
                <td>{{ lesson.lessonNo }}</td>
                <td>{{ lesson.orderNo }}</td>
                <td>
                  <span class="badge" :class="lessonBadgeClass(lesson.status)">
                    {{ lessonStatusLabel(lesson.status) }}
                  </span>
                </td>
                <td>
                  {{ formatDateTime(lesson.scheduledStart) }}
                  <div class="muted cell-sub">{{ lesson.mode === 'OFFLINE' ? '线下' : '线上' }} · {{ formatDateTime(lesson.scheduledEnd) }} 结束</div>
                </td>
                <td>{{ formatDateTime(lesson.confirmDeadline) }}</td>
                <td>
                  {{ lesson.studentNickname ?? '-' }}
                  <div v-if="lesson.studentMinorFlag" class="muted cell-sub">
                    未成年人（{{ (lesson.maskedFields ?? []).join('、') || '身份信息' }} 已脱敏）
                  </div>
                </td>
                <td>
                  <span v-if="noShowLabel(lesson)" class="noshow">{{ noShowLabel(lesson) }}</span>
                  <span v-else class="muted">无</span>
                </td>
              </tr>
            </tbody>
          </table>
          <p v-else class="muted">暂无课次：家长下单托管入账后生成排课。</p>
        </div>
      </template>

      <p><RouterLink to="/teacher">返回教师端首页</RouterLink></p>
    </template>
  </section>
</template>

<style scoped>
.card {
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  padding: 16px;
  max-width: 860px;
  margin-bottom: 16px;
}
.card h2 {
  margin-top: 0;
}
.tab-row {
  display: flex;
  gap: 8px;
  margin-bottom: 16px;
}
.tab-row button {
  padding: 6px 16px;
  border: 1px solid #d0d3d9;
  background: #fff;
  color: #4e5969;
  border-radius: 999px;
  cursor: pointer;
}
.tab-row button.active {
  background: #165dff;
  border-color: #165dff;
  color: #fff;
}
.summary-card {
  border-color: #b8d0ff;
  background: #f4f8ff;
}
.summary-label {
  color: #4e5969;
  font-size: 14px;
}
.summary-amount {
  font-size: 32px;
  font-weight: 700;
  margin: 6px 0;
}
.summary-meta {
  margin: 0;
  font-size: 13px;
}
.data-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 14px;
}
.data-table th,
.data-table td {
  border-bottom: 1px solid #f0f1f3;
  padding: 8px 10px;
  text-align: left;
  vertical-align: top;
}
.data-table th {
  color: #86909c;
  font-weight: 500;
  white-space: nowrap;
}
.data-table td.fee {
  color: #cb2634;
}
.data-table td.net {
  color: #0f8a3d;
  font-weight: 600;
}
.cell-sub {
  font-size: 12px;
  margin-top: 2px;
}
.noshow {
  display: inline-block;
  background: #fdecec;
  color: #cb2634;
  border-radius: 4px;
  padding: 1px 8px;
  font-size: 13px;
}
.badge {
  display: inline-block;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 13px;
  white-space: nowrap;
}
.badge-pending {
  background: #fff3e0;
  color: #b26a00;
}
.badge-approved {
  background: #e8f7ec;
  color: #0f8a3d;
}
.badge-rejected {
  background: #fdecec;
  color: #cb2634;
}
.badge-muted {
  background: #f2f3f5;
  color: #86909c;
}
.banner {
  padding: 8px 12px;
  border-radius: 4px;
  max-width: 860px;
}
.banner-error {
  background: #fdecec;
  color: #cb2634;
}
.muted {
  color: #86909c;
}
</style>
