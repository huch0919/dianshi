<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { ApiError, USE_MOCK } from '../../../shared/api/http'
import {
  ensureTeacherToken,
  getApplication,
  submitApplication,
  type Application,
  type ApplicationCreate
} from '../../../shared/api/teacherApi'
import {
  mockApproveApplication,
  mockExpireApplication,
  mockRejectApplication,
  mockReset
} from '../../../shared/api/mockTeacherBackend'
import { applicationStatusView } from './status'

const APPLICATION_NO_KEY = 'dianshi.teacher.applicationNo'

type CertificateType = ApplicationCreate['certificates'][number]['type']

const CERT_TYPE_OPTIONS: { value: CertificateType; label: string }[] = [
  { value: 'TEACHER_QUALIFICATION', label: '教师资格证' },
  { value: 'PROFESSIONAL', label: '职称 / 专业证书' },
  { value: 'DEGREE', label: '学历证书' }
]

interface CertificateRow {
  type: CertificateType
  certNo: string
  issuedAt: string
  expireAt: string
}

const form = reactive({
  realNameRef: '',
  education: '',
  teachYears: '',
  certificates: [{ type: 'TEACHER_QUALIFICATION', certNo: '', issuedAt: '', expireAt: '' }] as CertificateRow[]
})

const application = ref<Application | null>(null)
const loading = ref(false)
const submitting = ref(false)
const pageError = ref('')
const submitError = ref('')

const statusView = computed(() =>
  applicationStatusView(application.value?.status, application.value?.rejectReasons ?? [])
)
const showForm = computed(() => application.value === null)

function addCertificate(): void {
  form.certificates.push({ type: 'TEACHER_QUALIFICATION', certNo: '', issuedAt: '', expireAt: '' })
}

function removeCertificate(index: number): void {
  if (form.certificates.length > 1) {
    form.certificates.splice(index, 1)
  }
}

function validateForm(): string {
  if (!form.realNameRef.trim()) return '请填写实名信息引用（realNameRef）'
  if (!form.education.trim()) return '请填写教育背景'
  const years = Number(form.teachYears)
  if (!Number.isFinite(years) || years < 0) return '教龄需为不小于 0 的数字'
  if (form.certificates.length === 0) return '至少填写一条资质'
  for (let i = 0; i < form.certificates.length; i += 1) {
    const cert = form.certificates[i]
    if (!cert.certNo.trim()) return `第 ${i + 1} 条资质缺少证书编号`
    if (!cert.issuedAt) return `第 ${i + 1} 条资质缺少发证日期`
  }
  return ''
}

async function handleSubmit(): Promise<void> {
  submitError.value = ''
  const invalid = validateForm()
  if (invalid) {
    submitError.value = invalid
    return
  }
  const payload: ApplicationCreate = {
    realNameRef: form.realNameRef.trim(),
    certificates: form.certificates.map((cert) => ({
      type: cert.type,
      certNo: cert.certNo.trim(),
      issuedAt: cert.issuedAt,
      expireAt: cert.expireAt ? cert.expireAt : null
    })),
    education: form.education.trim(),
    teachYears: Number(form.teachYears)
  }
  submitting.value = true
  try {
    const created = await submitApplication(payload)
    application.value = created
    if (created.applicationNo) {
      localStorage.setItem(APPLICATION_NO_KEY, created.applicationNo)
    }
  } catch (err) {
    submitError.value = err instanceof Error ? err.message : '提交失败，请稍后重试'
  } finally {
    submitting.value = false
  }
}

/** 「重新提交」：回到表单视图（保留已填内容便于修正），重新提交后回到审核中 */
function startResubmit(): void {
  submitError.value = ''
  application.value = null
}

async function loadApplication(): Promise<void> {
  const saved = localStorage.getItem(APPLICATION_NO_KEY)
  if (!saved) return
  try {
    application.value = await getApplication(saved)
  } catch (err) {
    if (err instanceof ApiError && err.code === 40400) {
      localStorage.removeItem(APPLICATION_NO_KEY)
      application.value = null
    } else {
      throw err
    }
  }
}

async function runDevAction(action: 'approve' | 'reject' | 'expire' | 'reset'): Promise<void> {
  pageError.value = ''
  try {
    if (action === 'approve') mockApproveApplication()
    if (action === 'reject') mockRejectApplication(['教师资格证编号无法核验', '发证日期晚于证书有效期'])
    if (action === 'expire') mockExpireApplication()
    if (action === 'reset') {
      mockReset()
      localStorage.removeItem(APPLICATION_NO_KEY)
      application.value = null
      return
    }
    await loadApplication()
  } catch (err) {
    pageError.value = err instanceof Error ? err.message : '操作失败，请重试'
  }
}

onMounted(async () => {
  loading.value = true
  try {
    await ensureTeacherToken()
    await loadApplication()
  } catch (err) {
    pageError.value = err instanceof Error ? err.message : '初始化失败，请稍后重试'
  } finally {
    loading.value = false
  }
})
</script>

<template>
  <section>
    <h1>教师入驻</h1>
    <p v-if="pageError" class="banner banner-error">{{ pageError }}</p>
    <p v-if="loading" class="muted">加载中…</p>

    <!-- 提交表单（首次进入 / 重新提交） -->
    <form v-if="showForm" class="card" @submit.prevent="handleSubmit">
      <h2>资质材料</h2>
      <label class="field">
        <span>实名信息引用 realNameRef</span>
        <input v-model="form.realNameRef" type="text" placeholder="PII 库实名引用标识" />
      </label>
      <label class="field">
        <span>教育背景 education</span>
        <input v-model="form.education" type="text" placeholder="如：华东师范大学 数学 硕士" />
      </label>
      <label class="field">
        <span>教龄 teachYears（年）</span>
        <input v-model="form.teachYears" type="number" min="0" step="1" placeholder="如：5" />
      </label>

      <h3>资质证书（可添加多条）</h3>
      <div v-for="(cert, index) in form.certificates" :key="index" class="cert-row">
        <select v-model="cert.type">
          <option v-for="opt in CERT_TYPE_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
        </select>
        <input v-model="cert.certNo" type="text" placeholder="证书编号 certNo" />
        <input v-model="cert.issuedAt" type="date" title="发证日期 issuedAt" />
        <input v-model="cert.expireAt" type="date" title="有效期 expireAt（可空）" />
        <button
          type="button"
          :disabled="form.certificates.length <= 1"
          @click="removeCertificate(index)"
        >
          移除
        </button>
      </div>
      <button type="button" class="ghost" @click="addCertificate">+ 添加资质</button>

      <p v-if="submitError" class="banner banner-error">{{ submitError }}</p>
      <button type="submit" :disabled="submitting">{{ submitting ? '提交中…' : '提交入驻申请' }}</button>
    </form>

    <!-- 提交后状态区 -->
    <div v-else class="card status-area">
      <h2>审核进度</h2>
      <p>
        <span :class="statusView.badgeClass">{{ statusView.label }}</span>
        <span v-if="application?.applicationNo" class="muted">　申请编号 {{ application.applicationNo }}</span>
      </p>
      <p class="muted">{{ statusView.hint }}</p>

      <div v-if="statusView.showRejectReasons && statusView.rejectReasons.length > 0">
        <h3>不通过原因</h3>
        <ul class="reasons">
          <li v-for="reason in statusView.rejectReasons" :key="reason">{{ reason }}</li>
        </ul>
      </div>

      <div class="actions">
        <button v-if="statusView.canResubmit" type="button" @click="startResubmit">重新提交</button>
        <RouterLink v-if="statusView.canGoProfile" class="link-button" to="/teacher/profile">
          前往我的档案
        </RouterLink>
        <button type="button" class="ghost" @click="loadApplication">刷新状态</button>
      </div>
    </div>

    <!-- mock 模式 dev 开关：切换审核状态供页面验收演示 -->
    <div v-if="USE_MOCK" class="card dev-panel">
      <h3>Mock 开关（仅 VITE_USE_MOCK=1 时显示）</h3>
      <button type="button" @click="runDevAction('approve')">切到已通过</button>
      <button type="button" @click="runDevAction('reject')">切到驳回（带原因）</button>
      <button type="button" @click="runDevAction('expire')">切到资质过期</button>
      <button type="button" class="ghost" @click="runDevAction('reset')">重置状态机</button>
    </div>

    <p><RouterLink to="/teacher">返回教师端首页</RouterLink></p>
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
select {
  padding: 6px 8px;
  border: 1px solid #d0d3d9;
  border-radius: 4px;
}
.field input {
  width: 320px;
}
.cert-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 8px;
}
.cert-row input {
  flex: 1 1 140px;
}
.cert-row select {
  flex: 0 0 150px;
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
.reasons {
  color: #cb2634;
  padding-left: 20px;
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
.dev-panel button {
  background: #fff;
  color: #4e5969;
  border-color: #d0d3d9;
}
</style>
