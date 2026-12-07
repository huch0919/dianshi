<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { ApiError } from '../../../shared/api/http'
import {
  ensureTeacherToken,
  listCreditRedemptions,
  listCreditSources,
  redeemCredit,
  type CreditItemType,
  type CreditRedemptionList,
  type CreditSourceEvent
} from '../../../shared/api/teacherApi'
import { buildCreditSources, creditItemLabel, redeemable } from './credit'

const list = ref<CreditRedemptionList | null>(null)
const sources = ref<CreditSourceEvent[]>([])
const loading = ref(false)
const pageError = ref('')
const redeeming = ref<'' | CreditItemType>('')
const message = ref('')

const sourceViews = computed(() => buildCreditSources(sources.value))
const history = computed(() => list.value?.history ?? [])
const items = computed(() => list.value?.items ?? [])
const availablePoints = computed(() => list.value?.availablePoints ?? 0)

async function refresh(): Promise<void> {
  const [redemptionList, sourceList] = await Promise.all([listCreditRedemptions(), listCreditSources()])
  list.value = redemptionList
  sources.value = sourceList
}

onMounted(async () => {
  loading.value = true
  try {
    await ensureTeacherToken()
    await refresh()
  } catch (err) {
    pageError.value = err instanceof ApiError ? err.message : '信用积分加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
})

async function redeem(itemType: CreditItemType): Promise<void> {
  message.value = ''
  redeeming.value = itemType
  try {
    const redemption = await redeemCredit(itemType)
    message.value = `已兑换「${creditItemLabel(itemType)}」，消耗 ${redemption.costPoints} 积分`
    await refresh()
  } catch (err) {
    message.value = err instanceof ApiError ? err.message : '兑换失败，请稍后重试'
  } finally {
    redeeming.value = ''
  }
}

function formatDateTime(value: string | null | undefined): string {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

function signedPoints(delta: number): string {
  return delta >= 0 ? `+${delta}` : String(delta)
}

const STATUS_LABELS: Record<string, string> = {
  APPLIED: '生效中',
  EXPIRED: '已过期',
  REVOKED: '已撤销'
}
</script>

<template>
  <section>
    <h1>信用与积分</h1>
    <p class="muted">
      积分只影响曝光配额、派单优先级与费率档位，不可变现、不可抵扣课时费。档位变更仅次月 1 日生效。
    </p>

    <p v-if="pageError" class="banner banner-error">{{ pageError }}</p>
    <p v-if="loading" class="muted">加载中…</p>

    <template v-if="!loading && list">
      <div class="card summary-card">
        <div class="summary-label">当前可用积分</div>
        <div class="summary-amount">{{ availablePoints }}</div>
        <p class="muted summary-meta">已扣除历史兑换消耗；余额不足时无法兑换。</p>
        <p v-if="message" class="notice">{{ message }}</p>
      </div>

      <div class="card">
        <h2>积分来源</h2>
        <table v-if="sourceViews.length > 0" class="data-table">
          <thead>
            <tr>
              <th>事件</th>
              <th>来源单据</th>
              <th>分值变化</th>
              <th>发生时间</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="source in sourceViews" :key="`${source.eventType}-${source.sourceNo}`">
              <td>{{ source.label }}</td>
              <td>{{ source.sourceNo }}</td>
              <td :class="source.delta >= 0 ? 'delta-up' : 'delta-down'">{{ signedPoints(source.delta) }}</td>
              <td>{{ formatDateTime(source.occurredAt) }}</td>
            </tr>
          </tbody>
        </table>
        <p v-else class="muted">暂无积分变动记录。</p>
      </div>

      <div class="card">
        <h2>可兑换权益</h2>
        <div class="item-grid">
          <div v-for="item in items" :key="item.itemType" class="item-card">
            <div class="item-title">{{ creditItemLabel(item.itemType) }}</div>
            <p class="muted">{{ item.description }}</p>
            <div class="item-footer">
              <span class="cost">{{ item.costPoints }} 积分</span>
              <button
                type="button"
                :disabled="!redeemable(list, item.itemType) || redeeming === item.itemType"
                @click="redeem(item.itemType)"
              >
                {{ redeeming === item.itemType ? '兑换中…' : '兑换' }}
              </button>
            </div>
          </div>
        </div>
        <p class="muted">同一权益生效期内不可重复兑换；费率档位兑换仅作用于生效期内新订单。</p>
      </div>

      <div class="card">
        <h2>兑换记录</h2>
        <table v-if="history.length > 0" class="data-table">
          <thead>
            <tr>
              <th>兑换单号</th>
              <th>权益</th>
              <th>消耗积分</th>
              <th>状态</th>
              <th>生效时间</th>
              <th>到期时间</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="record in history" :key="record.redemptionNo">
              <td>{{ record.redemptionNo }}</td>
              <td>{{ creditItemLabel(record.itemType) }}</td>
              <td>{{ record.costPoints }}</td>
              <td>
                <span class="badge" :class="record.status === 'APPLIED' ? 'badge-approved' : 'badge-muted'">
                  {{ STATUS_LABELS[record.status] ?? record.status }}
                </span>
              </td>
              <td>{{ formatDateTime(record.effectiveFrom) }}</td>
              <td>{{ record.expiresAt ? formatDateTime(record.expiresAt) : '按自然月滚动' }}</td>
            </tr>
          </tbody>
        </table>
        <p v-else class="muted">暂无兑换记录。</p>
      </div>
    </template>

    <p><RouterLink to="/teacher">返回教师端首页</RouterLink></p>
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
.notice {
  margin: 8px 0 0;
  color: #0f8a3d;
}
.item-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 12px;
}
.item-card {
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  padding: 12px;
}
.item-title {
  font-weight: 600;
}
.item-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.cost {
  color: #165dff;
  font-weight: 600;
}
.item-footer button {
  padding: 4px 14px;
  border: 1px solid #165dff;
  background: #165dff;
  color: #fff;
  border-radius: 4px;
  cursor: pointer;
}
.item-footer button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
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
}
.data-table th {
  color: #86909c;
  font-weight: 500;
  white-space: nowrap;
}
.delta-up {
  color: #0f8a3d;
}
.delta-down {
  color: #cb2634;
}
.badge {
  display: inline-block;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 13px;
}
.badge-approved {
  background: #e8f7ec;
  color: #0f8a3d;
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
