<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { ApiError, USE_MOCK } from '../../../shared/api/http'
import { mockFinishLesson, mockParentSnapshot } from '../../../shared/api/mockParentBackend'
import {
  confirmLesson,
  ensureGuardianToken,
  getOrderDetail,
  requestOrderRefund,
  type Lesson,
  type OrderDetail,
  type OrderRefundCreate,
  type Refund
} from '../../../shared/api/parentApi'

const ORDER_STATUS_LABELS: Record<string, string> = {
  CREATED: '待支付',
  PAID: '已支付',
  IN_ESCROW: '托管中',
  PARTIALLY_CONSUMED: '部分消课',
  COMPLETED: '已完成',
  REFUNDING: '退款中',
  REFUNDED: '已退款',
  CLOSED: '已关闭'
}

const LESSON_STATUS_LABELS: Record<string, string> = {
  SCHEDULED: '已排课',
  STARTED: '上课中',
  FINISHED: '已完课',
  PENDING_CONFIRM: '待确认',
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

/** 契约 requestRefund reasonCode 枚举 + 展示文案 */
const REFUND_REASONS: { value: OrderRefundCreate['reasonCode']; label: string }[] = [
  { value: 'SWITCH_TEACHER', label: '更换教师' },
  { value: 'SCHEDULE_CONFLICT', label: '时间冲突' },
  { value: 'EFFECT', label: '效果不满意' },
  { value: 'OTHER', label: '其他原因' }
]

/** 平台服务费费率说明：契约区间 800–1200 bps（8%–12%），从教师结算款中收取 */
const FEE_NOTE = '平台服务费费率区间为 8%–12%（由教师服务分决定），从教师结算款中收取，不加价到课时费。'

const route = useRoute()

/** 路由参数 orderNo（/parent/order/:orderNo） */
const orderNo =
  typeof route.params.orderNo === 'string'
    ? route.params.orderNo
    : Array.isArray(route.params.orderNo)
      ? (route.params.orderNo[0] ?? '')
      : ''

const detail = ref<OrderDetail | null>(null)
const loading = ref(false)
const pageError = ref('')

const confirmingLessonNo = ref('')
const confirmTip = ref('')
const confirmError = ref('')
const finishingLessonNo = ref('')

const refundReasonCode = ref<OrderRefundCreate['reasonCode']>('SCHEDULE_CONFLICT')
const refundNote = ref('')
const refundSubmitting = ref(false)
const refundError = ref('')
const refundResult = ref<Refund | null>(null)

const lessons = computed<Lesson[]>(() => detail.value?.lessons ?? [])
const remainingLessons = computed(() => detail.value?.remainingLessons ?? 0)
/** 可退金额估算 = 剩余课时 × 单价（consumed 部分不退） */
const refundEstimateFen = computed(() => remainingLessons.value * (detail.value?.unitPrice ?? 0))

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

function orderStatusLabel(status: string | undefined): string {
  return status ? ORDER_STATUS_LABELS[status] ?? status : '-'
}

function orderBadgeClass(status: string | undefined): string {
  switch (status) {
    case 'IN_ESCROW':
    case 'COMPLETED':
      return 'badge badge-approved'
    case 'REFUNDING':
    case 'REFUNDED':
    case 'CLOSED':
      return 'badge badge-rejected'
    default:
      return 'badge badge-pending'
  }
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

/** 爽约标记：noShowParty 为具体责任方时展示（NONE/空表示正常） */
function noShowLabel(lesson: Lesson): string {
  const party = lesson.noShowParty
  return party && party !== 'NONE' ? NO_SHOW_LABELS[party] ?? party : ''
}

async function load(): Promise<void> {
  try {
    detail.value = await getOrderDetail(orderNo)
  } catch (err) {
    pageError.value = err instanceof Error ? err.message : '订单加载失败，请稍后重试'
  }
}

/**
 * 确认消课：202 后即时刷新（状态 → CONFIRMED，T+1 结算给教师）。
 * 重复确认幂等：对非待确认课次的重复点击仅提示「已确认」，不重复发起；
 * 即使状态失真再次调用，mock 也返回首次确认结果（202），状态保持不变。
 */
async function onConfirm(lesson: Lesson): Promise<void> {
  const lessonNo = lesson.lessonNo
  if (!lessonNo) return
  confirmTip.value = ''
  confirmError.value = ''
  if (lesson.status && lesson.status !== 'PENDING_CONFIRM') {
    confirmTip.value = '该课次已确认，无需重复确认'
    return
  }
  confirmingLessonNo.value = lessonNo
  try {
    await confirmLesson(orderNo, lessonNo)
    confirmTip.value = `第 ${lesson.seqNo ?? '-'} 节已确认消课（重复确认幂等，平台 T+1 结算给教师）`
    await load()
  } catch (err) {
    confirmError.value = err instanceof ApiError ? err.message : '确认失败，请稍后重试'
  } finally {
    confirmingLessonNo.value = ''
  }
}

/** 仅 mock：模拟教师完课（SCHEDULED → PENDING_CONFIRM），让「确认消课」按钮可演示 */
async function onFinishDev(lesson: Lesson): Promise<void> {
  const lessonNo = lesson.lessonNo
  if (!lessonNo || !USE_MOCK) return
  finishingLessonNo.value = lessonNo
  try {
    const teacherNo = mockParentSnapshot().orders.find((o) => o.orderNo === orderNo)?.teacherNo ?? ''
    mockFinishLesson(teacherNo, lessonNo)
    await load()
  } finally {
    finishingLessonNo.value = ''
  }
}

/** 申请退费：202 受理 → 展示退款单号/金额/预计到账；409（无可退/重复申请）展示原因 */
async function onSubmitRefund(): Promise<void> {
  refundError.value = ''
  refundSubmitting.value = true
  try {
    refundResult.value = await requestOrderRefund(orderNo, {
      reasonCode: refundReasonCode.value,
      note: refundNote.value.trim() || undefined
    })
    refundNote.value = ''
    await load()
  } catch (err) {
    refundError.value = err instanceof ApiError ? err.message : '退费申请失败，请稍后重试'
  } finally {
    refundSubmitting.value = false
  }
}

onMounted(async () => {
  loading.value = true
  try {
    await ensureGuardianToken()
    await load()
  } catch (err) {
    pageError.value = err instanceof Error ? err.message : '初始化失败，请稍后重试'
  } finally {
    loading.value = false
  }
})
</script>

<template>
  <section>
    <h1>订单详情 · 消课确认</h1>
    <p v-if="pageError" class="banner banner-error">{{ pageError }}</p>
    <p v-if="loading" class="muted">加载中…</p>

    <template v-if="detail">
      <!-- 订单头：状态徽标、总额、费率 -->
      <div class="card">
        <div class="order-head">
          <h2>订单 {{ detail.orderNo }}</h2>
          <span class="badge" :class="orderBadgeClass(detail.status)">
            {{ detail.status }} · {{ orderStatusLabel(detail.status) }}
          </span>
        </div>
        <ul class="detail-list">
          <li>
            <span>课时包</span>
            <strong>{{ detail.packageLessons }}</strong> 课时 × ¥{{ fenToYuan(detail.unitPrice) }}
          </li>
          <li><span>总额</span><strong>¥{{ fenToYuan(detail.totalAmount) }}</strong></li>
          <li>
            <span>平台服务费率</span>
            <strong>{{ ((detail.platformFeeBps ?? 0) / 100).toFixed(0) }}%</strong>
            <span class="muted">（{{ FEE_NOTE }}）</span>
          </li>
          <li>
            <span>托管流水号</span>
            <strong v-if="detail.escrowTxnNo">{{ detail.escrowTxnNo }}</strong>
            <span v-else class="muted">待支付入托管</span>
          </li>
        </ul>
      </div>

      <!-- 三格统计：已消课 / 待仲裁 / 剩余 -->
      <div class="stat-row">
        <div class="stat-box">
          <strong>{{ detail.consumedLessons ?? 0 }}</strong>
          <span>已消课（CONFIRMED）</span>
        </div>
        <div class="stat-box stat-warn">
          <strong>{{ detail.pendingArbitrationLessons ?? 0 }}</strong>
          <span>待仲裁</span>
        </div>
        <div class="stat-box stat-ok">
          <strong>{{ detail.remainingLessons ?? 0 }}</strong>
          <span>剩余课时（可退）</span>
        </div>
      </div>

      <!-- 课次列表 -->
      <div class="card">
        <h2>课次列表</h2>
        <p v-if="confirmTip" class="banner banner-ok">{{ confirmTip }}</p>
        <p v-if="confirmError" class="banner banner-error">{{ confirmError }}</p>
        <ul class="lesson-list">
          <li v-for="lesson in lessons" :key="lesson.lessonNo" class="lesson-row">
            <div class="lesson-main">
              <strong>第 {{ lesson.seqNo }} 节</strong>
              <span class="badge" :class="lessonBadgeClass(lesson.status)">
                {{ lesson.status }} · {{ lessonStatusLabel(lesson.status) }}
              </span>
              <span v-if="noShowLabel(lesson)" class="noshow">{{ noShowLabel(lesson) }}</span>
              <span class="muted">{{ lesson.lessonNo }}</span>
            </div>
            <div class="lesson-meta muted">
              上课时间 {{ formatDateTime(lesson.scheduledStart) }}
              <template v-if="lesson.confirmDeadline">
                · 确认截止 {{ formatDateTime(lesson.confirmDeadline) }}（超时未确认转仲裁）
              </template>
            </div>
            <div class="lesson-actions">
              <button
                v-if="lesson.status === 'PENDING_CONFIRM'"
                type="button"
                :disabled="confirmingLessonNo === lesson.lessonNo"
                @click="onConfirm(lesson)"
              >
                {{ confirmingLessonNo === lesson.lessonNo ? '确认中…' : '确认消课' }}
              </button>
              <span v-else-if="lesson.status === 'CONFIRMED' || lesson.status === 'SETTLED'" class="muted">
                已确认消课（T+1 结算给教师）
              </span>
              <button
                v-if="USE_MOCK && lesson.status === 'SCHEDULED'"
                type="button"
                class="ghost"
                :disabled="finishingLessonNo === lesson.lessonNo"
                @click="onFinishDev(lesson)"
              >
                {{ finishingLessonNo === lesson.lessonNo ? '提交中…' : '模拟教师完课' }}
              </button>
            </div>
          </li>
        </ul>
        <p v-if="lessons.length === 0" class="muted">
          暂无课次：支付成功托管入账后自动排课生成课时列表。
        </p>
      </div>

      <!-- 申请退费：仅未消课部分 -->
      <div class="card refund-card">
        <h2>申请退费</h2>
        <p class="note">
          仅未消课部分可退：剩余 {{ remainingLessons }} 课时 × ¥{{ fenToYuan(detail.unitPrice) }} ≈
          <strong>¥{{ fenToYuan(refundEstimateFen) }}</strong>；已消课部分不退，退款 3 个工作日内原路退回。
        </p>
        <template v-if="detail.status !== 'REFUNDED'">
          <label class="field">
            <span>退费原因 reasonCode</span>
            <select v-model="refundReasonCode">
              <option v-for="reason in REFUND_REASONS" :key="reason.value" :value="reason.value">
                {{ reason.label }}（{{ reason.value }}）
              </option>
            </select>
          </label>
          <label class="field">
            <span>补充说明（可选）</span>
            <textarea v-model="refundNote" rows="2" maxlength="500" placeholder="如：孩子时间冲突，申请退回剩余课时"></textarea>
          </label>
          <button type="button" :disabled="refundSubmitting" @click="onSubmitRefund">
            {{ refundSubmitting ? '提交中…' : '申请退费' }}
          </button>
        </template>
        <p v-else class="muted">订单已退款，未消课课时费已原路退回。</p>
        <p v-if="refundError" class="banner banner-error">{{ refundError }}</p>
        <div v-if="refundResult" class="refund-result">
          <strong>退款受理成功</strong>
          <ul class="detail-list">
            <li><span>退款单号</span><strong>{{ refundResult.refundNo }}</strong></li>
            <li><span>退款金额</span><strong>¥{{ fenToYuan(refundResult.amount) }}</strong></li>
            <li>
              <span>预计到账</span>
              {{ refundResult.expectedArrivalDays ?? 3 }} 个工作日内原路退回（当前状态 {{ refundResult.status }}）
            </li>
          </ul>
        </div>
      </div>

      <p>
        <RouterLink to="/parent/order">返回课时包订单</RouterLink> ·
        <RouterLink to="/parent">返回家长端首页</RouterLink>
      </p>
    </template>
  </section>
</template>

<style scoped>
.card {
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  padding: 16px;
  max-width: 760px;
  margin-bottom: 16px;
}
.card h2 {
  margin-top: 0;
}
.order-head {
  display: flex;
  align-items: center;
  gap: 12px;
}
.order-head h2 {
  margin: 0;
}
.detail-list {
  list-style: none;
  padding: 0;
  margin: 0 0 12px;
}
.detail-list li {
  display: flex;
  align-items: baseline;
  gap: 8px;
  line-height: 2;
}
.detail-list li > span:first-child {
  display: inline-block;
  min-width: 96px;
  color: #4e5969;
}
.stat-row {
  display: flex;
  gap: 12px;
  max-width: 760px;
  margin-bottom: 16px;
}
.stat-box {
  flex: 1;
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  padding: 14px;
  text-align: center;
  background: #f7f8fa;
}
.stat-box strong {
  display: block;
  font-size: 24px;
}
.stat-box span {
  font-size: 13px;
  color: #4e5969;
}
.stat-ok {
  border-color: #b7e1c3;
  background: #f2fbf4;
}
.stat-warn {
  border-color: #f2c7a0;
  background: #fff8f0;
}
.lesson-list {
  list-style: none;
  padding: 0;
  margin: 0;
}
.lesson-row {
  border-top: 1px solid #f0f1f3;
  padding: 10px 0;
}
.lesson-row:first-child {
  border-top: none;
}
.lesson-main {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.lesson-meta {
  font-size: 13px;
  margin-top: 4px;
}
.lesson-actions {
  margin-top: 6px;
  display: flex;
  align-items: center;
  gap: 8px;
}
.noshow {
  display: inline-block;
  background: #fdecec;
  color: #cb2634;
  border-radius: 4px;
  padding: 1px 8px;
  font-size: 13px;
}
.refund-card {
  border-color: #ffd591;
  background: #fffbe6;
}
.refund-result {
  margin-top: 12px;
  border: 1px solid #b7e1c3;
  background: #f2fbf4;
  border-radius: 8px;
  padding: 12px;
}
.field {
  display: block;
  margin: 12px 0;
}
.field span {
  display: block;
  margin-bottom: 4px;
  color: #4e5969;
}
.field select,
.field textarea {
  width: 360px;
  padding: 6px 8px;
  border: 1px solid #d0d3d9;
  border-radius: 4px;
}
.note {
  font-size: 13px;
  color: #4e5969;
  background: #f7f8fa;
  border-radius: 4px;
  padding: 8px 12px;
  margin: 8px 0 12px;
}
.badge {
  display: inline-block;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 13px;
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
button {
  padding: 6px 14px;
  border: 1px solid #165dff;
  background: #165dff;
  color: #fff;
  border-radius: 4px;
  cursor: pointer;
  margin-right: 8px;
}
button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
button.ghost {
  background: #fff;
  color: #165dff;
}
.banner {
  padding: 8px 12px;
  border-radius: 4px;
  max-width: 720px;
  margin-bottom: 12px;
}
.banner-error {
  background: #fdecec;
  color: #cb2634;
}
.banner-ok {
  background: #e8f7ec;
  color: #0f8a3d;
}
.muted {
  color: #86909c;
}
</style>
