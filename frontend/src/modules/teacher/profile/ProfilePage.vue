<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { ApiError } from '../../../shared/api/http'
import {
  ensureTeacherToken,
  getProfile,
  updateProfile,
  type TeacherProfile,
  type TeacherProfileUpdate
} from '../../../shared/api/teacherApi'

const PROFILE_GUARD_MESSAGE = '审核未通过或资质已过期，禁止修改对外可见信息'

const VERIFY_STATUS_META: Record<
  NonNullable<TeacherProfile['verifyStatus']>,
  { label: string; badgeClass: string }
> = {
  PENDING: { label: '审核中', badgeClass: 'badge badge-pending' },
  APPROVED: { label: '已认证', badgeClass: 'badge badge-approved' },
  REJECTED: { label: '未通过', badgeClass: 'badge badge-rejected' },
  EXPIRED: { label: '资质已过期', badgeClass: 'badge badge-expired' }
}

const ACCOUNT_STATUS_META: Record<
  NonNullable<TeacherProfile['status']>,
  string
> = {
  ACTIVE: '正常',
  DOWNWEIGHT: '降权中',
  FROZEN: '已冻结',
  REMOVED: '已下架'
}

const DAY_OPTIONS = [1, 2, 3, 4, 5, 6, 7].map((day) => ({
  value: day,
  label: `周${'一二三四五六日'[day - 1]}`
}))

interface AvailabilityRow {
  dayOfWeek: number
  startTime: string
  endTime: string
}

const profile = ref<TeacherProfile | null>(null)
const loading = ref(false)
const saving = ref(false)
const pageError = ref('')
const saveError = ref('')
const saveSuccess = ref('')
/** 教师账号尚未完成入驻（无 teacher 档案）：展示引导而非原始 404 */
const notOnboarded = ref(false)

const edit = reactive({
  styleTagsInput: '',
  availability: [] as AvailabilityRow[],
  unitPriceYuan: '',
  onlineEnabled: false,
  radiusMeters: ''
})

const styleTagsList = computed(() => profile.value?.styleTags ?? [])

/** 分 → 元 展示 */
function fenToYuan(fen: number | null | undefined): string {
  if (typeof fen !== 'number' || !Number.isFinite(fen)) return '-'
  return (fen / 100).toFixed(2)
}

function formatDate(value: string | undefined): string {
  return value ? value.slice(0, 10) : '-'
}

function syncEdit(p: TeacherProfile, keepAvailability = false): void {
  edit.styleTagsInput = (p.styleTags ?? []).join(', ')
  edit.unitPriceYuan = typeof p.unitPrice === 'number' ? (p.unitPrice / 100).toFixed(2) : ''
  edit.onlineEnabled = Boolean(p.onlineEnabled)
  edit.radiusMeters = p.radiusMeters === null || p.radiusMeters === undefined ? '' : String(p.radiusMeters)
  if (!keepAvailability) {
    // 契约的 TeacherProfile 返回体不含 availability，仅以本地编辑行维护
    edit.availability = []
  }
}

function addAvailability(): void {
  edit.availability.push({ dayOfWeek: 1, startTime: '18:00', endTime: '20:00' })
}

function removeAvailability(index: number): void {
  edit.availability.splice(index, 1)
}

async function handleSave(): Promise<void> {
  saveError.value = ''
  saveSuccess.value = ''

  const styleTags = edit.styleTagsInput
    .split(/[,，]/)
    .map((tag) => tag.trim())
    .filter(Boolean)
  const yuan = Number.parseFloat(edit.unitPriceYuan)
  if (!Number.isFinite(yuan) || yuan < 0) {
    saveError.value = '请输入有效的单价（元/课时）'
    return
  }
  let radiusMeters: number | null = null
  if (edit.radiusMeters !== '') {
    const radius = Number(edit.radiusMeters)
    if (!Number.isFinite(radius) || radius < 0) {
      saveError.value = '请输入有效的授课半径（米）'
      return
    }
    radiusMeters = Math.round(radius)
  }

  const body: TeacherProfileUpdate = {
    styleTags,
    availability: edit.availability.map((row) => ({
      dayOfWeek: row.dayOfWeek,
      startTime: row.startTime,
      endTime: row.endTime
    })),
    unitPrice: Math.round(yuan * 100),
    onlineEnabled: edit.onlineEnabled,
    radiusMeters
  }

  saving.value = true
  try {
    const updated = await updateProfile(body)
    profile.value = updated
    // 返回体不含 availability，保留本地编辑行
    syncEdit(updated, true)
    saveSuccess.value = '已保存'
  } catch (err) {
    if (err instanceof ApiError && (err.code === 40900 || err.status === 409)) {
      saveError.value = PROFILE_GUARD_MESSAGE
    } else {
      saveError.value = err instanceof Error ? err.message : '保存失败，请稍后重试'
    }
  } finally {
    saving.value = false
  }
}

onMounted(async () => {
  loading.value = true
  try {
    await ensureTeacherToken()
    const data = await getProfile()
    profile.value = data
    syncEdit(data)
    if (edit.availability.length === 0) {
      addAvailability()
    }
  } catch (err) {
    // 404 表示该教师账号尚未提交入驻申请、无档案，引导去入驻而非抛原始错误
    if (err instanceof ApiError && (err.status === 404 || err.code === 40400)) {
      notOnboarded.value = true
    } else {
      pageError.value = err instanceof Error ? err.message : '档案加载失败，请稍后重试'
    }
  } finally {
    loading.value = false
  }
})
</script>

<template>
  <section>
    <h1>我的教师档案</h1>
    <p v-if="pageError" class="banner banner-error">{{ pageError }}</p>
    <p v-if="loading" class="muted">加载中…</p>

    <!-- 尚未入驻：引导提交入驻申请 -->
    <div v-if="notOnboarded" class="card">
      <h2>尚未完成入驻</h2>
      <p class="muted">当前教师账号还没有档案，请先提交入驻申请，运营审核通过后即可查看和编辑教师档案。</p>
      <p><RouterLink class="link-button" to="/teacher/onboarding">前往入驻申请</RouterLink></p>
    </div>

    <!-- 对外可见信息展示 -->
    <div v-if="profile" class="card">
      <h2>对外展示</h2>
      <dl class="profile-grid">
        <dt>教师姓名</dt>
        <dd>{{ profile.displayName ?? '-' }}</dd>

        <dt>认证状态</dt>
        <dd>
          <span v-if="profile.verifyStatus" :class="VERIFY_STATUS_META[profile.verifyStatus].badgeClass">
            {{ VERIFY_STATUS_META[profile.verifyStatus].label }}
          </span>
          <span v-else>-</span>
        </dd>

        <dt>资质有效期至</dt>
        <dd>{{ formatDate(profile.certExpireAt) }}</dd>

        <dt>风格标签</dt>
        <dd>
          <span v-if="styleTagsList.length > 0" class="tags">
            <span v-for="tag in styleTagsList" :key="tag" class="tag">{{ tag }}</span>
          </span>
          <span v-else class="muted">暂无</span>
        </dd>

        <dt>教龄</dt>
        <dd>{{ profile.teachYears ?? '-' }} 年</dd>

        <dt>单价</dt>
        <dd>¥{{ fenToYuan(profile.unitPrice) }} / 课时</dd>

        <dt>在线授课</dt>
        <dd>{{ profile.onlineEnabled ? '开启' : '关闭' }}</dd>

        <dt>授课半径</dt>
        <dd>{{ profile.radiusMeters ?? '-' }} 米</dd>

        <dt>信用积分</dt>
        <dd>{{ profile.creditScore ?? '-' }}</dd>

        <dt>费率档位</dt>
        <dd>{{ profile.feeTier ?? '-' }}</dd>

        <dt>曝光配额</dt>
        <dd>{{ profile.exposureQuota ?? '-' }} 次/周</dd>

        <dt>账号状态</dt>
        <dd>{{ profile.status ? ACCOUNT_STATUS_META[profile.status] : '-' }}</dd>
      </dl>
    </div>

    <!-- 编辑区 -->
    <form v-if="profile" class="card" @submit.prevent="handleSave">
      <h2>编辑可修改信息</h2>
      <label class="field">
        <span>风格标签（逗号分隔）</span>
        <input v-model="edit.styleTagsInput" type="text" placeholder="如：耐心, 启发式, 竞赛辅导" />
      </label>

      <h3>可授课时段</h3>
      <div v-for="(row, index) in edit.availability" :key="index" class="avail-row">
        <select v-model.number="row.dayOfWeek">
          <option v-for="opt in DAY_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
        </select>
        <input v-model="row.startTime" type="time" />
        <span class="muted">至</span>
        <input v-model="row.endTime" type="time" />
        <button type="button" class="ghost" @click="removeAvailability(index)">移除</button>
      </div>
      <button type="button" class="ghost" @click="addAvailability">+ 添加时段</button>

      <label class="field">
        <span>单价（元/课时，存库为分）</span>
        <input v-model="edit.unitPriceYuan" type="number" min="0" step="0.01" placeholder="如：300.00" />
      </label>
      <label class="field checkbox">
        <input v-model="edit.onlineEnabled" type="checkbox" />
        <span>开通在线授课 onlineEnabled</span>
      </label>
      <label class="field">
        <span>授课半径 radiusMeters（米，可空）</span>
        <input v-model="edit.radiusMeters" type="number" min="0" step="100" placeholder="如：8000" />
      </label>

      <p v-if="saveError" class="banner banner-error">{{ saveError }}</p>
      <p v-if="saveSuccess" class="banner banner-ok">{{ saveSuccess }}</p>
      <button type="submit" :disabled="saving">{{ saving ? '保存中…' : '保存修改' }}</button>
    </form>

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
.profile-grid {
  display: grid;
  grid-template-columns: 120px 1fr;
  row-gap: 10px;
  margin: 0;
}
.profile-grid dt {
  color: #86909c;
}
.profile-grid dd {
  margin: 0;
}
.tags {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 6px;
}
.tag {
  background: #eef3ff;
  color: #165dff;
  border-radius: 4px;
  padding: 2px 8px;
  font-size: 13px;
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
.field input[type='text'],
.field input[type='number'] {
  width: 320px;
}
.field.checkbox input {
  margin-right: 6px;
}
.field.checkbox span {
  display: inline;
}
input,
select {
  padding: 6px 8px;
  border: 1px solid #d0d3d9;
  border-radius: 4px;
}
.avail-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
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
.badge-expired {
  background: #f4e8fd;
  color: #722ed1;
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
.banner-ok {
  background: #e8f7ec;
  color: #0f8a3d;
}
.muted {
  color: #86909c;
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
</style>
