/**
 * 教师入驻页（T048 / FR-110、US2-AC1）。
 *
 * 链路：
 * 1) 现场拍照（Taro.chooseImage）→ Taro.uploadFile 调 `POST /v1/teacher/credentials`（multipart，
 *    带 Authorization 与 Idempotency-Key，解析 ApiResult 信封）；
 * 2) 提交入驻 `POST /v1/teacher/applications`（certificates 含 type/certNo/issuedAt/expireAt）；
 * 3) 展示审核进度（PENDING/APPROVED/REJECTED/EXPIRED），非 APPROVED 时不出现接单入口。
 *
 * 与后端实现的取舍：服务端资质上传要求教师档案已存在，而档案由首次入驻申请创建，
 * 因此首次入驻的现场照片会先留存，提交申请成功后自动补传；已有档案（如驳回后重新提交）则拍照即上传。
 */
import { useCallback, useEffect, useRef, useState } from 'react'
import { Button, Input, Picker, Text, View } from '@tarojs/components'
import Taro from '@tarojs/taro'
import {
  getTeacherApplication,
  getTeacherProfile,
  submitTeacherApplication,
  uploadTeacherCredential,
  type ApplicationCertificate,
  type CredentialType,
  type TeacherApplication,
  type TeacherProfile,
} from '../../api/client'
import { ApiError } from '../../core/http'
import { openPage, requireSession } from '../../core/page'
import { readString, removeKey, writeString } from '../../core/storage'
import { newIdempotencyKey } from '../../core/uuid'
import ErrorState from '../../components/ErrorState'
import {
  badgeStyle,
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
  textStyle,
  warnBannerStyle,
} from '../../components/ui'

/** 审核申请编号的本地缓存键（与 Web 端 dianshi.teacher.applicationNo 同语义） */
const APPLICATION_NO_KEY = 'dianshi.teacher.applicationNo'

const CERT_TYPE_OPTIONS: { value: CredentialType; label: string }[] = [
  { value: 'TEACHER_QUALIFICATION', label: '教师资格证' },
  { value: 'PROFESSIONAL', label: '职称/专业证书' },
  { value: 'DEGREE', label: '学历证书' },
]

const APPLICATION_STATUS_LABELS: Record<string, string> = {
  PENDING: '审核中',
  APPROVED: '已通过',
  REJECTED: '未通过',
  EXPIRED: '资质已过期',
}

interface CertificateDraft {
  /** 行标识（仅本地使用） */
  key: string
  type: CredentialType
  certNo: string
  issuedAt: string
  expireAt: string
  /** 现场拍照/相册选择的本地临时路径 */
  filePath: string
  /** 服务端返回的资质编号；非空表示已上传成功 */
  credentialNo: string
  uploading: boolean
  error: string
}

function emptyCertificate(): CertificateDraft {
  return {
    key: newIdempotencyKey(),
    type: 'TEACHER_QUALIFICATION',
    certNo: '',
    issuedAt: '',
    expireAt: '',
    filePath: '',
    credentialNo: '',
    uploading: false,
    error: '',
  }
}

/** 今天（yyyy-MM-dd），仅作为日期选择器的初始展示值 */
function todayIsoDate(): string {
  const now = new Date()
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`
}

export default function TeacherOnboardingPage() {
  const [loading, setLoading] = useState(true)
  const [pageError, setPageError] = useState('')
  const [profile, setProfile] = useState<TeacherProfile | null>(null)
  const [application, setApplication] = useState<TeacherApplication | null>(null)
  const [formVisible, setFormVisible] = useState(true)

  const [realNameRef, setRealNameRef] = useState('')
  const [education, setEducation] = useState('')
  const [teachYears, setTeachYears] = useState('')
  const [certificates, setCertificates] = useState<CertificateDraft[]>([emptyCertificate()])

  const [submitting, setSubmitting] = useState(false)
  const [submitError, setSubmitError] = useState('')
  const [submitTip, setSubmitTip] = useState('')

  // 提交与上传的幂等键：同一动作重试复用，成功后换新键
  const submitKeyRef = useRef(newIdempotencyKey())
  const uploadKeysRef = useRef<Record<string, string>>({})

  const hasProfile = profile !== null
  const verifyStatus = profile?.verifyStatus
  const approved = verifyStatus === 'APPROVED'
  const applicationStatus = application?.status
  const effectiveStatus = applicationStatus ?? verifyStatus

  const load = useCallback(async () => {
    setLoading(true)
    setPageError('')
    try {
      let teacher: TeacherProfile | null = null
      try {
        teacher = await getTeacherProfile({ silent: true })
      } catch (err) {
        // 404 表示尚未创建教师档案（未入驻），不是错误
        if (!(err instanceof ApiError && (err.status === 404 || err.code === 40400))) {
          throw err
        }
      }
      setProfile(teacher)
      // 审核中/已通过时直接展示状态区；驳回或过期时保留表单便于修正后重新提交
      if (teacher && (teacher.verifyStatus === 'PENDING' || teacher.verifyStatus === 'APPROVED')) {
        setFormVisible(false)
      }

      const savedNo = readString(APPLICATION_NO_KEY)
      if (savedNo) {
        try {
          const saved = await getTeacherApplication(savedNo, { silent: true })
          setApplication(saved)
          setFormVisible(false)
        } catch (err) {
          if (err instanceof ApiError && (err.status === 404 || err.code === 40400)) {
            removeKey(APPLICATION_NO_KEY)
            setApplication(null)
          } else {
            throw err
          }
        }
      }
    } catch (err) {
      setPageError(err instanceof Error ? err.message : '入驻信息加载失败，请稍后重试')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    if (!requireSession()) return
    void load()
  }, [load])

  function patchCert(key: string, part: Partial<CertificateDraft>): void {
    setCertificates((rows) => rows.map((row) => (row.key === key ? { ...row, ...part } : row)))
  }

  /** 修改资质字段后，已上传材料不再对应当前信息，需要重新上传 */
  function patchCertMeta(key: string, part: Partial<CertificateDraft>): void {
    patchCert(key, { ...part, credentialNo: '', error: '' })
  }

  function addCertificate(): void {
    setCertificates((rows) => [...rows, emptyCertificate()])
  }

  function removeCertificate(key: string): void {
    setCertificates((rows) => (rows.length <= 1 ? rows : rows.filter((row) => row.key !== key)))
  }

  async function uploadRow(row: CertificateDraft): Promise<void> {
    const idemKey = uploadKeysRef.current[row.key] ?? newIdempotencyKey()
    uploadKeysRef.current[row.key] = idemKey
    patchCert(row.key, { uploading: true, error: '' })
    try {
      const upload = await uploadTeacherCredential(
        {
          type: row.type,
          certNo: row.certNo.trim() || undefined,
          issuedAt: row.issuedAt || undefined,
          expireAt: row.expireAt || undefined,
          filePath: row.filePath,
        },
        idemKey
      )
      delete uploadKeysRef.current[row.key]
      patchCert(row.key, { uploading: false, credentialNo: upload.credentialNo, error: '' })
    } catch (err) {
      if (!(err instanceof ApiError && err.retryable)) {
        delete uploadKeysRef.current[row.key]
      }
      patchCert(row.key, { uploading: false, error: err instanceof Error ? err.message : '材料上传失败，请重试' })
      throw err
    }
  }

  /** 现场拍照或从相册选择；已有教师档案时立即上传，否则先留存、提交申请后自动补传 */
  async function onPickImage(row: CertificateDraft): Promise<void> {
    if (!row.certNo.trim() || !row.issuedAt) {
      setSubmitError('请先填写证书编号与发证日期，再拍照上传材料')
      return
    }
    let filePath = ''
    try {
      const picked = await Taro.chooseImage({ count: 1, sizeType: ['compressed'], sourceType: ['camera', 'album'] })
      filePath = picked.tempFilePaths?.[0] ?? ''
    } catch {
      // 用户取消选择不提示、不报错
      return
    }
    if (!filePath) return
    setSubmitError('')
    setSubmitTip('')
    const next = { ...row, filePath }
    patchCert(row.key, { filePath, credentialNo: '', error: '' })
    if (hasProfile) {
      try {
        await uploadRow(next)
      } catch {
        // 错误已写入该行，由行内重试按钮处理
      }
    }
  }

  async function retryUpload(row: CertificateDraft): Promise<void> {
    if (!row.filePath) return
    setSubmitError('')
    try {
      await uploadRow(row)
    } catch {
      // 错误已写入该行
    }
  }

  function validate(): string {
    if (!realNameRef.trim()) return '请填写实名信息引用'
    if (!education.trim()) return '请填写教育背景'
    const years = Number(teachYears)
    if (!Number.isFinite(years) || years < 0) return '教龄需为不小于 0 的数字'
    if (certificates.length === 0) return '至少填写一条资质'
    for (let i = 0; i < certificates.length; i += 1) {
      if (!certificates[i].certNo.trim()) return `第 ${i + 1} 条资质缺少证书编号`
      if (!certificates[i].issuedAt) return `第 ${i + 1} 条资质缺少发证日期`
    }
    return ''
  }

  async function onSubmit(): Promise<void> {
    const invalid = validate()
    if (invalid) {
      setSubmitError(invalid)
      return
    }
    setSubmitError('')
    setSubmitTip('')
    const payloadCerts: ApplicationCertificate[] = certificates.map((row) => ({
      type: row.type,
      certNo: row.certNo.trim(),
      issuedAt: row.issuedAt,
      expireAt: row.expireAt || null,
    }))
    const pendingUploads = certificates.filter((row) => row.filePath && !row.credentialNo)
    setSubmitting(true)
    try {
      const created = await submitTeacherApplication(
        {
          realNameRef: realNameRef.trim(),
          certificates: payloadCerts,
          education: education.trim(),
          teachYears: Number(teachYears),
        },
        submitKeyRef.current
      )
      submitKeyRef.current = newIdempotencyKey()
      setApplication(created)
      if (created.applicationNo) {
        writeString(APPLICATION_NO_KEY, created.applicationNo)
      }
      // 首次提交已创建教师档案，此处补传此前留存的现场照片
      let failed = 0
      for (const row of pendingUploads) {
        try {
          await uploadRow(row)
        } catch {
          failed += 1
        }
      }
      try {
        setProfile(await getTeacherProfile({ silent: true }))
      } catch {
        // 档案刷新失败不影响申请已提交的事实
      }
      // 有材料未上传成功时保留表单，逐条重试；全部成功则收起表单回到审核进度
      setFormVisible(failed > 0)
      setSubmitTip(
        failed > 0
          ? `入驻申请已提交；有 ${failed} 份资质材料上传失败，请在下方逐条重试。`
          : '入驻申请已提交，资质材料已上传，请等待平台审核。'
      )
    } catch (err) {
      if (!(err instanceof ApiError && err.retryable)) {
        submitKeyRef.current = newIdempotencyKey()
      }
      setSubmitError(err instanceof Error ? err.message : '提交失败，请稍后重试')
    } finally {
      setSubmitting(false)
    }
  }

  if (loading) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>教师入驻</Text>
        <View style={cardStyle}>
          <Text style={textStyle}>正在加载入驻信息…</Text>
        </View>
      </View>
    )
  }

  if (pageError) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>教师入驻</Text>
        <ErrorState title='入驻信息加载失败' description={pageError} actionText='重试' onAction={load} />
        <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/teacher/home')}>
          返回工作台
        </Button>
      </View>
    )
  }

  const showStatus = !formVisible || (hasProfile && !approved) || application !== null
  const showForm = formVisible && !approved
  const canResubmit =
    !formVisible && (effectiveStatus === 'REJECTED' || effectiveStatus === 'EXPIRED')
  /** 首次提交或驳回/过期后重新提交；已提交待审时表单仅用于补传材料 */
  const canSubmit = application === null || effectiveStatus === 'REJECTED' || effectiveStatus === 'EXPIRED'

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>教师入驻</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        提交真实资质材料并通过审核后，才会出现在家长匹配结果中；审核通过前不展示接单入口。
      </Text>

      {submitTip ? (
        <View style={successBannerStyle}>
          <Text>{submitTip}</Text>
        </View>
      ) : null}

      {showStatus ? (
        <View style={cardStyle}>
          <View style={{ display: 'flex', flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' }}>
            <Text style={cardTitleStyle}>审核进度</Text>
            <Text style={badgeStyle}>
              {APPLICATION_STATUS_LABELS[effectiveStatus ?? ''] ?? effectiveStatus ?? '待提交'}
            </Text>
          </View>
          <Text style={textStyle}>教师：{profile?.displayName ?? '待创建档案'}</Text>
          {application?.applicationNo ? <Text style={mutedStyle}>申请编号：{application.applicationNo}</Text> : null}
          {application?.submittedAt ? <Text style={mutedStyle}>提交时间：{application.submittedAt.slice(0, 19).replace('T', ' ')}</Text> : null}
          {effectiveStatus === 'PENDING' ? (
            <View style={warnBannerStyle}>
              <Text>资质材料已提交，平台正在人工核验，通常 1 个工作日内完成。</Text>
            </View>
          ) : null}
          {effectiveStatus === 'REJECTED' ? (
            <View style={errorBannerStyle}>
              <Text>审核未通过，请按以下原因修正材料后重新提交：</Text>
              {(application?.rejectReasons ?? []).map((reason) => (
                <Text key={reason}>· {reason}</Text>
              ))}
              {(application?.rejectReasons ?? []).length === 0 ? <Text>· 请核对资质材料与证书信息后重新提交</Text> : null}
            </View>
          ) : null}
          {effectiveStatus === 'EXPIRED' ? (
            <View style={warnBannerStyle}>
              <Text>资质已过期，平台已暂停派单，请更新资质材料并联系运营。</Text>
            </View>
          ) : null}
          {approved ? (
            <View style={successBannerStyle}>
              <Text>资质核验已通过，可维护可约时段并接受派单。</Text>
            </View>
          ) : (
            <Text style={{ ...mutedStyle, marginTop: '12rpx' }}>审核通过前不会出现可约时段等接单入口。</Text>
          )}

          <View style={{ marginTop: '20rpx' }}>
            {canResubmit ? (
              <Button
                type='primary'
                size='mini'
                style={{ marginRight: '20rpx' }}
                onClick={() => {
                  setFormVisible(true)
                  setSubmitTip('')
                  setSubmitError('')
                }}
              >
                重新提交
              </Button>
            ) : null}
            <Button size='mini' style={{ ...ghostButtonStyle, marginRight: '20rpx' }} onClick={() => void load()}>
              刷新审核状态
            </Button>
            {approved ? (
              <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/teacher/schedule')}>
                维护可约时段
              </Button>
            ) : null}
          </View>
        </View>
      ) : null}

      {showForm ? (
        <View>
          <View style={cardStyle}>
            <Text style={cardTitleStyle}>基本信息</Text>
            <View style={fieldStyle}>
              <Text style={labelStyle}>实名信息引用</Text>
              <Input
                style={inputStyle}
                value={realNameRef}
                placeholder='实名信息在平台 PII 库中的引用标识'
                onInput={(event) => setRealNameRef(event.detail.value)}
              />
            </View>
            <View style={fieldStyle}>
              <Text style={labelStyle}>教育背景</Text>
              <Input
                style={inputStyle}
                value={education}
                placeholder='如：华东师范大学 数学 硕士'
                onInput={(event) => setEducation(event.detail.value)}
              />
            </View>
            <View style={fieldStyle}>
              <Text style={labelStyle}>教龄（年）</Text>
              <Input
                style={inputStyle}
                type='number'
                value={teachYears}
                placeholder='如：5'
                onInput={(event) => setTeachYears(event.detail.value)}
              />
            </View>
          </View>

          <View style={cardStyle}>
            <Text style={cardTitleStyle}>资质材料（现场拍照上传）</Text>
            <Text style={mutedStyle}>
              {hasProfile
                ? '拍照后会立即上传到平台；证书信息变更后需重新上传。'
                : '首次入驻需先提交申请创建教师档案，已拍照片会在提交成功后自动上传。'}
            </Text>

            {certificates.map((row, index) => (
              <View
                key={row.key}
                style={{ marginTop: '20rpx', paddingTop: '20rpx', borderTop: '1rpx solid #f0f1f3' }}
              >
                <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center' }}>
                  <Text style={{ ...textStyle, fontWeight: 600, marginRight: '16rpx' }}>资质 {index + 1}</Text>
                  <Button
                    size='mini'
                    style={chipStyle}
                    disabled={certificates.length <= 1}
                    onClick={() => removeCertificate(row.key)}
                  >
                    移除
                  </Button>
                </View>

                <Text style={{ ...labelStyle, marginTop: '12rpx' }}>证书类型</Text>
                <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap' }}>
                  {CERT_TYPE_OPTIONS.map((option) => (
                    <View
                      key={option.value}
                      style={row.type === option.value ? chipActiveStyle : chipStyle}
                      onClick={() => patchCertMeta(row.key, { type: option.value })}
                    >
                      <Text>{option.label}</Text>
                    </View>
                  ))}
                </View>

                <View style={fieldStyle}>
                  <Text style={labelStyle}>证书编号</Text>
                  <Input
                    style={inputStyle}
                    value={row.certNo}
                    placeholder='证书编号（certNo）'
                    onInput={(event) => patchCertMeta(row.key, { certNo: event.detail.value })}
                  />
                </View>

                <View style={fieldStyle}>
                  <Text style={labelStyle}>发证日期</Text>
                  <Picker
                    mode='date'
                    value={row.issuedAt || todayIsoDate()}
                    onChange={(event) => patchCertMeta(row.key, { issuedAt: String(event.detail.value) })}
                  >
                    <View style={inputStyle}>
                      <Text style={row.issuedAt ? textStyle : mutedStyle}>{row.issuedAt || '选择发证日期'}</Text>
                    </View>
                  </Picker>
                </View>

                <View style={fieldStyle}>
                  <Text style={labelStyle}>到期日期（可空）</Text>
                  <Picker
                    mode='date'
                    value={row.expireAt || todayIsoDate()}
                    onChange={(event) => patchCertMeta(row.key, { expireAt: String(event.detail.value) })}
                  >
                    <View style={inputStyle}>
                      <Text style={row.expireAt ? textStyle : mutedStyle}>{row.expireAt || '选择到期日期'}</Text>
                    </View>
                  </Picker>
                </View>

                <Button
                  type='primary'
                  size='mini'
                  style={{ marginRight: '20rpx' }}
                  disabled={row.uploading || submitting}
                  onClick={() => void onPickImage(row)}
                >
                  {row.uploading ? '上传中…' : row.credentialNo ? '重新拍照上传' : hasProfile ? '拍照上传' : '拍照留存'}
                </Button>
                {row.filePath && !row.credentialNo ? (
                  <Button size='mini' style={ghostButtonStyle} disabled={row.uploading || submitting} onClick={() => void retryUpload(row)}>
                    重试上传
                  </Button>
                ) : null}

                {row.credentialNo ? <Text style={{ ...mutedStyle, marginTop: '8rpx' }}>材料编号：{row.credentialNo}</Text> : null}
                {row.filePath && !row.credentialNo && !hasProfile ? (
                  <Text style={{ ...mutedStyle, marginTop: '8rpx' }}>照片已留存，提交入驻申请后自动上传。</Text>
                ) : null}
                {row.error ? (
                  <View style={{ ...errorBannerStyle, marginTop: '12rpx' }}>
                    <Text>{row.error}</Text>
                  </View>
                ) : null}
              </View>
            ))}

            <View style={{ marginTop: '20rpx' }}>
              <Button size='mini' style={ghostButtonStyle} onClick={addCertificate}>
                添加资质
              </Button>
            </View>
          </View>

          {submitError ? (
            <View style={errorBannerStyle}>
              <Text>{submitError}</Text>
            </View>
          ) : null}

          {canSubmit ? (
            <Button type='primary' disabled={submitting} onClick={() => void onSubmit()}>
              {submitting ? '提交中…' : '提交入驻申请'}
            </Button>
          ) : (
            <View style={warnBannerStyle}>
              <Text>入驻申请已提交，此处仅用于补传资质材料；如需修改申请内容请等待审核结果。</Text>
            </View>
          )}
        </View>
      ) : null}

      <View style={{ marginTop: '24rpx' }}>
        <Button size='mini' style={{ ...ghostButtonStyle, marginRight: '20rpx' }} onClick={() => openPage('/pages/teacher/home')}>
          返回工作台
        </Button>
        <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/common/account')}>
          我的账号
        </Button>
      </View>
    </View>
  )
}
