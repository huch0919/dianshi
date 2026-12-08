<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { ApiError } from '../../../shared/api/http'
import {
  createMatch,
  ensureGuardianToken,
  explainRecommendation,
  listDemands,
  type Candidate,
  type DemandSummary,
  type Explanation,
  type MatchResponse,
  type MatchReason,
  type RelaxableCondition,
  type RelaxOverrides
} from '../../../shared/api/parentApi'
import { buildRelaxOverrides, RELAX_CODE_LABELS } from './relax'

/** 展开候选的理由明细状态：追问结果缓存，失败时回退展示首次匹配理由 */
interface ExplainState {
  loading: boolean
  explanation: Explanation | null
  /** 追问失败改用首次匹配理由时置 true */
  fallback: boolean
  error: string
}

const GRADE_LABELS: Record<string, string> = {
  PRIMARY: '小学',
  JUNIOR: '初中',
  SENIOR: '高中',
  ADULT: '成人'
}

const route = useRoute()
const router = useRouter()

const demandNo = ref('')
/** 监护人名下有效建档（GET /v1/demands）：URL 未带 demandNo 时用于选择发起匹配 */
const demands = ref<DemandSummary[]>([])
const relaxOverrides = ref<RelaxOverrides | undefined>(undefined)
const match = ref<MatchResponse | null>(null)
const loading = ref(false)
const matching = ref(false)
const pageError = ref('')
const matchError = ref('')

/** 409 候选不足：insufficientReason + relaxable 放宽建议 */
const insufficient = ref<{ insufficientReason: string; relaxable: RelaxableCondition[] } | null>(null)
/** 后端返回 200 但候选不足 3 位时的兜底提示（契约约定 <3 应返回 409） */
const tooFewHint = ref('')

const explainState = reactive<Record<string, ExplainState>>({})
const expanded = ref<Set<string>>(new Set())

const hasDemand = computed(() => demandNo.value.trim().length > 0)
/** 是否处于放宽后重匹配（用于提示条） */
const isRelaxed = computed(() => relaxOverrides.value !== undefined)

function fenToYuan(fen: number): string {
  return (fen / 100).toFixed(2)
}

function slotLabel(slot: { dayOfWeek?: number; startTime?: string; endTime?: string }): string {
  const day = typeof slot.dayOfWeek === 'number' && slot.dayOfWeek >= 1 && slot.dayOfWeek <= 7 ? slot.dayOfWeek : 1
  return `周${'一二三四五六日'[day - 1]} ${slot.startTime ?? ''}–${slot.endTime ?? ''}`
}

function distanceLabel(candidate: Candidate): string {
  return typeof candidate.distanceMeters === 'number'
    ? `${(candidate.distanceMeters / 1000).toFixed(1)} km`
    : '线上'
}

function weightPercent(weightBps: number): string {
  return `${(weightBps / 100).toFixed(0)}%`
}

function gradeLabel(candidate: Candidate): string {
  return candidate.gradeBand ? GRADE_LABELS[candidate.gradeBand] ?? candidate.gradeBand : '-'
}

function parseRelaxOverrides(raw: unknown): RelaxOverrides | undefined {
  if (typeof raw !== 'string' || !raw) return undefined
  try {
    const parsed = JSON.parse(raw) as unknown
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
      return parsed as RelaxOverrides
    }
  } catch {
    // 非法 relax 参数按未放宽处理
  }
  return undefined
}

function readQuery(): void {
  const queryDemandNo = route.query.demandNo
  demandNo.value = typeof queryDemandNo === 'string' ? queryDemandNo : ''
  relaxOverrides.value = parseRelaxOverrides(route.query.relax)
}

/** 发起匹配（limit 5）；409 时进入放宽建议流程 */
async function runMatch(): Promise<void> {
  if (!hasDemand.value) return
  matchError.value = ''
  insufficient.value = null
  tooFewHint.value = ''
  match.value = null
  expanded.value = new Set()
  // 重匹配后旧追问缓存失效，避免展示上一次匹配的理由
  for (const key of Object.keys(explainState)) {
    delete explainState[key]
  }
  matching.value = true
  try {
    const result = await createMatch({
      demandNo: demandNo.value.trim(),
      limit: 5,
      relaxOverrides: relaxOverrides.value
    })
    match.value = result
    if (result.candidates.length < 3) {
      tooFewHint.value = `本次仅返回 ${result.candidates.length} 位候选，少于最低 3 位`
    }
  } catch (err) {
    if (err instanceof ApiError && err.status === 409 && err.details) {
      const detail = err.details as { insufficientReason?: unknown; relaxable?: unknown }
      const relaxable = Array.isArray(detail.relaxable) ? (detail.relaxable as RelaxableCondition[]) : []
      insufficient.value = {
        insufficientReason: typeof detail.insufficientReason === 'string' ? detail.insufficientReason : err.message,
        relaxable
      }
    } else {
      matchError.value = err instanceof Error ? err.message : '匹配失败，请稍后重试'
    }
  } finally {
    matching.value = false
  }
}

/** 切换需求档案：更新 demandNo（清除旧放宽条件）后重新匹配 */
async function selectDemand(no: string): Promise<void> {
  if (!no || no === demandNo.value) return
  demandNo.value = no
  relaxOverrides.value = undefined
  const query: Record<string, string> = { ...route.query } as Record<string, string>
  delete query.relax
  query.demandNo = no
  await router.replace({ query })
  await runMatch()
}

/** 按建议放宽重匹配：建议值合并为 relaxOverrides，经 query 传递重发起（不改写原档案版本） */
async function rematchWithSuggestions(): Promise<void> {
  if (!insufficient.value || insufficient.value.relaxable.length === 0) return
  const overrides = buildRelaxOverrides(insufficient.value.relaxable)
  relaxOverrides.value = overrides
  await router.replace({
    query: { ...route.query, relax: JSON.stringify(overrides) }
  })
  await runMatch()
}

/** 展开「为什么推荐他」：调 explain 追问（与首次展示一致），失败回退首次理由 */
async function toggleExplain(candidate: Candidate): Promise<void> {
  const teacherNo = candidate.teacherNo
  const next = new Set(expanded.value)
  if (next.has(teacherNo)) {
    next.delete(teacherNo)
    expanded.value = next
    return
  }
  next.add(teacherNo)
  expanded.value = next
  const state: ExplainState = explainState[teacherNo] ?? { loading: false, explanation: null, fallback: false, error: '' }
  if (state.explanation || state.fallback) return
  explainState[teacherNo] = { ...state, loading: true, error: '' }
  try {
    const explanation = await explainRecommendation(match.value?.matchNo ?? '', teacherNo)
    explainState[teacherNo] = { loading: false, explanation, fallback: false, error: '' }
  } catch (err) {
    explainState[teacherNo] = {
      loading: false,
      explanation: { teacherNo, totalScore: candidate.totalScore, reasons: candidate.reasons },
      fallback: true,
      error: err instanceof Error ? err.message : '追问失败'
    }
  }
}

/** 展开面板展示的理由（追问结果优先，失败回退首次匹配理由） */
function displayReasons(candidate: Candidate): MatchReason[] {
  const state = explainState[candidate.teacherNo]
  return state?.explanation?.reasons ?? candidate.reasons
}

function displayTotal(candidate: Candidate): number {
  const state = explainState[candidate.teacherNo]
  return state?.explanation?.totalScore ?? candidate.totalScore
}

/** Σcontribution 与 totalScore 的一致性校验 */
function contributionConsistent(candidate: Candidate): boolean {
  const sum = displayReasons(candidate).reduce((acc, reason) => acc + reason.contribution, 0)
  return sum === displayTotal(candidate)
}

onMounted(async () => {
  loading.value = true
  try {
    await ensureGuardianToken()
    readQuery()
    // 建档列表始终尝试拉取：带 demandNo 时提供「切换档案」，不带时供选择发起
    try {
      demands.value = await listDemands()
    } catch {
      demands.value = []
    }
    if (hasDemand.value) {
      await runMatch()
    } else if (demands.value.length > 0) {
      demandNo.value = demands.value[0].demandNo
      await router.replace({ query: { ...route.query, demandNo: demandNo.value } })
      await runMatch()
    }
  } catch (err) {
    pageError.value = err instanceof Error ? err.message : '初始化失败，请稍后重试'
  } finally {
    loading.value = false
  }
})
</script>

<template>
  <section>
    <h1>匹配结果</h1>
    <p v-if="pageError" class="banner banner-error">{{ pageError }}</p>
    <p v-if="loading" class="muted">加载中…</p>

    <div v-if="!hasDemand && demands.length > 0" class="card">
      <p>请选择要发起匹配的孩子建档：</p>
      <ul class="demand-list">
        <li v-for="item in demands" :key="item.demandNo">
          <span class="demand-meta">
            {{ item.studentNo }} · {{ GRADE_LABELS[item.gradeBand] ?? item.gradeBand }}
            · {{ item.weakSubjects.join(' / ') }} · {{ item.mode }}
            <span class="muted">（v{{ item.version }} {{ item.demandNo }}）</span>
          </span>
          <button type="button" @click="selectDemand(item.demandNo)">用该档案匹配</button>
        </li>
      </ul>
      <RouterLink class="link-button ghost-link" to="/parent/demand">新建建档</RouterLink>
    </div>

    <div v-else-if="!hasDemand" class="card">
      <p>缺少需求档案编号，请先完成孩子建档。</p>
      <RouterLink class="link-button" to="/parent/demand">前往建档</RouterLink>
    </div>

    <div v-else class="card toolbar">
      <span>需求档案 <strong>{{ demandNo }}</strong></span>
      <span v-if="isRelaxed" class="badge badge-pending">已按建议放宽条件（不影响档案版本）</span>
      <button type="button" :disabled="matching" @click="runMatch">
        {{ matching ? '匹配中…' : '重新匹配' }}
      </button>
      <select v-if="demands.length > 0" class="demand-switch" :value="demandNo" :disabled="matching"
        @change="selectDemand(($event.target as HTMLSelectElement).value)">
        <option v-for="item in demands" :key="item.demandNo" :value="item.demandNo">
          {{ item.studentNo }} · {{ GRADE_LABELS[item.gradeBand] ?? item.gradeBand }} ·
          {{ item.weakSubjects.join('/') }}
        </option>
      </select>
    </div>

    <!-- 409 候选不足：原因 + 可放宽项 -->
    <div v-if="insufficient" class="card insufficient-area">
      <h2>候选教师不足</h2>
      <p class="insufficient-reason">{{ insufficient.insufficientReason }}</p>
      <div v-if="insufficient.relaxable.length > 0">
        <h3>可放宽条件</h3>
        <ul class="relax-list">
          <li v-for="item in insufficient.relaxable" :key="item.code">
            <span class="badge badge-idle">{{ RELAX_CODE_LABELS[item.code] }}</span>
            {{ item.currentValue }} → {{ item.suggestedValue }}
            <span class="muted">（预计新增 {{ item.estimatedNewCandidates }} 位）</span>
          </li>
        </ul>
        <button type="button" :disabled="matching" @click="rematchWithSuggestions">
          {{ matching ? '匹配中…' : '按建议放宽重匹配' }}
        </button>
      </div>
      <p v-else class="muted">当前条件暂无建议放宽项，可调整学段或薄弱科目后重试。</p>
    </div>

    <p v-if="matchError" class="banner banner-error">{{ matchError }}</p>
    <p v-if="tooFewHint" class="banner banner-error">{{ tooFewHint }}</p>

    <!-- 匹配成功：候选卡片 -->
    <div v-if="match" class="match-meta muted">
      匹配单号 {{ match.matchNo }} · 权重版本 {{ match.weightVersion }} · 共 {{ match.candidates.length }} 位候选
    </div>

    <div v-for="candidate in match?.candidates ?? []" :key="candidate.teacherNo" class="card candidate-card">
      <div class="candidate-head">
        <div>
          <h2>{{ candidate.displayName }}</h2>
          <p class="muted">
            {{ candidate.teacherNo }} · {{ gradeLabel(candidate) }}
            <span v-if="candidate.styleTags?.length"> · {{ candidate.styleTags.join(' / ') }}</span>
          </p>
        </div>
        <div class="scores">
          <span class="score-main">{{ candidate.totalScore }}</span>
          <span class="muted">匹配分</span>
        </div>
      </div>
      <ul class="candidate-meta">
        <li>
          单价 <strong>¥{{ fenToYuan(candidate.unitPrice) }}</strong>/课时
        </li>
        <li>
          方式 <span class="badge badge-idle">{{ distanceLabel(candidate) }}</span>
        </li>
        <li>信用分 {{ candidate.creditScore ?? '-' }}</li>
        <li>
          可约时段
          <span v-if="(candidate.availableSlots ?? []).length === 0" class="muted">-</span>
          <span v-for="slot in candidate.availableSlots ?? []" :key="slotLabel(slot)" class="badge badge-idle slot-badge">
            {{ slotLabel(slot) }}
          </span>
        </li>
      </ul>
      <button type="button" class="ghost" @click="toggleExplain(candidate)">
        {{ expanded.has(candidate.teacherNo) ? '收起理由' : '为什么推荐他' }}
      </button>

      <!-- 试课 / 下单入口：携带需求与教师明码单价 -->
      <div class="entry-row">
        <RouterLink
          class="link-button"
          :to="{
            path: '/parent/trial',
            query: {
              demandNo,
              teacherNo: candidate.teacherNo,
              unitPrice: String(candidate.unitPrice ?? 0),
              matchNo: match?.matchNo ?? ''
            }
          }"
        >
          预约试课（首课 5 折）
        </RouterLink>
        <RouterLink
          class="link-button ghost-link"
          :to="{
            path: '/parent/order',
            query: {
              demandNo,
              teacherNo: candidate.teacherNo,
              unitPrice: String(candidate.unitPrice ?? 0)
            }
          }"
        >
          购买课时包
        </RouterLink>
      </div>

      <!-- 理由明细：六特征逐项 -->
      <div v-if="expanded.has(candidate.teacherNo)" class="reason-panel">
        <p v-if="explainState[candidate.teacherNo]?.loading" class="muted">追问中…</p>
        <p v-if="explainState[candidate.teacherNo]?.error" class="muted">
          {{ explainState[candidate.teacherNo]?.error }}，以下为首次匹配理由。
        </p>
        <ul class="reason-list">
          <li v-for="reason in displayReasons(candidate)" :key="reason.featureCode">
            <div class="reason-line">
              <strong>{{ reason.featureLabel }}</strong>
              <span class="muted">权重 {{ weightPercent(reason.weightBps) }} · 贡献 {{ reason.contribution }}</span>
              <span v-if="reason.coldStart" class="badge badge-pending">数据不足（中性分）</span>
            </div>
            <p class="evidence">{{ reason.evidence }}</p>
          </li>
        </ul>
        <p class="sum-check">
          <template v-if="contributionConsistent(candidate)">
            <span class="badge badge-approved">贡献度合计一致 ✓</span>
          </template>
          <template v-else>
            <span class="badge badge-rejected">贡献度合计不一致 ✗</span>
          </template>
        </p>
      </div>
    </div>

    <p v-if="match && match.candidates.length === 0" class="muted">暂无候选教师。</p>
    <p><RouterLink to="/parent/demand">返回建档</RouterLink> · <RouterLink to="/parent">返回家长端首页</RouterLink></p>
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
.toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.demand-list {
  list-style: none;
  padding: 0;
  margin: 0 0 12px;
}
.demand-list li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 6px 0;
  border-bottom: 1px dashed #e5e6eb;
}
.demand-meta {
  color: #1d2129;
}
.demand-switch {
  padding: 5px 8px;
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  background: #fff;
  color: #1d2129;
  max-width: 260px;
}
.candidate-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
}
.candidate-head h2 {
  margin: 0 0 4px;
}
.candidate-head p {
  margin: 0;
}
.scores {
  text-align: right;
}
.score-main {
  font-size: 24px;
  font-weight: 700;
  color: #165dff;
  display: block;
}
.candidate-meta {
  list-style: none;
  padding: 0;
  margin: 12px 0;
  line-height: 1.9;
}
.slot-badge {
  margin-left: 6px;
}
.reason-panel {
  border-top: 1px dashed #d0d3d9;
  margin-top: 12px;
  padding-top: 12px;
}
.reason-list {
  list-style: none;
  padding: 0;
  margin: 0;
}
.reason-list li {
  margin-bottom: 10px;
}
.reason-line {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.evidence {
  margin: 4px 0 0;
  color: #4e5969;
}
.sum-check {
  margin: 8px 0 0;
}
.entry-row {
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px dashed #d0d3d9;
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
}
.entry-row .link-button {
  margin-left: 0;
}
.ghost-link {
  background: #fff !important;
  color: #165dff !important;
}
.insufficient-area {
  border-color: #f0a020;
  background: #fff7e8;
}
.insufficient-area h2 {
  margin-top: 0;
}
.insufficient-reason {
  color: #b26a00;
}
.relax-list {
  padding-left: 20px;
}
.match-meta {
  margin-bottom: 12px;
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
  text-decoration: none;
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
