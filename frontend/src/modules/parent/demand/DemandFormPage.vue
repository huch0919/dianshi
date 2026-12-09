<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import {
  ensureGuardianToken,
  createDemand,
  getSubjectVisibility,
  type Demand,
  type DemandCreate
} from '../../../shared/api/parentApi'

/** 监护人授权政策版本（演示固定值，真实场景由平台下发） */
const POLICY_VERSION = 'POLICY-GUARDIAN-2026.11'

type GradeBand = DemandCreate['gradeBand']
type Mode = DemandCreate['mode']
type ConsentChannel = NonNullable<NonNullable<DemandCreate['guardianConsent']>['channel']>

const GRADE_OPTIONS: { value: GradeBand; label: string }[] = [
  { value: 'PRIMARY', label: '小学' },
  { value: 'JUNIOR', label: '初中' },
  { value: 'SENIOR', label: '高中' },
  { value: 'ADULT', label: '成人' }
]

/** 薄弱科目候选：平台同时受理学科类与非学科类（宪法 VIII / FR-036） */
const SUBJECT_OPTIONS: { value: string; label: string }[] = [
  { value: 'CHINESE', label: '语文' },
  { value: 'MATH', label: '数学' },
  { value: 'ENGLISH', label: '英语' },
  { value: 'PHYSICS', label: '物理' },
  { value: 'CHEMISTRY', label: '化学' },
  { value: 'BIOLOGY', label: '生物' },
  { value: 'ART', label: '美术' },
  { value: 'MUSIC', label: '音乐' },
  { value: 'PIANO', label: '钢琴' },
  { value: 'BASKETBALL', label: '篮球' },
  { value: 'SWIMMING', label: '游泳' },
  { value: 'CODING', label: '编程' }
]

const PERSONALITY_OPTIONS: string[] = ['耐心', '严格', '活泼', '启发式', '游戏化', '鼓励型']
const MODE_OPTIONS: { value: Mode; label: string }[] = [
  { value: 'ONLINE', label: '线上' },
  { value: 'OFFLINE', label: '线下' },
  { value: 'EITHER', label: '线上或线下' }
]

const CHANNEL_OPTIONS: { value: ConsentChannel; label: string }[] = [
  { value: 'APP', label: 'APP' },
  { value: 'WEB', label: '网页' },
  { value: 'OFFLINE', label: '线下' }
]

const DAY_OPTIONS = [1, 2, 3, 4, 5, 6, 7].map((day) => ({
  value: day,
  label: `周${'一二三四五六日'[day - 1]}`
}))

const CONSENT_STATUS_META: Record<
  NonNullable<Demand['consentStatus']>,
  { label: string; badgeClass: string }
> = {
  GRANTED: { label: '监护人已授权', badgeClass: 'badge badge-approved' },
  REVOKED: { label: '授权已撤销', badgeClass: 'badge badge-rejected' },
  EXPIRED: { label: '授权已过期', badgeClass: 'badge badge-expired' },
  NOT_REQUIRED: { label: '无需监护人授权', badgeClass: 'badge badge-idle' }
}

interface TimeSlotRow {
  dayOfWeek: number
  startTime: string
  endTime: string
}

const form = reactive({
  studentNo: '',
  gradeBand: '' as GradeBand | '',
  weakSubjects: [] as string[],
  personalityTags: [] as string[],
  learningGoal: '',
  budgetMinYuan: '',
  budgetMaxYuan: '',
  timeSlots: [{ dayOfWeek: 6, startTime: '09:00', endTime: '11:00' }] as TimeSlotRow[],
  mode: 'EITHER' as Mode,
  locationHint: '',
  consentConfirmed: false,
  consentChannel: 'WEB' as ConsentChannel
})

const demand = ref<Demand | null>(null)
const loading = ref(false)
const submitting = ref(false)
const pageError = ref('')
const submitError = ref('')
/** T074 兜底开关：运营按学段/地区隐藏的科目码；读取失败时保持全量科目，不影响建档 */
const hiddenSubjects = ref<string[]>([])
const subjectOptions = computed(() =>
  SUBJECT_OPTIONS.filter((opt) => !hiddenSubjects.value.includes(opt.value))
)

/** 按当前学段刷新可见科目（运营改配置后刷新页面即生效，无需发版） */
async function loadSubjectVisibility(): Promise<void> {
  try {
    const view = await getSubjectVisibility({
      gradeBand: form.gradeBand || undefined
    })
    hiddenSubjects.value = Array.isArray(view?.hiddenSubjects) ? view.hiddenSubjects : []
  } catch {
    hiddenSubjects.value = []
  }
}

watch(
  () => form.gradeBand,
  () => {
    void loadSubjectVisibility()
  }
)

/** 学段为小学/初中时视为未成年人，监护人授权区自动出现 */
const isMinor = computed(() => form.gradeBand === 'PRIMARY' || form.gradeBand === 'JUNIOR')
const consentBlockHint = computed(() =>
  isMinor.value && !form.consentConfirmed ? '未成年人需监护人授权' : ''
)
const submitDisabled = computed(() => submitting.value || (isMinor.value && !form.consentConfirmed))

function toggleTag(list: string[], value: string): void {
  const index = list.indexOf(value)
  if (index >= 0) {
    list.splice(index, 1)
  } else {
    list.push(value)
  }
}

function toggleSubject(value: string): void {
  toggleTag(form.weakSubjects, value)
}

function togglePersonality(value: string): void {
  toggleTag(form.personalityTags, value)
}

function addTimeSlot(): void {
  form.timeSlots.push({ dayOfWeek: 1, startTime: '18:00', endTime: '20:00' })
}

function removeTimeSlot(index: number): void {
  if (form.timeSlots.length > 1) {
    form.timeSlots.splice(index, 1)
  }
}

function validateForm(): string {
  if (!form.studentNo.trim()) return '请填写学生昵称'
  if (!form.gradeBand) return '请选择学段'
  if (form.weakSubjects.length === 0) return '请至少选择一门薄弱科目'
  if (!form.learningGoal.trim()) return '请填写学习目标'
  const min = Number.parseFloat(form.budgetMinYuan)
  const max = Number.parseFloat(form.budgetMaxYuan)
  if (!Number.isFinite(min) || !Number.isFinite(max) || min < 0 || max < min) {
    return '请填写有效的预算区间（下限 ≤ 上限）'
  }
  if (form.timeSlots.length === 0) return '请至少填写一行可上课时段'
  for (let i = 0; i < form.timeSlots.length; i += 1) {
    const slot = form.timeSlots[i]
    if (!slot.startTime || !slot.endTime || slot.startTime >= slot.endTime) {
      return `第 ${i + 1} 行时段起止时间不合法（开始需早于结束）`
    }
  }
  if (form.mode === 'OFFLINE' && !form.locationHint.trim()) return '线下授课需填写地点提示'
  if (isMinor.value && !form.consentConfirmed) return '未成年人需监护人授权'
  return ''
}

function yuanToFen(input: string): number {
  return Math.round(Number.parseFloat(input) * 100)
}

async function handleSubmit(): Promise<void> {
  submitError.value = ''
  const invalid = validateForm()
  if (invalid) {
    submitError.value = invalid
    return
  }
  const payload: DemandCreate = {
    studentNo: form.studentNo.trim(),
    gradeBand: form.gradeBand as GradeBand,
    weakSubjects: [...form.weakSubjects],
    personalityTags: [...form.personalityTags],
    learningGoal: form.learningGoal.trim(),
    budgetMin: yuanToFen(form.budgetMinYuan),
    budgetMax: yuanToFen(form.budgetMaxYuan),
    timeSlots: form.timeSlots.map((row) => ({
      dayOfWeek: row.dayOfWeek,
      startTime: row.startTime,
      endTime: row.endTime
    })),
    mode: form.mode,
    locationHint: form.mode === 'OFFLINE' ? form.locationHint.trim() : undefined,
    guardianConsent: isMinor.value
      ? {
          confirmed: form.consentConfirmed,
          policyVersion: POLICY_VERSION,
          channel: form.consentChannel
        }
      : undefined
  }
  submitting.value = true
  try {
    demand.value = await createDemand(payload)
  } catch (err) {
    submitError.value = err instanceof Error ? err.message : '提交失败，请稍后重试'
  } finally {
    submitting.value = false
  }
}

/** 回到表单重新填写（新建另一份档案） */
function resetForm(): void {
  demand.value = null
  submitError.value = ''
}

onMounted(async () => {
  loading.value = true
  try {
    await ensureGuardianToken()
    await loadSubjectVisibility()
  } catch (err) {
    pageError.value = err instanceof Error ? err.message : '初始化失败，请稍后重试'
  } finally {
    loading.value = false
  }
})
</script>

<template>
  <section>
    <h1>孩子建档</h1>
    <p v-if="pageError" class="banner banner-error">{{ pageError }}</p>
    <p v-if="loading" class="muted">加载中…</p>

    <!-- 建档表单 -->
    <form v-if="demand === null" class="card" @submit.prevent="handleSubmit">
      <h2>学生信息</h2>
      <label class="field">
        <span>学生昵称 studentNo</span>
        <input v-model="form.studentNo" type="text" placeholder="如：小点（仅昵称，不采集真实姓名）" />
      </label>
      <label class="field">
        <span>学段 gradeBand</span>
        <select v-model="form.gradeBand">
          <option value="" disabled>请选择学段</option>
          <option v-for="opt in GRADE_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
        </select>
      </label>

      <div class="field">
        <span>薄弱科目 weakSubjects（可多选）</span>
        <div class="chips">
          <button
            v-for="opt in subjectOptions"
            :key="opt.value"
            type="button"
            class="chip"
            :class="{ active: form.weakSubjects.includes(opt.value) }"
            @click="toggleSubject(opt.value)"
          >
            {{ opt.label }}
          </button>
        </div>
      </div>
      <div class="field">
        <span>性格标签 personalityTags（可多选，用于风格相容推荐）</span>
        <div class="chips">
          <button
            v-for="tag in PERSONALITY_OPTIONS"
            :key="tag"
            type="button"
            class="chip"
            :class="{ active: form.personalityTags.includes(tag) }"
            @click="togglePersonality(tag)"
          >
            {{ tag }}
          </button>
        </div>
      </div>
      <label class="field">
        <span>学习目标 learningGoal</span>
        <textarea
          v-model="form.learningGoal"
          rows="3"
          placeholder="如：半年内数学稳定到班级前 10，补齐函数与几何薄弱点"
        ></textarea>
      </label>

      <h2>预算与时段</h2>
      <div class="budget-row">
        <label class="field">
          <span>单课时预算下限（元）</span>
          <input v-model="form.budgetMinYuan" type="number" min="0" step="1" placeholder="如：150" />
        </label>
        <label class="field">
          <span>单课时预算上限（元）</span>
          <input v-model="form.budgetMaxYuan" type="number" min="0" step="1" placeholder="如：300" />
        </label>
      </div>
      <div class="field">
        <span>可上课时段 timeSlots（星期 + 起止时间，可增删）</span>
        <div v-for="(slot, index) in form.timeSlots" :key="index" class="slot-row">
          <select v-model="slot.dayOfWeek" title="星期">
            <option v-for="opt in DAY_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
          </select>
          <input v-model="slot.startTime" type="time" title="开始时间" />
          <input v-model="slot.endTime" type="time" title="结束时间" />
          <button type="button" :disabled="form.timeSlots.length <= 1" @click="removeTimeSlot(index)">
            移除
          </button>
        </div>
        <button type="button" class="ghost" @click="addTimeSlot">+ 添加时段</button>
      </div>
      <div class="field">
        <span>授课模式 mode</span>
        <div class="chips">
          <label v-for="opt in MODE_OPTIONS" :key="opt.value" class="radio-chip">
            <input v-model="form.mode" type="radio" name="mode" :value="opt.value" />
            {{ opt.label }}
          </label>
        </div>
      </div>
      <label v-if="form.mode === 'OFFLINE'" class="field">
        <span>地点提示 locationHint（必填，真实地址不落业务库）</span>
        <input v-model="form.locationHint" type="text" placeholder="如：海淀区中关村附近，地铁 4 号线沿线" />
      </label>

      <!-- 监护人授权区：学段为小学/初中时自动出现 -->
      <div v-if="isMinor" class="consent-area">
        <h2>监护人授权</h2>
        <p class="muted">
          未成年学员需监护人单独授权后方可建档与匹配。授权政策版本：
          <strong>{{ POLICY_VERSION }}</strong>
        </p>
        <label class="consent-check">
          <input v-model="form.consentConfirmed" type="checkbox" />
          我已阅读并同意《监护人授权政策》，确认为本学员建档并使用匹配服务
        </label>
        <label class="field">
          <span>授权渠道 channel</span>
          <select v-model="form.consentChannel">
            <option v-for="opt in CHANNEL_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
          </select>
        </label>
        <p v-if="consentBlockHint" class="banner banner-error">{{ consentBlockHint }}</p>
      </div>

      <p v-if="submitError" class="banner banner-error">{{ submitError }}</p>
      <button type="submit" :disabled="submitDisabled">
        {{ submitting ? '提交中…' : '提交建档' }}
      </button>
      <p v-if="submitDisabled" class="muted consent-hint">未成年人需监护人授权后才能提交</p>
    </form>

    <!-- 提交成功：档案摘要 -->
    <div v-else class="card status-area">
      <h2>建档成功</h2>
      <ul class="demand-meta">
        <li>
          档案编号 <strong>{{ demand.demandNo }}</strong>
        </li>
        <li>
          当前版本 <span class="badge badge-idle">v{{ demand.version }}</span>
        </li>
        <li>
          未成年人档案
          <span :class="demand.minorFlag ? 'badge badge-pending' : 'badge badge-idle'">
            {{ demand.minorFlag ? '是（已脱敏）' : '否' }}
          </span>
        </li>
        <li>
          授权状态
          <span :class="CONSENT_STATUS_META[demand.consentStatus ?? 'NOT_REQUIRED'].badgeClass">
            {{ CONSENT_STATUS_META[demand.consentStatus ?? 'NOT_REQUIRED'].label }}
          </span>
        </li>
        <li v-if="demand.consentRef">
          授权记录号 <strong>{{ demand.consentRef }}</strong>
        </li>
        <li v-if="(demand.maskedFields ?? []).length > 0" class="muted">
          未成年人保护：以下字段已脱敏——{{ (demand.maskedFields ?? []).join('、') }}
        </li>
      </ul>
      <div class="actions">
        <RouterLink
          class="link-button"
          :to="{ path: '/parent/matching', query: { demandNo: demand.demandNo ?? '' } }"
        >
          发起匹配
        </RouterLink>
        <button type="button" class="ghost" @click="resetForm">重新填写</button>
      </div>
    </div>

    <p><RouterLink to="/parent">返回家长端首页</RouterLink></p>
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
.field {
  display: block;
  margin-bottom: 12px;
}
.field span {
  display: block;
  margin-bottom: 4px;
  color: #4e5969;
}
input,
select,
textarea {
  padding: 6px 8px;
  border: 1px solid #d0d3d9;
  border-radius: 4px;
  font-family: inherit;
}
.field input[type='text'],
.field input[type='number'],
.field select,
.field textarea {
  width: 360px;
  max-width: 100%;
}
.budget-row {
  display: flex;
  gap: 16px;
}
.slot-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 8px;
  align-items: center;
}
.chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.chip {
  padding: 4px 12px;
  border: 1px solid #d0d3d9;
  border-radius: 999px;
  background: #fff;
  color: #4e5969;
  cursor: pointer;
}
.chip.active {
  background: #165dff;
  border-color: #165dff;
  color: #fff;
}
.radio-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 12px;
  border: 1px solid #d0d3d9;
  border-radius: 999px;
  cursor: pointer;
}
.consent-area {
  border: 1px dashed #f0a020;
  background: #fff7e8;
  border-radius: 8px;
  padding: 12px;
  margin-bottom: 12px;
}
.consent-check {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-bottom: 12px;
  cursor: pointer;
}
.consent-check input {
  margin-top: 4px;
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
.link-button {
  display: inline-block;
  padding: 6px 14px;
  border: 1px solid #165dff;
  background: #165dff;
  color: #fff;
  border-radius: 4px;
  margin-right: 8px;
  text-decoration: none;
}
.actions {
  margin-top: 12px;
}
.badge {
  display: inline-block;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 13px;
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
.badge-rejected {
  background: #fdecec;
  color: #cb2634;
}
.badge-expired {
  background: #f4e8fd;
  color: #722ed1;
}
.demand-meta {
  list-style: none;
  padding: 0;
  margin: 0 0 8px;
  line-height: 2;
}
.banner {
  padding: 8px 12px;
  border-radius: 4px;
  max-width: 760px;
}
.banner-error {
  background: #fdecec;
  color: #cb2634;
}
.muted {
  color: #86909c;
}
.consent-hint {
  margin-top: 8px;
}
</style>
