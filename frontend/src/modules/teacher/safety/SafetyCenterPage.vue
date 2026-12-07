<script setup lang="ts">
import { ref } from 'vue'
import { RouterLink } from 'vue-router'
import { ApiError } from '../../../shared/api/http'
import {
  checkinLesson,
  ensureTeacherToken,
  setTripShare,
  triggerSos,
  type CheckinResult,
  type SosRecord
} from '../../../shared/api/teacherApi'
import { SOS_CONFIRM_PROMPT, canTriggerSos, toggleSosConfirm, type SosConfirmState } from './sos'

const lessonNo = ref('')
const firstVisit = ref(true)
const tripShared = ref(false)
const latitude = ref(39.9042)
const longitude = ref(116.4074)
const checkin = ref<CheckinResult | null>(null)
const sos = ref<SosRecord | null>(null)
const sosState = ref<SosConfirmState>('IDLE')
const message = ref('')
const busy = ref(false)

function formatDateTime(value: string | undefined): string {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

async function toggleTripShare(): Promise<void> {
  message.value = ''
  if (!lessonNo.value.trim()) {
    message.value = '请先填写课次编号'
    return
  }
  busy.value = true
  try {
    await ensureTeacherToken()
    const result = await setTripShare(lessonNo.value.trim(), !tripShared.value)
    tripShared.value = result.tripShared
    message.value = result.tripShared ? '行程共享已开启，家长端可查看预计到达时间' : '行程共享已关闭'
  } catch (err) {
    message.value = err instanceof ApiError ? err.message : '行程共享操作失败'
  } finally {
    busy.value = false
  }
}

async function submitCheckin(): Promise<void> {
  message.value = ''
  if (!lessonNo.value.trim()) {
    message.value = '请先填写课次编号'
    return
  }
  busy.value = true
  try {
    await ensureTeacherToken()
    checkin.value = await checkinLesson(lessonNo.value.trim(), {
      latitude: latitude.value,
      longitude: longitude.value,
      firstVisit: firstVisit.value
    })
    message.value = '打卡成功'
  } catch (err) {
    message.value = err instanceof ApiError ? err.message : '打卡失败'
  } finally {
    busy.value = false
  }
}

async function pressSos(): Promise<void> {
  if (!canTriggerSos(sosState.value)) {
    sosState.value = toggleSosConfirm(sosState.value)
    return
  }
  sosState.value = 'IDLE'
  message.value = ''
  if (!lessonNo.value.trim()) {
    message.value = '请先填写课次编号'
    return
  }
  busy.value = true
  try {
    await ensureTeacherToken()
    sos.value = await triggerSos({
      lessonNo: lessonNo.value.trim(),
      latitude: latitude.value,
      longitude: longitude.value
    })
    message.value = '求助已触发，已同步家长与平台运营'
  } catch (err) {
    message.value = err instanceof ApiError ? err.message : '求助触发失败'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section>
    <h1>安全中心</h1>
    <p class="muted">打卡需在授课半径内；首访必须开启行程共享。紧急情况可一键求助，家长与运营会同时收到通知。</p>

    <div class="card">
      <label class="field">
        课次编号
        <input v-model="lessonNo" placeholder="如 L2026000001" />
      </label>
      <div class="field">
        <label>
          纬度
          <input v-model.number="latitude" type="number" step="0.0001" />
        </label>
        <label>
          经度
          <input v-model.number="longitude" type="number" step="0.0001" />
        </label>
      </div>

      <label class="checkbox-field">
        <input v-model="tripShared" type="checkbox" :disabled="busy" @change="toggleTripShare" />
        开启行程共享（家长端可见预计到达时间）
      </label>

      <label class="checkbox-field">
        <input v-model="firstVisit" type="checkbox" />
        本次为首访（首访必须已开启行程共享）
      </label>

      <div class="actions">
        <button type="button" :disabled="busy" @click="submitCheckin">到课打卡</button>
        <button type="button" class="sos" :disabled="busy" @click="pressSos">
          {{ sosState === 'CONFIRMING' ? '确认求助' : '一键求助' }}
        </button>
      </div>
      <p v-if="sosState === 'CONFIRMING'" class="confirm-hint">{{ SOS_CONFIRM_PROMPT }}</p>
      <p v-if="message" class="muted">{{ message }}</p>
    </div>

    <div v-if="checkin" class="card">
      <h2>打卡结果</h2>
      <p>打卡时间：{{ formatDateTime(checkin.checkinAt) }}</p>
      <p>距离授课点：{{ checkin.distanceMeters }} 米（{{ checkin.withinRadius ? '在半径内' : '超出半径' }}）</p>
    </div>

    <div v-if="sos" class="card">
      <h2>求助记录</h2>
      <p>求助单号：{{ sos.sosNo }}</p>
      <p>触发时间：{{ formatDateTime(sos.triggeredAt) }}</p>
      <p>
        通知家长：{{ sos.notifiedGuardian ? '已通知' : '未通知' }} ·
        通知运营：{{ sos.notifiedOps ? '已通知' : '未通知' }}
      </p>
    </div>

    <p><RouterLink to="/teacher">返回教师端首页</RouterLink></p>
  </section>
</template>

<style scoped>
.card {
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  padding: 16px;
  max-width: 720px;
  margin-bottom: 16px;
}
.card h2 {
  margin-top: 0;
}
.field,
.checkbox-field {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}
.field input {
  margin-left: 8px;
  padding: 4px 8px;
  width: 160px;
}
.actions {
  display: flex;
  gap: 12px;
  margin-top: 8px;
}
.actions button {
  padding: 6px 18px;
  border: 1px solid #165dff;
  background: #165dff;
  color: #fff;
  border-radius: 4px;
  cursor: pointer;
}
.actions button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.actions button.sos {
  background: #cb2634;
  border-color: #cb2634;
}
.confirm-hint {
  color: #cb2634;
  margin: 8px 0 0;
}
.muted {
  color: #86909c;
}
</style>
