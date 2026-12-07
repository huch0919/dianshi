<script setup lang="ts">
import { ref } from 'vue'
import { RouterLink } from 'vue-router'
import { ApiError } from '../../../shared/api/http'
import { ensureGuardianToken, getTripStatus, type TripStatus } from '../../../shared/api/parentApi'

const lessonNo = ref('')
const trip = ref<TripStatus | null>(null)
const message = ref('')
const loading = ref(false)

function formatDateTime(value: string | null): string {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

async function load(): Promise<void> {
  message.value = ''
  trip.value = null
  if (!lessonNo.value.trim()) {
    message.value = '请先填写课次编号'
    return
  }
  loading.value = true
  try {
    await ensureGuardianToken()
    trip.value = await getTripStatus(lessonNo.value.trim())
    if (!trip.value.tripShared) {
      message.value = '教师尚未开启行程共享'
    }
  } catch (err) {
    message.value = err instanceof ApiError ? err.message : '行程信息加载失败'
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <section>
    <h1>安全中心</h1>
    <p class="muted">教师开启行程共享后，可查看其预计到达时间；紧急情况下会收到教师的一键求助通知。</p>

    <div class="card">
      <label class="field">
        课次编号
        <input v-model="lessonNo" placeholder="如 L2026000001" />
      </label>
      <button type="button" :disabled="loading" @click="load">
        {{ loading ? '查询中…' : '查看行程' }}
      </button>
      <p v-if="message" class="muted">{{ message }}</p>
    </div>

    <div v-if="trip" class="card">
      <h2>行程共享</h2>
      <p>
        共享状态：
        <span class="badge" :class="trip.tripShared ? 'badge-on' : 'badge-off'">
          {{ trip.tripShared ? '已开启' : '未开启' }}
        </span>
      </p>
      <p v-if="trip.tripShared" class="eta">预计到达：{{ trip.etaMinutes }} 分钟内</p>
      <p v-if="trip.updatedAt" class="muted">更新时间：{{ formatDateTime(trip.updatedAt) }}</p>
    </div>

    <p><RouterLink to="/parent">返回家长端首页</RouterLink></p>
  </section>
</template>

<style scoped>
.card {
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  padding: 16px;
  max-width: 640px;
  margin-bottom: 16px;
}
.card h2 {
  margin-top: 0;
}
.field {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}
.field input {
  margin-left: 8px;
  padding: 4px 8px;
  width: 180px;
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
  opacity: 0.5;
  cursor: not-allowed;
}
.eta {
  color: #165dff;
  font-weight: 600;
}
.badge {
  display: inline-block;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 13px;
}
.badge-on {
  background: #e8f7ec;
  color: #0f8a3d;
}
.badge-off {
  background: #f2f3f5;
  color: #86909c;
}
.muted {
  color: #86909c;
}
</style>
