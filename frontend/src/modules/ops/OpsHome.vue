<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { apiGet, apiPost } from '../../shared/api/http'
import {
  ACTION_TYPE_LABELS,
  OPS_ACTION_TYPES,
  canSubmitAction,
  requiresDualReview,
  validateAction,
  type ActionForm,
  type OpsActionType
} from './action'
import type {
  MockAccountAction,
  MockAnomalyItem,
  MockDisputeItem,
  MockPendingTeacher
} from '../../shared/api/mockOpsBackend'

type TabKey = 'teachers' | 'reviews' | 'disputes' | 'actions'

interface Page<T> {
  items: T[]
}

const tabs: { key: TabKey; label: string }[] = [
  { key: 'teachers', label: '待审资质' },
  { key: 'reviews', label: '异常评价' },
  { key: 'disputes', label: '纠纷工单' },
  { key: 'actions', label: '处置记录' }
]

const activeTab = ref<TabKey>('teachers')
const pendingTeachers = ref<MockPendingTeacher[]>([])
const anomalies = ref<MockAnomalyItem[]>([])
const disputes = ref<MockDisputeItem[]>([])
const actions = ref<MockAccountAction[]>([])
const loadError = ref('')

const form = reactive<ActionForm>({
  targetNo: '',
  actionType: 'DOWNWEIGHT' as OpsActionType,
  reason: ''
})
const submitError = ref('')
const submitSuccess = ref('')

const actionTypeOptions = OPS_ACTION_TYPES.map((type) => ({
  value: type,
  label: `${ACTION_TYPE_LABELS[type]}${requiresDualReview(type) ? '（需双人复核）' : ''}`
}))

async function loadAll(): Promise<void> {
  loadError.value = ''
  try {
    const [teachers, reviewList, disputeList, actionList] = await Promise.all([
      apiGet<Page<MockPendingTeacher>>('/v1/ops/teachers/pending'),
      apiGet<Page<MockAnomalyItem>>('/v1/ops/reviews/anomalies'),
      apiGet<Page<MockDisputeItem>>('/v1/ops/disputes'),
      apiGet<Page<MockAccountAction>>('/v1/ops/actions')
    ])
    pendingTeachers.value = teachers.items
    anomalies.value = reviewList.items
    disputes.value = disputeList.items
    actions.value = actionList.items
  } catch (error) {
    loadError.value = error instanceof Error ? error.message : '加载失败'
  }
}

async function submit(): Promise<void> {
  submitError.value = ''
  submitSuccess.value = ''
  const validation = validateAction(form)
  if (validation) {
    submitError.value = validation
    return
  }
  try {
    const created = await apiPost<MockAccountAction>('/v1/ops/actions', {
      targetNo: form.targetNo,
      actionType: form.actionType,
      reason: form.reason
    })
    submitSuccess.value = `已提交 ${ACTION_TYPE_LABELS[created.actionType]}：${created.status === 'PENDING_REVIEW' ? '待双人复核' : '已生效'}`
    form.targetNo = ''
    form.reason = ''
    await loadAll()
  } catch (error) {
    submitError.value = error instanceof Error ? error.message : '提交失败'
  }
}

onMounted(loadAll)
</script>

<template>
  <section class="ops-home">
    <h1>运营工作台</h1>
    <p class="hint">资质审核、异常评价、纠纷工单与处置记录；处置必须填写理由，冻结/清退需双人复核。</p>
    <p v-if="loadError" class="error">{{ loadError }}</p>

    <nav class="tabs">
      <button
        v-for="tab in tabs"
        :key="tab.key"
        :class="{ active: activeTab === tab.key }"
        @click="activeTab = tab.key"
      >
        {{ tab.label }}
      </button>
    </nav>

    <div v-if="activeTab === 'teachers'" class="panel">
      <ul>
        <li v-for="item in pendingTeachers" :key="item.applicationNo">
          {{ item.applicationNo }} · {{ item.displayName }} · {{ item.gradeBand }} · {{ item.submittedAt }}
        </li>
        <li v-if="pendingTeachers.length === 0" class="empty">暂无待审资质</li>
      </ul>
    </div>

    <div v-else-if="activeTab === 'reviews'" class="panel">
      <ul>
        <li v-for="item in anomalies" :key="item.reviewNos.join(',')">
          {{ item.category }} · {{ item.reviewNos.join(', ') }} · {{ item.basis }}
        </li>
        <li v-if="anomalies.length === 0" class="empty">暂无异常评价</li>
      </ul>
    </div>

    <div v-else-if="activeTab === 'disputes'" class="panel">
      <ul>
        <li v-for="item in disputes" :key="item.disputeNo">
          {{ item.disputeNo }} · 订单 {{ item.orderNo }} · {{ item.status }} · 裁决截止 {{ item.decideDeadline }}
        </li>
        <li v-if="disputes.length === 0" class="empty">暂无纠纷工单</li>
      </ul>
    </div>

    <div v-else class="panel">
      <ul>
        <li v-for="item in actions" :key="item.actionNo">
          {{ item.actionNo }} · {{ item.targetNo }} · {{ ACTION_TYPE_LABELS[item.actionType] }} · {{ item.status }} · {{ item.reason }}
        </li>
        <li v-if="actions.length === 0" class="empty">暂无处置记录</li>
      </ul>
    </div>

    <form class="action-form" @submit.prevent="submit">
      <h2>发起处置</h2>
      <label>
        处置对象
        <input v-model="form.targetNo" placeholder="教师编号 / 家长编号" />
      </label>
      <label>
        处置类型
        <select v-model="form.actionType">
          <option v-for="option in actionTypeOptions" :key="option.value" :value="option.value">
            {{ option.label }}
          </option>
        </select>
      </label>
      <label>
        处置理由（必填）
        <textarea v-model="form.reason" rows="3" placeholder="请填写处置理由" />
      </label>
      <p v-if="submitError" class="error">{{ submitError }}</p>
      <p v-if="submitSuccess" class="success">{{ submitSuccess }}</p>
      <button type="submit" :disabled="!canSubmitAction(form)">提交处置</button>
    </form>
  </section>
</template>

<style scoped>
.ops-home {
  max-width: 960px;
}
.hint {
  color: #666;
}
.tabs {
  display: flex;
  gap: 8px;
  margin: 16px 0;
}
.tabs button {
  padding: 6px 14px;
  border: 1px solid #d0d5dd;
  background: #fff;
  border-radius: 6px;
  cursor: pointer;
}
.tabs button.active {
  border-color: #165dff;
  color: #165dff;
}
.panel ul {
  list-style: none;
  padding: 0;
}
.panel li {
  padding: 8px 12px;
  border-bottom: 1px solid #eee;
}
.empty {
  color: #999;
}
.action-form {
  margin-top: 24px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  max-width: 480px;
}
.action-form label {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 14px;
}
.action-form input,
.action-form select,
.action-form textarea {
  padding: 6px 8px;
  border: 1px solid #d0d5dd;
  border-radius: 6px;
}
.action-form button {
  align-self: flex-start;
  padding: 8px 20px;
  background: #165dff;
  color: #fff;
  border: none;
  border-radius: 6px;
  cursor: pointer;
}
.action-form button:disabled {
  background: #c9cdd4;
  cursor: not-allowed;
}
.error {
  color: #d93026;
}
.success {
  color: #00a870;
}
</style>
