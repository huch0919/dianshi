/**
 * 需求建档 / 改档页（T030）：字段与契约 DemandCreate 完全一致。
 *
 * - studentNo 是学生昵称（不采集真实姓名）；
 * - 学科选项逐条对齐 Web 端 DemandFormPage.vue 的 SUBJECT_OPTIONS（含学科与非学科），
 *   全科目可选，小程序侧不新增任何拦截或黑名单（FR-120）；
 * - 未成年人授权由服务端按 gradeBand 判定；前端提供勾选入口，缺失/未确认时服务端返回 42200；
 * - 改档携带 demandNo 时调用 PUT /v1/demands/{demandNo}，生成新版本，旧版本保留。
 */
import { useEffect, useState } from 'react'
import { Button, Input, Picker, Text, Textarea, View } from '@tarojs/components'
import Taro from '@tarojs/taro'
import {
  createDemand,
  updateDemand,
  type ConsentStatus,
  type Demand,
  type DemandCreate,
  type DemandMode,
  type GradeBand,
} from '../../api/client'
import { ApiError, ErrorCode } from '../../core/http'
import { invalidatePrefix } from '../../core/cache'
import { getSubjectVisibility } from '../../api/visibility'
import { buildPageUrl, openPage, readPageParams, requireSession } from '../../core/page'
import { newIdempotencyKey } from '../../core/uuid'
import TimeSlotPicker, { type TimeSlotValue } from '../../components/TimeSlotPicker'
import {
  cardStyle,
  cardTitleStyle,
  chipActiveStyle,
  chipStyle,
  errorBannerStyle,
  fieldStyle,
  ghostButtonStyle,
  inputStyle,
  labelStyle,
  mutedStyle,
  pageStyle,
  pageTitleStyle,
  successBannerStyle,
  textareaStyle,
  textStyle,
  warnBannerStyle,
} from '../../components/ui'

/** 监护人授权政策版本（与 Web 端保持一致，真实场景由平台下发） */
const POLICY_VERSION = 'POLICY-GUARDIAN-2026.11'

const GRADE_OPTIONS: { value: GradeBand; label: string }[] = [
  { value: 'PRIMARY', label: '小学' },
  { value: 'JUNIOR', label: '初中' },
  { value: 'SENIOR', label: '高中' },
  { value: 'ADULT', label: '成人' },
]

/** 与 frontend/src/modules/parent/demand/DemandFormPage.vue 的 SUBJECT_OPTIONS 逐条一致 */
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
  { value: 'CODING', label: '编程' },
]

const PERSONALITY_OPTIONS = ['耐心', '严格', '活泼', '启发式', '游戏化', '鼓励型']

const MODE_OPTIONS: { value: DemandMode; label: string }[] = [
  { value: 'ONLINE', label: '线上' },
  { value: 'OFFLINE', label: '线下' },
  { value: 'EITHER', label: '线上或线下' },
]

const CONSENT_STATUS_LABELS: Record<ConsentStatus, string> = {
  GRANTED: '监护人已授权',
  REVOKED: '授权已撤销',
  EXPIRED: '授权已过期',
  NOT_REQUIRED: '无需监护人授权',
}

/** 参数是否合法学段 */
function isGradeBand(value: string | undefined): value is GradeBand {
  return value === 'PRIMARY' || value === 'JUNIOR' || value === 'SENIOR' || value === 'ADULT'
}

/** 参数是否合法授课模式 */
function isDemandMode(value: string | undefined): value is DemandMode {
  return value === 'ONLINE' || value === 'OFFLINE' || value === 'EITHER'
}

/** 元字符串转分（空值返回 NaN，交由校验拦截） */
function yuanToFen(input: string): number {
  return Math.round(Number.parseFloat(input) * 100)
}

/** 切换多选数组中的某一项 */
function toggle(list: string[], value: string): string[] {
  return list.indexOf(value) >= 0 ? list.filter((item) => item !== value) : [...list, value]
}

export default function DemandFormPage() {
  const [params] = useState(() => readPageParams())
  const demandNo = params.demandNo ?? ''
  const isEdit = demandNo.length > 0

  const [studentNo, setStudentNo] = useState(params.studentNo ?? '')
  const [gradeBand, setGradeBand] = useState<GradeBand | ''>(
    isGradeBand(params.gradeBand) ? params.gradeBand : ''
  )
  const [weakSubjects, setWeakSubjects] = useState<string[]>(
    params.weakSubjects ? params.weakSubjects.split(',').filter((item) => item.length > 0) : []
  )
  const [personalityTags, setPersonalityTags] = useState<string[]>([])
  const [learningGoal, setLearningGoal] = useState('')
  const [budgetMinYuan, setBudgetMinYuan] = useState('')
  const [budgetMaxYuan, setBudgetMaxYuan] = useState('')
  const [timeSlots, setTimeSlots] = useState<TimeSlotValue[]>([
    { dayOfWeek: 6, startTime: '09:00', endTime: '11:00' },
  ])
  const [mode, setMode] = useState<DemandMode>(isDemandMode(params.mode) ? params.mode : 'EITHER')
  const [locationHint, setLocationHint] = useState('')
  const [consentConfirmed, setConsentConfirmed] = useState(false)

  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState('')
  const [result, setResult] = useState<Demand | null>(null)
  const [idemKey, setIdemKey] = useState(() => newIdempotencyKey())
  const [authed, setAuthed] = useState(true)
  /** T074 兜底开关：运营按学段隐藏的科目码；已选中的科目仍保留展示，便于用户取消 */
  const [hiddenSubjects, setHiddenSubjects] = useState<string[]>([])

  useEffect(() => {
    setAuthed(requireSession())
  }, [])

  useEffect(() => {
    let alive = true
    void (async () => {
      try {
        const view = await getSubjectVisibility({ gradeBand: gradeBand || undefined })
        if (alive) {
          setHiddenSubjects(Array.isArray(view?.hiddenSubjects) ? view.hiddenSubjects : [])
        }
      } catch {
        // 兜底开关不可用不得影响建档：保持全量科目
        if (alive) {
          setHiddenSubjects([])
        }
      }
    })()
    return () => {
      alive = false
    }
  }, [gradeBand])

  const gradeIndex = GRADE_OPTIONS.findIndex((option) => option.value === gradeBand)
  const modeLabel = MODE_OPTIONS.find((option) => option.value === mode)?.label ?? mode
  const isMinor = gradeBand === 'PRIMARY' || gradeBand === 'JUNIOR'

  /** 前端只做字段完整性校验，不做科目过滤或业务拦截 */
  function validate(): string {
    if (!studentNo.trim()) return '请填写学生昵称'
    if (!gradeBand) return '请选择学段'
    if (weakSubjects.length === 0) return '请至少选择一门薄弱科目'
    if (!learningGoal.trim()) return '请填写学习目标'
    const min = yuanToFen(budgetMinYuan)
    const max = yuanToFen(budgetMaxYuan)
    if (!Number.isFinite(min) || !Number.isFinite(max) || min < 0 || max < min) {
      return '请填写有效的预算区间（下限不高于上限，单位元）'
    }
    if (timeSlots.length === 0) return '请至少填写一行可上课时段'
    for (let i = 0; i < timeSlots.length; i += 1) {
      const slot = timeSlots[i]
      if (!slot.startTime || !slot.endTime || slot.startTime >= slot.endTime) {
        return `第 ${i + 1} 行时段起止时间不合法（开始需早于结束）`
      }
    }
    if (mode === 'OFFLINE' && !locationHint.trim()) return '线下授课需填写地点提示'
    return ''
  }

  async function handleSubmit(): Promise<void> {
    setError('')
    const invalid = validate()
    if (invalid) {
      setError(invalid)
      return
    }
    const body: DemandCreate = {
      studentNo: studentNo.trim(),
      gradeBand: gradeBand as GradeBand,
      weakSubjects: [...weakSubjects],
      personalityTags: [...personalityTags],
      learningGoal: learningGoal.trim(),
      budgetMin: yuanToFen(budgetMinYuan),
      budgetMax: yuanToFen(budgetMaxYuan),
      timeSlots: timeSlots.map((slot) => ({
        dayOfWeek: slot.dayOfWeek,
        startTime: slot.startTime,
        endTime: slot.endTime,
      })),
      mode,
      locationHint: mode === 'OFFLINE' ? locationHint.trim() : undefined,
      guardianConsent: isMinor
        ? { confirmed: consentConfirmed, policyVersion: POLICY_VERSION, channel: 'APP' }
        : undefined,
    }
    setSubmitting(true)
    try {
      const saved = isEdit
        ? await updateDemand(demandNo, body, idemKey)
        : await createDemand(body, idemKey)
      setResult(saved)
      // T077：建档/改档成功后失效首屏档案缓存，避免首页展示旧版本
      invalidatePrefix('demands:')
      Taro.showToast({ title: isEdit ? '已生成新版本' : '建档成功', icon: 'success' }).catch(() => undefined)
    } catch (err) {
      // 网络失败复用同一幂等键重试；业务失败后下次提交使用新键，避免参数不一致的幂等冲突
      if (!(err instanceof ApiError && err.retryable)) {
        setIdemKey(newIdempotencyKey())
      }
      if (err instanceof ApiError && err.code === ErrorCode.MINOR_CONSENT_REQUIRED) {
        setError('未成年人档案需监护人授权确认后才能提交（42200），请勾选授权后重试。')
      } else {
        setError(err instanceof Error ? err.message : '提交失败，请稍后重试')
      }
    } finally {
      setSubmitting(false)
    }
  }

  /** 提交成功后重新填写（新建另一份档案） */
  function resetForm(): void {
    setResult(null)
    setError('')
    setStudentNo('')
    setGradeBand('')
    setWeakSubjects([])
    setPersonalityTags([])
    setLearningGoal('')
    setBudgetMinYuan('')
    setBudgetMaxYuan('')
    setTimeSlots([{ dayOfWeek: 6, startTime: '09:00', endTime: '11:00' }])
    setMode('EITHER')
    setLocationHint('')
    setConsentConfirmed(false)
    setIdemKey(newIdempotencyKey())
  }

  if (!authed) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>{isEdit ? '修改档案' : '需求建档'}</Text>
        <Text style={mutedStyle}>正在跳转登录…</Text>
      </View>
    )
  }

  if (result) {
    const consentStatus: ConsentStatus = result.consentStatus ?? 'NOT_REQUIRED'
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>{isEdit ? '档案已更新' : '建档成功'}</Text>
        <View style={cardStyle}>
          <View style={successBannerStyle}>
            <Text>{isEdit ? '已生成新版本，旧版本保留用于追溯。' : '孩子需求档案已创建，可以发起匹配了。'}</Text>
          </View>
          <Text style={textStyle}>档案编号：{result.demandNo ?? demandNo ?? '-'}</Text>
          <Text style={textStyle}>当前版本：v{result.version ?? '-'}</Text>
          <Text style={textStyle}>学段：{GRADE_OPTIONS.find((item) => item.value === result.gradeBand)?.label ?? result.gradeBand}</Text>
          <Text style={textStyle}>学生昵称：{result.studentNo}</Text>
          <Text style={textStyle}>授权状态：{CONSENT_STATUS_LABELS[consentStatus]}</Text>
          {result.minorFlag ? <Text style={mutedStyle}>未成年人档案：敏感字段已按平台规则脱敏。</Text> : null}
          {result.consentRef ? <Text style={mutedStyle}>授权记录号：{result.consentRef}</Text> : null}
          {result.maskedFields && result.maskedFields.length > 0 ? (
            <Text style={mutedStyle}>已脱敏字段：{result.maskedFields.join('、')}</Text>
          ) : null}
          <View style={{ marginTop: '28rpx' }}>
            <Button
              type='primary'
              size='mini'
              style={{ marginRight: '20rpx' }}
              onClick={() =>
                openPage(buildPageUrl('/pages/parent/matching', { demandNo: result.demandNo ?? demandNo }))
              }
            >
              发起匹配
            </Button>
            <Button
              size='mini'
              style={{ ...ghostButtonStyle, marginRight: '20rpx' }}
              onClick={() => openPage('/pages/parent/students')}
            >
              我的孩子
            </Button>
            <Button size='mini' style={ghostButtonStyle} onClick={resetForm}>
              再建一份
            </Button>
          </View>
        </View>
      </View>
    )
  }

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>{isEdit ? '修改档案' : '需求建档'}</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        {isEdit
          ? `将修改档案 ${demandNo}：提交后生成新版本，旧版本保留。请补全学习目标、预算与时段。`
          : '请按孩子实际情况填写，信息仅用于匹配与履约。'}
      </Text>

      {error ? (
        <View style={errorBannerStyle}>
          <Text>{error}</Text>
        </View>
      ) : null}

      <View style={cardStyle}>
        <Text style={cardTitleStyle}>学生信息</Text>

        <View style={fieldStyle}>
          <Text style={labelStyle}>学生昵称（不填真实姓名）</Text>
          <Input
            style={inputStyle}
            value={studentNo}
            maxlength={20}
            placeholder='如：小点'
            onInput={(event) => setStudentNo(event.detail.value)}
          />
        </View>

        <View style={fieldStyle}>
          <Text style={labelStyle}>学段</Text>
          <Picker
            mode='selector'
            range={GRADE_OPTIONS.map((option) => option.label)}
            value={gradeIndex >= 0 ? gradeIndex : 0}
            onChange={(event) => setGradeBand(GRADE_OPTIONS[Number(event.detail.value)].value)}
          >
            <View style={inputStyle}>
              <Text>{gradeIndex >= 0 ? GRADE_OPTIONS[gradeIndex].label : '请选择学段'}</Text>
            </View>
          </Picker>
        </View>

        <View style={fieldStyle}>
          <Text style={labelStyle}>薄弱科目（可多选，学科与非学科均可）</Text>
          <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap' }}>
            {SUBJECT_OPTIONS.filter(
              (option) => !hiddenSubjects.includes(option.value) || weakSubjects.includes(option.value)
            ).map((option) => (
              <View
                key={option.value}
                style={weakSubjects.indexOf(option.value) >= 0 ? chipActiveStyle : chipStyle}
                onClick={() => setWeakSubjects(toggle(weakSubjects, option.value))}
              >
                <Text>{option.label}</Text>
              </View>
            ))}
          </View>
        </View>

        <View style={fieldStyle}>
          <Text style={labelStyle}>性格标签（可多选，用于风格相容推荐）</Text>
          <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap' }}>
            {PERSONALITY_OPTIONS.map((tag) => (
              <View
                key={tag}
                style={personalityTags.indexOf(tag) >= 0 ? chipActiveStyle : chipStyle}
                onClick={() => setPersonalityTags(toggle(personalityTags, tag))}
              >
                <Text>{tag}</Text>
              </View>
            ))}
          </View>
        </View>

        <View style={fieldStyle}>
          <Text style={labelStyle}>学习目标</Text>
          <Textarea
            style={textareaStyle}
            value={learningGoal}
            maxlength={200}
            placeholder='如：半年内数学稳定到班级前 10，补齐函数与几何薄弱点'
            onInput={(event) => setLearningGoal(event.detail.value)}
          />
        </View>
      </View>

      <View style={cardStyle}>
        <Text style={cardTitleStyle}>预算与时段</Text>
        <View style={{ display: 'flex', flexDirection: 'row' }}>
          <View style={{ ...fieldStyle, flex: 1, marginRight: '20rpx' }}>
            <Text style={labelStyle}>单课时预算下限（元）</Text>
            <Input
              style={inputStyle}
              type='digit'
              value={budgetMinYuan}
              placeholder='如 150'
              onInput={(event) => setBudgetMinYuan(event.detail.value)}
            />
          </View>
          <View style={{ ...fieldStyle, flex: 1 }}>
            <Text style={labelStyle}>单课时预算上限（元）</Text>
            <Input
              style={inputStyle}
              type='digit'
              value={budgetMaxYuan}
              placeholder='如 300'
              onInput={(event) => setBudgetMaxYuan(event.detail.value)}
            />
          </View>
        </View>

        <View style={fieldStyle}>
          <Text style={labelStyle}>可上课时段（星期 + 起止时间）</Text>
          <TimeSlotPicker value={timeSlots} onChange={setTimeSlots} />
        </View>

        <View style={fieldStyle}>
          <Text style={labelStyle}>授课模式</Text>
          <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap' }}>
            {MODE_OPTIONS.map((option) => (
              <View
                key={option.value}
                style={mode === option.value ? chipActiveStyle : chipStyle}
                onClick={() => setMode(option.value)}
              >
                <Text>{option.label}</Text>
              </View>
            ))}
          </View>
          <Text style={mutedStyle}>当前选择：{modeLabel}</Text>
        </View>

        {mode === 'OFFLINE' ? (
          <View style={fieldStyle}>
            <Text style={labelStyle}>地点提示（线下授课必填，真实地址不落业务库）</Text>
            <Input
              style={inputStyle}
              value={locationHint}
              maxlength={60}
              placeholder='如：海淀区中关村附近，地铁 4 号线沿线'
              onInput={(event) => setLocationHint(event.detail.value)}
            />
          </View>
        ) : null}
      </View>

      {isMinor ? (
        <View style={{ ...cardStyle, border: '1rpx solid #f0a020', backgroundColor: '#fff7e8' }}>
          <Text style={cardTitleStyle}>监护人授权</Text>
          <Text style={mutedStyle}>
            学段为小学/初中时视为未成年人，需监护人单独授权后方可建档与匹配。授权政策版本：{POLICY_VERSION}
          </Text>
          <View
            style={{
              display: 'flex',
              flexDirection: 'row',
              alignItems: 'flex-start',
              marginTop: '20rpx',
              marginBottom: '16rpx',
            }}
            onClick={() => setConsentConfirmed(!consentConfirmed)}
          >
            <View
              style={{
                width: '32rpx',
                height: '32rpx',
                marginRight: '16rpx',
                borderRadius: '6rpx',
                border: '1rpx solid #f0a020',
                backgroundColor: consentConfirmed ? '#f0a020' : '#ffffff',
              }}
            />
            <Text style={{ ...textStyle, flex: 1 }}>
              我已阅读并同意《监护人授权政策》，确认为本学员建档并使用匹配服务
            </Text>
          </View>
          {!consentConfirmed ? (
            <View style={warnBannerStyle}>
              <Text>未勾选授权时提交，服务端会返回 42200 并拒绝建档。</Text>
            </View>
          ) : null}
        </View>
      ) : null}

      <Button type='primary' disabled={submitting} onClick={handleSubmit}>
        {submitting ? '提交中…' : isEdit ? '保存并生成新版本' : '提交建档'}
      </Button>
      <Text style={{ ...mutedStyle, marginTop: '16rpx' }}>
        提交遇到网络失败可重试，不会重复建档（幂等键由客户端携带）。
      </Text>
    </View>
  )
}
