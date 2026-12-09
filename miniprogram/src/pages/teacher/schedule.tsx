/**
 * 教师可约时段与报价维护（T049 / FR-111、US2-AC2）。
 *
 * 保存走 `PUT /v1/teacher/profile`（后端 ProfileUpdateCommand：
 * availability/styleTags/unitPrice/onlineEnabled/radiusM），无独立 availability 端点；
 * 时段冲突、单价与半径的合法性一律以服务端返回为准，客户端只做空值与格式提示。
 */
import { useCallback, useEffect, useRef, useState } from 'react'
import { Button, Input, Switch, Text, View } from '@tarojs/components'
import { getTeacherProfile, updateTeacherProfile, type TeacherProfile } from '../../api/client'
import { ApiError } from '../../core/http'
import { openPage, requireSession } from '../../core/page'
import { newIdempotencyKey } from '../../core/uuid'
import EmptyState from '../../components/EmptyState'
import ErrorState from '../../components/ErrorState'
import TimeSlotPicker, { type TimeSlotValue } from '../../components/TimeSlotPicker'
import {
  cardStyle,
  cardTitleStyle,
  errorBannerStyle,
  fieldStyle,
  ghostButtonStyle,
  inputStyle,
  labelStyle,
  mutedStyle,
  pageStyle,
  pageTitleStyle,
  successBannerStyle,
  textStyle,
  warnBannerStyle,
} from '../../components/ui'

/** 服务端契约要求至少一条可约时段时才能被检索到；此处默认给一条便于编辑 */
const DEFAULT_SLOTS: TimeSlotValue[] = [{ dayOfWeek: 6, startTime: '09:00', endTime: '11:00' }]

function fenToYuan(fen: number | null | undefined): string {
  if (typeof fen !== 'number' || !Number.isFinite(fen)) return ''
  return (fen / 100).toFixed(2)
}

export default function TeacherSchedulePage() {
  const [loading, setLoading] = useState(true)
  const [pageError, setPageError] = useState('')
  const [notOnboarded, setNotOnboarded] = useState(false)
  const [profile, setProfile] = useState<TeacherProfile | null>(null)

  const [slots, setSlots] = useState<TimeSlotValue[]>(DEFAULT_SLOTS)
  const [styleTagsText, setStyleTagsText] = useState('')
  const [unitPriceYuan, setUnitPriceYuan] = useState('')
  const [onlineEnabled, setOnlineEnabled] = useState(false)
  const [radiusM, setRadiusM] = useState('')

  const [saving, setSaving] = useState(false)
  const [saveError, setSaveError] = useState('')
  const [saveSuccess, setSaveSuccess] = useState('')
  const saveKeyRef = useRef(newIdempotencyKey())

  const load = useCallback(async () => {
    setLoading(true)
    setPageError('')
    try {
      const data = await getTeacherProfile({ silent: true })
      setNotOnboarded(false)
      setProfile(data)
      setStyleTagsText((data.styleTags ?? []).join('，'))
      setUnitPriceYuan(fenToYuan(data.unitPrice))
      setOnlineEnabled(Boolean(data.onlineEnabled))
      setRadiusM(data.radiusMeters === null || data.radiusMeters === undefined ? '' : String(data.radiusMeters))
      // 契约的教师档案返回体不含 availability，只能从本地编辑行维护
      setSlots(DEFAULT_SLOTS)
    } catch (err) {
      if (err instanceof ApiError && (err.status === 404 || err.code === 40400)) {
        setNotOnboarded(true)
        setProfile(null)
      } else {
        setPageError(err instanceof Error ? err.message : '档案加载失败，请稍后重试')
      }
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    if (!requireSession()) return
    void load()
  }, [load])

  async function onSave(): Promise<void> {
    setSaveError('')
    setSaveSuccess('')
    const styleTags = styleTagsText
      .split(/[,，]/)
      .map((tag) => tag.trim())
      .filter(Boolean)
    const yuan = Number.parseFloat(unitPriceYuan)
    if (!Number.isFinite(yuan) || yuan < 0) {
      setSaveError('请输入有效的单价（元/课时）')
      return
    }
    for (const slot of slots) {
      if (!slot.startTime || !slot.endTime || slot.startTime >= slot.endTime) {
        setSaveError('可约时段的开始时间必须早于结束时间')
        return
      }
    }
    let radius: number | null = null
    if (radiusM !== '') {
      const parsed = Number(radiusM)
      if (!Number.isFinite(parsed) || parsed < 0) {
        setSaveError('请输入有效的授课半径（米）')
        return
      }
      radius = Math.round(parsed)
    }

    setSaving(true)
    try {
      const updated = await updateTeacherProfile(
        {
          styleTags,
          availability: slots.map((slot) => ({
            dayOfWeek: slot.dayOfWeek,
            startTime: slot.startTime,
            endTime: slot.endTime,
          })),
          unitPrice: Math.round(yuan * 100),
          onlineEnabled,
          radiusM: radius,
        },
        saveKeyRef.current
      )
      saveKeyRef.current = newIdempotencyKey()
      setProfile(updated)
      setSaveSuccess('已保存，新的可约时段、报价与授课方式已提交平台。')
    } catch (err) {
      if (!(err instanceof ApiError && err.retryable)) {
        saveKeyRef.current = newIdempotencyKey()
      }
      setSaveError(err instanceof Error ? err.message : '保存失败，请稍后重试')
    } finally {
      setSaving(false)
    }
  }

  if (loading) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>可约时段</Text>
        <View style={cardStyle}>
          <Text style={textStyle}>正在加载教师档案…</Text>
        </View>
      </View>
    )
  }

  if (notOnboarded) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>可约时段</Text>
        <EmptyState
          title='尚未完成入驻'
          description='提交资质并通过审核后才能维护可约时段与报价。'
          actionText='去完成入驻'
          onAction={() => openPage('/pages/teacher/onboarding')}
        />
      </View>
    )
  }

  if (pageError) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>可约时段</Text>
        <ErrorState title='档案加载失败' description={pageError} actionText='重试' onAction={load} />
        <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/teacher/home')}>
          返回工作台
        </Button>
      </View>
    )
  }

  const approved = profile?.verifyStatus === 'APPROVED'

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>可约时段与报价</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        保存后立即用于家长匹配与下单时的时段校验；冲突与价格合法性以服务端返回为准。
      </Text>

      {profile ? (
        <View style={cardStyle}>
          <Text style={cardTitleStyle}>当前档案</Text>
          <Text style={textStyle}>教师：{profile.displayName ?? '-'}</Text>
          <Text style={textStyle}>审核状态：{profile.verifyStatus ?? '-'}</Text>
          <Text style={mutedStyle}>档案返回体不含可约时段明细，下方时段以本次编辑内容为准。</Text>
        </View>
      ) : null}

      {!approved ? (
        <View style={warnBannerStyle}>
          <Text>审核未通过或资质已过期时，服务端会拒绝修改对外可见信息；请先完成审核。</Text>
        </View>
      ) : null}

      <View style={cardStyle}>
        <Text style={cardTitleStyle}>可约时段</Text>
        <TimeSlotPicker value={slots} onChange={setSlots} max={7} />
      </View>

      <View style={cardStyle}>
        <Text style={cardTitleStyle}>报价与授课方式</Text>
        <View style={fieldStyle}>
          <Text style={labelStyle}>课时单价（元/课时）</Text>
          <Input
            style={inputStyle}
            type='digit'
            value={unitPriceYuan}
            placeholder='如：150.00'
            onInput={(event) => setUnitPriceYuan(event.detail.value)}
          />
          <Text style={mutedStyle}>改价仅对新订单生效，历史订单按成交时快照结算。</Text>
        </View>

        <View style={fieldStyle}>
          <Text style={labelStyle}>授课半径（米，线下课）</Text>
          <Input style={inputStyle} type='number' value={radiusM} placeholder='如：3000' onInput={(event) => setRadiusM(event.detail.value)} />
        </View>

        <View style={{ display: 'flex', flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' }}>
          <Text style={labelStyle}>开启线上授课</Text>
          <Switch checked={onlineEnabled} onChange={(event) => setOnlineEnabled(Boolean(event.detail.value))} />
        </View>
      </View>

      <View style={cardStyle}>
        <Text style={cardTitleStyle}>授课风格标签</Text>
        <Input
          style={inputStyle}
          value={styleTagsText}
          placeholder='如：耐心、讲得清楚、善于启发（用逗号分隔）'
          onInput={(event) => setStyleTagsText(event.detail.value)}
        />
        <Text style={{ ...mutedStyle, marginTop: '8rpx' }}>标签会展示在家长看到的候选教师信息中。</Text>
      </View>

      {saveError ? (
        <View style={errorBannerStyle}>
          <Text>{saveError}</Text>
        </View>
      ) : null}
      {saveSuccess ? (
        <View style={successBannerStyle}>
          <Text>{saveSuccess}</Text>
        </View>
      ) : null}

      <Button type='primary' disabled={saving} onClick={() => void onSave()}>
        {saving ? '保存中…' : '保存'}
      </Button>

      <View style={{ marginTop: '24rpx' }}>
        <Button size='mini' style={{ ...ghostButtonStyle, marginRight: '20rpx' }} onClick={() => openPage('/pages/teacher/home')}>
          返回工作台
        </Button>
        <Button size='mini' style={{ ...ghostButtonStyle, marginRight: '20rpx' }} onClick={() => openPage('/pages/teacher/lessons')}>
          我的课次
        </Button>
        <Button size='mini' style={ghostButtonStyle} onClick={() => void load()}>
          重新加载
        </Button>
      </View>
    </View>
  )
}
