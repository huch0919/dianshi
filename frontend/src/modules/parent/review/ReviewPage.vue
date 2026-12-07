<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { ApiError } from '../../../shared/api/http'
import { reviewTrial, type ReviewCreate } from '../../../shared/api/parentApi'
import { shouldShowProxySwitch } from './proxy'

interface Scores {
  clarity: number
  patience: number
  effectiveness: number
  punctuality: number
}

const DIMENSIONS: { key: keyof Scores; label: string }[] = [
  { key: 'clarity', label: '讲得清楚' },
  { key: 'patience', label: '有耐心' },
  { key: 'effectiveness', label: '效果可感知' },
  { key: 'punctuality', label: '守时与沟通' }
]

const route = useRoute()

/** 课次/试课编号与（可选）学生年龄来自路由查询：/parent/review?trialNo=...&age=11 */
const trialNo = ref(typeof route.query.trialNo === 'string' ? route.query.trialNo : '')
const studentAge = computed(() => {
  const raw = route.query.age
  const value = typeof raw === 'string' ? Number(raw) : NaN
  return Number.isFinite(value) ? value : undefined
})
/** 学生 <12 岁：学生评价卡片出现「家长代评」开关 */
const showProxySwitch = computed(() => shouldShowProxySwitch(studentAge.value))

const proxyByGuardian = ref(false)
const guardianScores = reactive<Scores>({ clarity: 5, patience: 5, effectiveness: 5, punctuality: 5 })
const studentScores = reactive<Scores>({ clarity: 5, patience: 5, effectiveness: 5, punctuality: 5 })
const guardianContent = ref('')
const studentContent = ref('')
const submitting = ref<'' | 'GUARDIAN' | 'STUDENT'>('')
const guardianMessage = ref('')
const studentMessage = ref('')

function scoresOf(source: Scores): Scores {
  return {
    clarity: source.clarity,
    patience: source.patience,
    effectiveness: source.effectiveness,
    punctuality: source.punctuality
  }
}

async function submitGuardian(): Promise<void> {
  await submit('GUARDIAN')
}

async function submitStudent(): Promise<void> {
  await submit('STUDENT')
}

async function submit(role: 'GUARDIAN' | 'STUDENT'): Promise<void> {
  guardianMessage.value = ''
  studentMessage.value = ''
  if (!trialNo.value.trim()) {
    setMessage(role, '请先填写课次编号（trialNo）')
    return
  }
  submitting.value = role
  const body: ReviewCreate = {
    reviewerRole: role,
    scores: scoresOf(role === 'GUARDIAN' ? guardianScores : studentScores),
    content: (role === 'GUARDIAN' ? guardianContent.value : studentContent.value).trim() || undefined,
    proxyByGuardian:
      role === 'STUDENT' && showProxySwitch.value && proxyByGuardian.value ? true : undefined
  }
  try {
    await reviewTrial(trialNo.value.trim(), body)
    setMessage(role, role === 'GUARDIAN' ? '家长评价已提交' : '学生评价已提交')
  } catch (err) {
    setMessage(role, err instanceof ApiError ? err.message : '评价提交失败，请稍后重试')
  } finally {
    submitting.value = ''
  }
}

function setMessage(role: 'GUARDIAN' | 'STUDENT', message: string): void {
  if (role === 'GUARDIAN') {
    guardianMessage.value = message
  } else {
    studentMessage.value = message
  }
}
</script>

<template>
  <section>
    <h1>家长与学生双评</h1>
    <p class="muted">
      家长与学生分别对课次评分（讲得清楚 / 有耐心 / 效果可感知 / 守时与沟通，1–5 分）。
      学生未满 12 岁由家长代评。
    </p>

    <div class="card inline-field">
      <label>
        课次编号
        <input v-model="trialNo" placeholder="如 TR202612100001" />
      </label>
      <p v-if="showProxySwitch" class="muted">
        学生年龄 {{ studentAge }} 岁（未满 12 岁）：学生评价可由家长代评。
      </p>
    </div>

    <div class="review-grid">
      <div class="card">
        <h2>家长评价</h2>
        <label v-for="dim in DIMENSIONS" :key="dim.key" class="score-row">
          {{ dim.label }}
          <select v-model.number="guardianScores[dim.key]">
            <option v-for="n in 5" :key="n" :value="n">{{ n }} 分</option>
          </select>
        </label>
        <textarea v-model="guardianContent" rows="3" maxlength="1000" placeholder="家长评价（选填）" />
        <button type="button" :disabled="submitting === 'GUARDIAN'" @click="submitGuardian">
          {{ submitting === 'GUARDIAN' ? '提交中…' : '提交家长评价' }}
        </button>
        <p v-if="guardianMessage" class="muted">{{ guardianMessage }}</p>
      </div>

      <div class="card">
        <h2>学生评价</h2>
        <label v-if="showProxySwitch" class="proxy-row">
          <input v-model="proxyByGuardian" type="checkbox" />
          家长代评（学生未满 12 岁）
        </label>
        <label v-for="dim in DIMENSIONS" :key="dim.key" class="score-row">
          {{ dim.label }}
          <select v-model.number="studentScores[dim.key]">
            <option v-for="n in 5" :key="n" :value="n">{{ n }} 分</option>
          </select>
        </label>
        <textarea v-model="studentContent" rows="3" maxlength="1000" placeholder="学生评价（选填）" />
        <button type="button" :disabled="submitting === 'STUDENT'" @click="submitStudent">
          {{ submitting === 'STUDENT' ? '提交中…' : '提交学生评价' }}
        </button>
        <p v-if="studentMessage" class="muted">{{ studentMessage }}</p>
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
}
.review-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(320px, 1fr));
  gap: 16px;
  max-width: 860px;
  margin-bottom: 16px;
}
.card h2 {
  margin-top: 0;
}
.inline-field {
  max-width: 860px;
  margin-bottom: 16px;
}
.inline-field input {
  margin-left: 8px;
  padding: 4px 8px;
}
.score-row,
.proxy-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin: 8px 0;
}
.score-row select {
  padding: 4px 8px;
}
textarea {
  width: 100%;
  box-sizing: border-box;
  margin: 8px 0;
  padding: 8px;
}
button {
  padding: 6px 16px;
  border: 1px solid #165dff;
  background: #165dff;
  color: #fff;
  border-radius: 4px;
  cursor: pointer;
}
button:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}
.muted {
  color: #86909c;
}
</style>
