<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { ApiError } from '../../../shared/api/http'
import {
  bookTrial,
  ensureGuardianToken,
  refundTrial,
  reviewTrial,
  type LessonMode,
  type Refund,
  type Review,
  type ReviewCreate,
  type Trial
} from '../../../shared/api/parentApi'

/** 四维评分维度（契约 FourDimensionScores） */
const DIMENSIONS = [
  { key: 'clarity', label: '讲得清楚' },
  { key: 'patience', label: '有耐心' },
  { key: 'effectiveness', label: '效果可感知' },
  { key: 'punctuality', label: '守时与沟通' }
] as const

type DimensionKey = (typeof DIMENSIONS)[number]['key']

const REVIEWER_ROLES: { value: ReviewCreate['reviewerRole']; label: string }[] = [
  { value: 'GUARDIAN', label: '家长评价' },
  { value: 'STUDENT', label: '学生评价' },
  { value: 'TEACHER', label: '教师评价' }
]

const ROLE_LABELS: Record<string, string> = {
  GUARDIAN: '家长',
  STUDENT: '学生',
  TEACHER: '教师'
}

const MODE_LABELS: Record<LessonMode, string> = {
  ONLINE: '线上授课',
  OFFLINE: '线下授课'
}

const route = useRoute()

const demandNo = ref('')
const teacherNo = ref('')
const matchNo = ref('')
/** 教师明码单价（分/课时），由匹配页入口经 query 传入 */
const unitPriceFen = ref(0)

const startAt = ref('')
const endAt = ref('')
const mode = ref<LessonMode>('ONLINE')

const booking = ref(false)
const bookError = ref('')
const conflictReason = ref('')
/** 已预约试课（BOOKED/REFUNDED 状态流转） */
const trial = ref<Trial | null>(null)

const refunding = ref(false)
const refundError = ref('')
const refund = ref<Refund | null>(null)

const reviewForm = reactive({
  role: 'GUARDIAN' as ReviewCreate['reviewerRole'],
  scores: { clarity: 5, patience: 5, effectiveness: 5, punctuality: 5 } as Record<DimensionKey, number>,
  content: '',
  proxyByGuardian: false
})
const reviewSubmitting = ref(false)
const reviewError = ref('')
const reviews = ref<Review[]>([])

const hasParams = computed(() => demandNo.value.trim().length > 0 && teacherNo.value.trim().length > 0)
/** 试课价预估 = 明码单价 × 50%（首课半价，明码低价） */
const estimatedTrialPrice = computed(() => Math.round(unitPriceFen.value * 0.5))

function fenToYuan(fen: number): string {
  return (fen / 100).toFixed(2)
}

function timeLabel(value: string | undefined): string {
  return typeof value === 'string' ? value.replace('T', ' ') : '-'
}

function roleLabel(role: string | undefined): string {
  return role ? ROLE_LABELS[role] ?? role : '-'
}

function readQuery(): void {
  const q = route.query
  demandNo.value = typeof q.demandNo === 'string' ? q.demandNo : ''
  teacherNo.value = typeof q.teacherNo === 'string' ? q.teacherNo : ''
  matchNo.value = typeof q.matchNo === 'string' ? q.matchNo : ''
  const price = Number.parseInt(typeof q.unitPrice === 'string' ? q.unitPrice : '', 10)
  unitPriceFen.value = Number.isFinite(price) && price > 0 ? price : 0
}

function setScore(key: DimensionKey, value: number): void {
  reviewForm.scores[key] = value
}

/** 提交预约：201 → 展示 trialNo/price/BOOKED；409 → 展示冲突原因（试课优惠已使用 / 时段冲突） */
async function submitBooking(): Promise<void> {
  bookError.value = ''
  conflictReason.value = ''
  if (!startAt.value || !endAt.value) {
    bookError.value = '请先选择试课开始与结束时间'
    return
  }
  booking.value = true
  try {
    const result = await bookTrial({
      demandNo: demandNo.value.trim(),
      teacherNo: teacherNo.value.trim(),
      matchNo: matchNo.value || undefined,
      startAt: startAt.value,
      endAt: endAt.value,
      mode: mode.value
    })
    trial.value = result
    reviews.value = []
    refund.value = null
  } catch (err) {
    if (err instanceof ApiError && err.status === 409) {
      conflictReason.value = err.message
    } else {
      bookError.value = err instanceof Error ? err.message : '预约失败，请稍后重试'
    }
  } finally {
    booking.value = false
  }
}

/** 首课不满意全额退款：202 受理，expectedArrivalDays 个工作日内原路退回 */
async function submitRefund(): Promise<void> {
  if (!trial.value?.trialNo) return
  refundError.value = ''
  refunding.value = true
  try {
    refund.value = await refundTrial(trial.value.trialNo)
  } catch (err) {
    refundError.value = err instanceof Error ? err.message : '退款申请失败，请稍后重试'
  } finally {
    refunding.value = false
  }
}

/** 提交三方评价：成功后回显到评价列表；同角色二次 → 409 提示 */
async function submitReview(): Promise<void> {
  if (!trial.value?.trialNo) return
  reviewError.value = ''
  reviewSubmitting.value = true
  try {
    const result = await reviewTrial(trial.value.trialNo, {
      reviewerRole: reviewForm.role,
      scores: { ...reviewForm.scores },
      content: reviewForm.content.trim() || undefined,
      proxyByGuardian: reviewForm.role === 'STUDENT' && reviewForm.proxyByGuardian ? true : undefined
    })
    reviews.value = [...reviews.value, result]
  } catch (err) {
    reviewError.value = err instanceof Error ? err.message : '评价提交失败，请稍后重试'
  } finally {
    reviewSubmitting.value = false
  }
}

onMounted(async () => {
  try {
    await ensureGuardianToken()
    readQuery()
  } catch (err) {
    bookError.value = err instanceof Error ? err.message : '初始化失败，请稍后重试'
  }
})
</script>

<template>
  <section>
    <h1>预约试课</h1>
    <p v-if="!hasParams" class="card">
      缺少需求档案或教师编号，请从匹配结果页选择教师后进入。
      <RouterLink class="link-button" to="/parent/matching">前往匹配结果</RouterLink>
    </p>

    <template v-else>
      <!-- 明码价格：教师单价 + 试课价（5 折，明码低价标注） -->
      <div class="card price-card">
        <h2>明码价格</h2>
        <p class="price-line">
          教师单价 <strong>¥{{ unitPriceFen > 0 ? fenToYuan(unitPriceFen) : '-' }}</strong>/课时
          <span v-if="estimatedTrialPrice > 0" class="trial-price">
            试课价 <strong>¥{{ fenToYuan(estimatedTrialPrice) }}</strong>
            <span class="badge badge-discount">首课 5 折 · 明码低价</span>
          </span>
        </p>
        <p class="muted">试课不满意可申请首课全额退款（无需举证），退款将在 {{ 3 }} 个工作日内原路退回。</p>
      </div>

      <!-- 预约表单 -->
      <div class="card">
        <h2>选择试课时段</h2>
        <div class="form-row">
          <label>开始时间 <input v-model="startAt" type="datetime-local" /></label>
          <label>结束时间 <input v-model="endAt" type="datetime-local" /></label>
        </div>
        <div class="form-row">
          <span>授课模式：</span>
          <label><input v-model="mode" type="radio" value="ONLINE" /> 线上</label>
          <label><input v-model="mode" type="radio" value="OFFLINE" /> 线下</label>
        </div>
        <p class="muted meta-line">
          需求 {{ demandNo }} · 教师 {{ teacherNo }}
          <span v-if="matchNo"> · 匹配单 {{ matchNo }}</span>
        </p>
        <p v-if="conflictReason" class="banner banner-error">{{ conflictReason }}</p>
        <p v-if="bookError" class="banner banner-error">{{ bookError }}</p>
        <button type="button" :disabled="booking" @click="submitBooking">
          {{ booking ? '预约中…' : '预约试课' }}
        </button>
      </div>

      <!-- 已预约试课卡：退款 + 三方评价 -->
      <div v-if="trial" class="card trial-card">
        <div class="trial-head">
          <h2>试课已预约</h2>
          <span class="badge" :class="trial.status === 'BOOKED' ? 'badge-approved' : 'badge-idle'">
            {{ trial.status === 'BOOKED' ? 'BOOKED 已预约' : trial.status === 'REFUNDED' ? 'REFUNDED 已退款' : trial.status }}
          </span>
        </div>
        <ul class="trial-meta">
          <li>试课单号 <strong>{{ trial.trialNo }}</strong></li>
          <li>试课价 <strong>¥{{ fenToYuan(trial.price ?? 0) }}</strong>（原价 ¥{{ fenToYuan(unitPriceFen) }}/课时）</li>
          <li>时间 {{ timeLabel(trial.startAt) }} – {{ timeLabel(trial.endAt) }}</li>
        </ul>

        <!-- 全额退款 -->
        <div class="sub-panel">
          <h3>首课不满意？全额退款</h3>
          <p v-if="refund" class="refund-result">
            退款受理成功：退款单号 <strong>{{ refund.refundNo }}</strong> · 金额
            <strong>¥{{ fenToYuan(refund.amount ?? 0) }}</strong> · 状态 {{ refund.status }} · 预计
            {{ refund.expectedArrivalDays ?? 3 }} 天内原路退回
          </p>
          <p v-if="refundError" class="banner banner-error">{{ refundError }}</p>
          <button
            type="button"
            class="ghost"
            :disabled="refunding || trial.status === 'REFUNDED'"
            @click="submitRefund"
          >
            {{ refunding ? '退款申请中…' : '申请全额退款' }}
          </button>
        </div>

        <!-- 三方评价 -->
        <div class="sub-panel">
          <h3>试课三方评价（家长 / 学生 / 教师各一条）</h3>
          <div class="form-row role-row">
            <label v-for="item in REVIEWER_ROLES" :key="item.value" class="role-option">
              <input v-model="reviewForm.role" type="radio" :value="item.value" /> {{ item.label }}
            </label>
          </div>
          <div v-for="dim in DIMENSIONS" :key="dim.key" class="score-row">
            <span class="score-label">{{ dim.label }}</span>
            <span class="stars">
              <button
                v-for="star in 5"
                :key="star"
                type="button"
                class="star"
                :class="{ active: star <= reviewForm.scores[dim.key] }"
                :aria-label="`${dim.label} ${star} 星`"
                @click="setScore(dim.key, star)"
              >
                ★
              </button>
            </span>
          </div>
          <label class="proxy-row">
            <input v-if="reviewForm.role === 'STUDENT'" v-model="reviewForm.proxyByGuardian" type="checkbox" />
            <span v-if="reviewForm.role === 'STUDENT'">学生由家长代评（proxyByGuardian）</span>
          </label>
          <textarea
            v-model="reviewForm.content"
            rows="2"
            maxlength="1000"
            placeholder="补充评价（可选，最多 1000 字）"
          ></textarea>
          <p v-if="reviewError" class="banner banner-error">{{ reviewError }}</p>
          <button type="button" class="ghost" :disabled="reviewSubmitting" @click="submitReview">
            {{ reviewSubmitting ? '提交中…' : `提交${roleLabel(reviewForm.role)}评价` }}
          </button>
          <ul v-if="reviews.length > 0" class="review-list">
            <li v-for="item in reviews" :key="item.reviewNo">
              <span class="badge badge-idle">{{ roleLabel(item.reviewerRole) }}评价</span>
              <span v-if="item.proxyFlag" class="badge badge-pending">家长代评</span>
              <span class="muted">权重 {{ ((item.weightBps ?? 0) / 100).toFixed(0) }}% · 单号 {{ item.reviewNo }}</span>
            </li>
          </ul>
        </div>
      </div>

      <p><RouterLink to="/parent/matching">返回匹配结果</RouterLink> · <RouterLink to="/parent">返回家长端首页</RouterLink></p>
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
.price-line {
  font-size: 15px;
}
.trial-price {
  margin-left: 16px;
}
.badge {
  display: inline-block;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 13px;
}
.badge-discount {
  background: #fff0e6;
  color: #d25f00;
  margin-left: 8px;
}
.badge-idle {
  background: #f2f3f5;
  color: #4e5969;
}
.badge-pending {
  background: #fff3e0;
  color: #b26a00;
}
.badge-approved {
  background: #e8f7ec;
  color: #0f8a3d;
}
.form-row {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}
.form-row label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.meta-line {
  margin: 4px 0 12px;
}
.trial-card {
  border-color: #b8d0ff;
  background: #f4f8ff;
}
.trial-head {
  display: flex;
  align-items: center;
  gap: 12px;
}
.trial-head h2 {
  margin: 0 0 0;
}
.trial-meta {
  list-style: none;
  padding: 0;
  margin: 12px 0;
  line-height: 1.9;
}
.sub-panel {
  border-top: 1px dashed #d0d3d9;
  margin-top: 12px;
  padding-top: 12px;
}
.sub-panel h3 {
  margin: 0 0 8px;
}
.refund-result {
  background: #e8f7ec;
  color: #0f8a3d;
  border-radius: 4px;
  padding: 8px 12px;
}
.role-row {
  margin-bottom: 8px;
}
.score-row {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 6px;
}
.score-label {
  width: 90px;
}
.star {
  border: none;
  background: none;
  font-size: 20px;
  line-height: 1;
  color: #d0d3d9;
  cursor: pointer;
  padding: 0 2px;
}
.star.active {
  color: #f7ba1e;
}
.proxy-row {
  display: block;
  margin: 8px 0;
  min-height: 20px;
}
textarea {
  width: 100%;
  max-width: 560px;
  border: 1px solid #d0d3d9;
  border-radius: 4px;
  padding: 6px 8px;
  box-sizing: border-box;
  margin-bottom: 8px;
}
.review-list {
  list-style: none;
  padding: 0;
  margin: 12px 0 0;
}
.review-list li {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
  flex-wrap: wrap;
}
button:not(.star) {
  padding: 6px 14px;
  border: 1px solid #165dff;
  background: #165dff;
  color: #fff;
  border-radius: 4px;
  cursor: pointer;
  margin-right: 8px;
}
button:not(.star):disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
button.ghost:not(.star) {
  background: #fff;
  color: #165dff;
}
.link-button {
  display: inline-block;
  padding: 6px 14px;
  border: 1px solid #165dff;
  background: #165dff;
  color: #fff;
  border-radius: 4px;
  text-decoration: none;
  margin-left: 12px;
}
.banner {
  padding: 8px 12px;
  border-radius: 4px;
  max-width: 760px;
  margin-bottom: 12px;
}
.banner-error {
  background: #fdecec;
  color: #cb2634;
}
.muted {
  color: #86909c;
}
</style>
