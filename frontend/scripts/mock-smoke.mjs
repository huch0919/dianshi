/**
 * Mock 状态机 + 页面状态映射 纯逻辑冒烟脚本（node 运行，无需浏览器）。
 * 通过 esbuild 将真实 TS 源码打包为 ESM 后在内存中执行断言：
 * - 教师端：提交 → PENDING →（dev 开关 approve）→ APPROVED，以及 REJECTED / EXPIRED / 409 守卫 / 状态映射
 * - 家长端：未成年人授权守卫（422/42200）→ 建档版本（updateDemand version+1）→ 匹配六特征打分
 *   （Σcontribution=totalScore）→ 追问与首次一致 → 候选不足 409 + 放宽建议 → 一键放宽重匹配
 * - 试课与订单域：bookTrial（201 半价 → 同师生二次 409 试课优惠已使用 → 时段重叠 409）→
 *   三方评价（三角色各一条、同角色二次 409）→ refundTrial（202 Refund → mock 立即 DONE）→
 *   createOrder（CREATED、totalAmount=课时×单价、platformFeeBps∈[800,1200] → simulateEscrowDeposit
 *   IN_ESCROW + escrowTxnNo；expectedUnitPrice 不符 409）
 * - 消课域（T063）：托管入账自动排课 N 节（SCHEDULED，seq 1..N，确认截止 = 上课 +48h）→
 *   finishLesson（dev 开关完课 → PENDING_CONFIRM）→ confirmLesson（202 CONFIRMED、
 *   consumed=1/remaining=N-1）→ 重复确认幂等（同 Lesson 返回、状态不变）→
 *   非 PENDING_CONFIRM 确认 409 → requestOrderRefund（amount=剩余×单价，consumed 不退 →
 *   订单 REFUNDED、未消课置 CANCELED）→ listTeacherLessons（未成年人脱敏）→
 *   listEarnings（台账行数 = 已确认课次、gross/fee 12%/net 三项分列、periodNetTotal=Σnet）
 * 运行：npm run smoke:mock
 */
import { build } from 'esbuild'
import { mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import path from 'node:path'
import { pathToFileURL } from 'node:url'

const outDir = mkdtempSync(path.join(tmpdir(), 'dianshi-mock-smoke-'))

await build({
  entryPoints: [
    { in: 'src/shared/api/mockTeacherBackend.ts', out: 'mockTeacherBackend' },
    { in: 'src/modules/teacher/onboarding/status.ts', out: 'status' },
    { in: 'src/shared/api/mockParentBackend.ts', out: 'mockParentBackend' },
    { in: 'src/modules/parent/matching/relax.ts', out: 'relax' },
    { in: 'src/modules/parent/review/proxy.ts', out: 'reviewProxy' },
    { in: 'src/modules/teacher/credit/credit.ts', out: 'credit' },
    { in: 'src/modules/teacher/safety/sos.ts', out: 'sos' },
    { in: 'src/shared/api/mockOpsBackend.ts', out: 'mockOpsBackend' },
    { in: 'src/modules/ops/action.ts', out: 'opsAction' }
  ],
  outdir: outDir,
  bundle: true,
  format: 'esm',
  platform: 'node',
  logLevel: 'silent'
})

const mock = await import(pathToFileURL(path.join(outDir, 'mockTeacherBackend.js')).href)
const statusMod = await import(pathToFileURL(path.join(outDir, 'status.js')).href)
const proxyMod = await import(pathToFileURL(path.join(outDir, 'reviewProxy.js')).href)
const creditMod = await import(pathToFileURL(path.join(outDir, 'credit.js')).href)
const sosMod = await import(pathToFileURL(path.join(outDir, 'sos.js')).href)

let passed = 0
const failures = []

function check(desc, cond) {
  if (cond) {
    passed += 1
    console.log(`  ✓ ${desc}`)
  } else {
    failures.push(desc)
    console.error(`  ✗ ${desc}`)
  }
}

function assertEq(desc, actual, expected) {
  const ok = JSON.stringify(actual) === JSON.stringify(expected)
  check(`${desc}（实际=${JSON.stringify(actual)}）`, ok)
}

console.log('== mock 状态机（mockTeacherBackend） ==')

// dev token 发放
const tokenRes = mock.handleMockRequest('POST', '/v1/auth/token', { username: 'smoke', role: 'TEACHER' })
check('POST /v1/auth/token → 200', tokenRes.status === 200)
check('返回 token / accountNo / role=TEACHER', Boolean(tokenRes.body.data.token) && tokenRes.body.data.role === 'TEACHER')

// 422 参数校验
const bad = mock.handleMockRequest('POST', '/v1/teacher/applications', { realNameRef: '', certificates: [] })
check('缺参提交 → 422 / code=42200', bad.status === 422 && bad.body.code === 42200)

// 提交 → 201 PENDING
const submitRes = mock.handleMockRequest('POST', '/v1/teacher/applications', {
  realNameRef: 'PII-REF-SMOKE',
  certificates: [{ type: 'TEACHER_QUALIFICATION', certNo: 'TQ-123', issuedAt: '2024-06-01', expireAt: null }],
  education: '华东师范大学 数学 硕士',
  teachYears: 5
})
check('提交 → 201 / code=0 / ApiResult 包装齐全', submitRes.status === 201 && submitRes.body.code === 0 && 'message' in submitRes.body && 'data' in submitRes.body)
assertEq('提交后状态 = PENDING', submitRes.body.data.status, 'PENDING')
const applicationNo = submitRes.body.data.applicationNo
check('返回申请编号', typeof applicationNo === 'string' && applicationNo.length > 0)

// 查询申请
const getRes = mock.handleMockRequest('GET', `/v1/teacher/applications/${applicationNo}`)
check('按编号查询 → PENDING', getRes.status === 200 && getRes.body.data.status === 'PENDING')
const notFound = mock.handleMockRequest('GET', '/v1/teacher/applications/AP-UNKNOWN')
check('未知编号 → 404 / code=40400', notFound.status === 404 && notFound.body.code === 40400)

// PENDING 时更新档案 → 409 守卫
const guardRes = mock.handleMockRequest('PUT', '/v1/teacher/profile', {
  styleTags: ['耐心'],
  availability: [{ dayOfWeek: 1, startTime: '18:00', endTime: '20:00' }],
  unitPrice: 32000
})
check('PENDING 更新档案 → 409 / code=40900', guardRes.status === 409 && guardRes.body.code === 40900)
check('409 message 含「审核未通过」', guardRes.body.message.includes('审核未通过'))

// dev 开关：approve → APPROVED
mock.mockApproveApplication()
const approvedRes = mock.handleMockRequest('GET', `/v1/teacher/applications/${applicationNo}`)
assertEq('approve 后申请状态 = APPROVED', approvedRes.body.data.status, 'APPROVED')
const profileAfterApprove = mock.handleMockRequest('GET', '/v1/teacher/profile')
assertEq('approve 后档案 verifyStatus = APPROVED', profileAfterApprove.body.data.verifyStatus, 'APPROVED')
check('approve 后 certExpireAt 已设置', typeof profileAfterApprove.body.data.certExpireAt === 'string')

// APPROVED 后更新档案 → 200
const updateRes = mock.handleMockRequest('PUT', '/v1/teacher/profile', {
  styleTags: ['耐心', '启发式', '竞赛辅导'],
  availability: [{ dayOfWeek: 6, startTime: '09:00', endTime: '11:00' }],
  unitPrice: 32000,
  onlineEnabled: true,
  radiusMeters: 6000
})
check('APPROVED 更新档案 → 200 / code=0', updateRes.status === 200 && updateRes.body.code === 0)
assertEq('更新后单价（分）', updateRes.body.data.unitPrice, 32000)
assertEq('更新后 styleTags', updateRes.body.data.styleTags, ['耐心', '启发式', '竞赛辅导'])
assertEq('更新后 radiusMeters', updateRes.body.data.radiusMeters, 6000)
assertEq('更新后 availability 回显', updateRes.body.data.availability, [{ dayOfWeek: 6, startTime: '09:00', endTime: '11:00' }])

// dev 开关：reject（带原因）→ REJECTED
mock.mockRejectApplication(['教师资格证编号无法核验', '发证日期晚于证书有效期'])
const rejectedRes = mock.handleMockRequest('GET', `/v1/teacher/applications/${applicationNo}`)
assertEq('reject 后申请状态 = REJECTED', rejectedRes.body.data.status, 'REJECTED')
assertEq('reject 原因列表', rejectedRes.body.data.rejectReasons, ['教师资格证编号无法核验', '发证日期晚于证书有效期'])

// dev 开关：expire → EXPIRED
mock.mockExpireApplication()
const expiredRes = mock.handleMockRequest('GET', `/v1/teacher/applications/${applicationNo}`)
assertEq('expire 后申请状态 = EXPIRED', expiredRes.body.data.status, 'EXPIRED')
const profileAfterExpire = mock.handleMockRequest('PUT', '/v1/teacher/profile', {
  styleTags: ['x'], availability: [], unitPrice: 100
})
check('EXPIRED 更新档案 → 409 守卫', profileAfterExpire.status === 409 && profileAfterExpire.body.code === 40900)

// reset
mock.mockReset()
const snapshot = mock.mockSnapshot()
check('reset 后清空申请', snapshot.application === null)
assertEq('reset 后档案 verifyStatus = PENDING', snapshot.profile.verifyStatus, 'PENDING')

console.log('== 页面状态映射（onboarding/status.ts） ==')

const viewPending = statusMod.applicationStatusView('PENDING')
assertEq('PENDING 徽标文案 = 审核中', viewPending.label, '审核中')
check('PENDING 不提供重新提交 / 档案链接', !viewPending.canResubmit && !viewPending.canGoProfile)

const viewRejected = statusMod.applicationStatusView('REJECTED', ['原因A', '  ', '原因B'])
assertEq('REJECTED 徽标文案 = 未通过', viewRejected.label, '未通过')
check('REJECTED 展示原因列表且提供重新提交', viewRejected.showRejectReasons && viewRejected.canResubmit)
assertEq('REJECTED 过滤空白原因', viewRejected.rejectReasons, ['原因A', '原因B'])

const viewApproved = statusMod.applicationStatusView('APPROVED')
assertEq('APPROVED 徽标文案 = 已通过', viewApproved.label, '已通过')
check('APPROVED 提供档案页链接', viewApproved.canGoProfile && !viewApproved.canResubmit)

const viewExpired = statusMod.applicationStatusView('EXPIRED')
assertEq('EXPIRED 徽标文案 = 资质已过期', viewExpired.label, '资质已过期')
check('EXPIRED 提示文案含「过期」', viewExpired.hint.includes('过期'))

const viewIdle = statusMod.applicationStatusView(undefined, ['x'])
assertEq('无状态兜底 = 待提交', viewIdle.label, '待提交')
check('兜底视图不展示原因', viewIdle.rejectReasons.length === 0)

console.log('== 家长端建档与匹配（mockParentBackend + relax） ==')

const parent = await import(pathToFileURL(path.join(outDir, 'mockParentBackend.js')).href)
const relaxMod = await import(pathToFileURL(path.join(outDir, 'relax.js')).href)

// dev token（GUARDIAN）
const guardianToken = parent.handleMockRequest('POST', '/v1/auth/token', { username: 'guardian-smoke', role: 'GUARDIAN' })
check('家长端 POST /v1/auth/token → 200', guardianToken.status === 200)
check('返回 role=GUARDIAN', guardianToken.body.data.role === 'GUARDIAN')

// 未成年人（PRIMARY）未授权建档 → 422/42200
const baseDemand = {
  studentNo: '小点',
  gradeBand: 'PRIMARY',
  weakSubjects: ['MATH'],
  personalityTags: ['耐心'],
  learningGoal: '培养计算习惯',
  budgetMin: 10000,
  budgetMax: 30000,
  timeSlots: [{ dayOfWeek: 6, startTime: '09:00', endTime: '11:00' }],
  mode: 'OFFLINE',
  locationHint: '海淀区中关村附近'
}
const noConsent = parent.handleMockRequest('POST', '/v1/demands', baseDemand)
check('PRIMARY 未授权建档 → 422 / code=42200', noConsent.status === 422 && noConsent.body.code === 42200)
check('422 message 含「监护人授权」', noConsent.body.message.includes('监护人授权'))

// 授权后 → 201：demandNo / version=1 / minorFlag=true / consentStatus=GRANTED / consentRef 非空
const consentDemand = {
  ...baseDemand,
  guardianConsent: { confirmed: true, policyVersion: 'POLICY-GUARDIAN-2026.11', channel: 'WEB' }
}
const created = parent.handleMockRequest('POST', '/v1/demands', consentDemand)
check('授权后建档 → 201 / code=0', created.status === 201 && created.body.code === 0)
const demandData = created.body.data
check('demandNo 非空', typeof demandData.demandNo === 'string' && demandData.demandNo.length > 0)
assertEq('version = 1', demandData.version, 1)
assertEq('minorFlag = true', demandData.minorFlag, true)
assertEq('consentStatus = GRANTED', demandData.consentStatus, 'GRANTED')
check('consentRef 非空', typeof demandData.consentRef === 'string' && demandData.consentRef.length > 0)

// updateDemand → version=2
const updated = parent.handleMockRequest('PUT', `/v1/demands/${demandData.demandNo}`, consentDemand)
check('修改档案 → 200 / code=0', updated.status === 200 && updated.body.code === 0)
assertEq('updateDemand 后 version = 2', updated.body.data.version, 2)

// 匹配（JUNIOR · 数学 · EITHER · 双时段）→ ≥3 候选，六特征齐全，Σcontribution=totalScore
const juniorDemand = parent.handleMockRequest('POST', '/v1/demands', {
  studentNo: '小点',
  gradeBand: 'JUNIOR',
  weakSubjects: ['MATH'],
  personalityTags: ['耐心'],
  learningGoal: '期末冲刺',
  budgetMin: 10000,
  budgetMax: 30000,
  timeSlots: [
    { dayOfWeek: 3, startTime: '18:00', endTime: '20:00' },
    { dayOfWeek: 6, startTime: '09:00', endTime: '11:00' }
  ],
  mode: 'EITHER',
  guardianConsent: { confirmed: true, policyVersion: 'POLICY-GUARDIAN-2026.11', channel: 'WEB' }
})
check('JUNIOR 授权建档 → 201', juniorDemand.status === 201)
const juniorNo = juniorDemand.body.data.demandNo
const matchRes = parent.handleMockRequest('POST', '/v1/matches', { demandNo: juniorNo, limit: 5 })
check('发起匹配 → 200 / code=0', matchRes.status === 200 && matchRes.body.code === 0)
const matchData = matchRes.body.data
check('matchNo / weightVersion 返回', typeof matchData.matchNo === 'string' && typeof matchData.weightVersion === 'string')
check('候选 ≥3 且 ≤ limit', matchData.candidates.length >= 3 && matchData.candidates.length <= 5)

const FEATURE_CODES = ['SUBJECT', 'TIME', 'LOCATION', 'STYLE', 'SIMILAR_EFFECT', 'CREDIT']
let reasonsComplete = true
let sumConsistent = true
let sortedByScore = true
matchData.candidates.forEach((candidate, index, arr) => {
  const codes = candidate.reasons.map((reason) => reason.featureCode)
  if (!FEATURE_CODES.every((code) => codes.includes(code))) reasonsComplete = false
  const sum = candidate.reasons.reduce((acc, reason) => acc + reason.contribution, 0)
  if (sum !== candidate.totalScore) sumConsistent = false
  if (index > 0 && arr[index - 1].totalScore < candidate.totalScore) sortedByScore = false
})
check('每位候选六项 reason 特征齐全', reasonsComplete)
check('每位候选 Σcontribution = totalScore', sumConsistent)
check('候选按 totalScore 降序排列', sortedByScore)

// 追问 explain 与首次逐项相等（weightBps / contribution / evidence 对比）
const firstCandidate = matchData.candidates[0]
const explainRes = parent.handleMockRequest(
  'POST',
  `/v1/matches/${matchData.matchNo}/teachers/${firstCandidate.teacherNo}/explain`
)
check('追问 explain → 200', explainRes.status === 200)
const explanation = explainRes.body.data
assertEq(
  '追问与首次逐项相等（featureCode/weightBps/contribution/evidence）',
  explanation.reasons.map((reason) => [reason.featureCode, reason.weightBps, reason.contribution, reason.evidence]),
  firstCandidate.reasons.map((reason) => [reason.featureCode, reason.weightBps, reason.contribution, reason.evidence])
)
assertEq('追问 totalScore 与首次相等', explanation.totalScore, firstCandidate.totalScore)

// 候选不足场景：JUNIOR · 数学 · 线下 · 仅周三 → 409 + 放宽建议
const narrowDemand = parent.handleMockRequest('POST', '/v1/demands', {
  studentNo: '小点',
  gradeBand: 'JUNIOR',
  weakSubjects: ['MATH'],
  personalityTags: ['耐心'],
  learningGoal: '工作日线下补差',
  budgetMin: 10000,
  budgetMax: 30000,
  timeSlots: [{ dayOfWeek: 3, startTime: '18:00', endTime: '20:00' }],
  mode: 'OFFLINE',
  locationHint: '海淀区中关村附近',
  guardianConsent: { confirmed: true, policyVersion: 'POLICY-GUARDIAN-2026.11', channel: 'WEB' }
})
check('窄条件建档 → 201', narrowDemand.status === 201)
const narrowNo = narrowDemand.body.data.demandNo
const insufficientRes = parent.handleMockRequest('POST', '/v1/matches', { demandNo: narrowNo, limit: 5 })
check('候选 <3 → 409', insufficientRes.status === 409)
check('409 code=INSUFFICIENT_TEACHERS', insufficientRes.body.code === 'INSUFFICIENT_TEACHERS')
check(
  'insufficientReason 非空',
  typeof insufficientRes.body.insufficientReason === 'string' && insufficientRes.body.insufficientReason.length > 0
)
const relaxable = insufficientRes.body.relaxable
check('relaxable ≥1', Array.isArray(relaxable) && relaxable.length >= 1)
check('每项 estimatedNewCandidates ≥1', relaxable.every((item) => item.estimatedNewCandidates >= 1))

// 按建议放宽重匹配 → ≥3，且不改写原档案版本
const overrides = relaxMod.buildRelaxOverrides(relaxable)
check('放宽参数已生成（onlineOnly/timeSlots/radiusMeters 至少其一）', Object.keys(overrides).length > 0)
const relaxedRes = parent.handleMockRequest('POST', '/v1/matches', {
  demandNo: narrowNo,
  limit: 5,
  relaxOverrides: overrides
})
check('放宽后重匹配 → 200', relaxedRes.status === 200)
check('放宽后候选 ≥3', relaxedRes.body.data.candidates.length >= 3)
const narrowRecord = parent.mockParentSnapshot().demands.find((d) => d.demandNo === narrowNo)
assertEq('放宽匹配不改写档案版本（仍为 1）', narrowRecord.version, 1)

// relax.ts 纯函数
assertEq('parseLengthMeters 支持米', relaxMod.parseLengthMeters('放宽至 10000 米内'), 10000)
assertEq('parseLengthMeters 支持公里', relaxMod.parseLengthMeters('10 公里内'), 10000)
assertEq('parseBudgetFen 元→分', relaxMod.parseBudgetFen('放宽至 320 元'), 32000)
check(
  'buildRelaxOverrides ONLINE → onlineOnly',
  relaxMod.buildRelaxOverrides([
    { code: 'ONLINE', currentValue: '仅线下', suggestedValue: '追加允许线上授课', estimatedNewCandidates: 1 }
  ]).onlineOnly === true
)
check(
  'buildRelaxOverrides TIME → 全周宽时段',
  relaxMod.buildRelaxOverrides([
    { code: 'TIME', currentValue: '周三 18:00–20:00', suggestedValue: '每周一至周日 08:00–22:00 全时段', estimatedNewCandidates: 1 }
  ]).timeSlots.length === 7
)

// dev 开关：approveTeacher / reset
parent.mockApproveTeacher('T20260004')
assertEq(
  'approveTeacher 激活 T20260004',
  parent.mockParentSnapshot().teachers.find((t) => t.teacherNo === 'T20260004').status,
  'ACTIVE'
)
parent.mockResetParent()
const snapshotAfterReset = parent.mockParentSnapshot()
check('reset 清空需求与匹配', snapshotAfterReset.demands.length === 0 && snapshotAfterReset.matches.length === 0)
assertEq(
  'reset 恢复教师初始状态（T20260004 = SUSPENDED）',
  snapshotAfterReset.teachers.find((t) => t.teacherNo === 'T20260004').status,
  'SUSPENDED'
)

console.log('== 试课与订单域（mockParentBackend） ==')

// 试课域前置：重新建档（reset 后教师恢复预置，T20260001 明码单价 30000 分）
const trialDemand = parent.handleMockRequest('POST', '/v1/demands', {
  studentNo: '小点',
  gradeBand: 'JUNIOR',
  weakSubjects: ['MATH'],
  personalityTags: ['耐心'],
  learningGoal: '试课与下单冒烟',
  budgetMin: 10000,
  budgetMax: 40000,
  timeSlots: [{ dayOfWeek: 4, startTime: '18:00', endTime: '20:00' }],
  mode: 'ONLINE',
  guardianConsent: { confirmed: true, policyVersion: 'POLICY-GUARDIAN-2026.11', channel: 'WEB' }
})
check('试课域建档 → 201', trialDemand.status === 201)
const trialDemandNo = trialDemand.body.data.demandNo

// bookTrial 成功：price = 教师单价 × 50%
const TRIAL_START = '2026-12-10T18:00:00'
const TRIAL_END = '2026-12-10T19:00:00'
const teacherNoSmoke = 'T20260001'
const bookRes = parent.handleMockRequest('POST', '/v1/trials', {
  demandNo: trialDemandNo,
  teacherNo: teacherNoSmoke,
  startAt: TRIAL_START,
  endAt: TRIAL_END,
  mode: 'ONLINE'
})
check('bookTrial → 201 / status=BOOKED', bookRes.status === 201 && bookRes.body.data.status === 'BOOKED')
const bookedTrialNo = bookRes.body.data.trialNo
check('返回 trialNo', typeof bookedTrialNo === 'string' && bookedTrialNo.length > 0)
assertEq('试课价 = 教师单价(30000 分) × 50%', bookRes.body.data.price, 15000)
assertEq('startAt/endAt 回显', [bookRes.body.data.startAt, bookRes.body.data.endAt], [TRIAL_START, TRIAL_END])

// 同师生二次预约 → 409 试课优惠已使用
const bookAgain = parent.handleMockRequest('POST', '/v1/trials', {
  demandNo: trialDemandNo,
  teacherNo: teacherNoSmoke,
  startAt: '2026-12-11T18:00:00',
  endAt: '2026-12-11T19:00:00',
  mode: 'ONLINE'
})
check('同师生二次预约 → 409', bookAgain.status === 409)
check('409 message 含「试课优惠已使用」', bookAgain.body.message.includes('试课优惠已使用'))

// 时段重叠（同需求换教师）→ 409 时段冲突
const bookOverlap = parent.handleMockRequest('POST', '/v1/trials', {
  demandNo: trialDemandNo,
  teacherNo: 'T20260002',
  startAt: TRIAL_START,
  endAt: TRIAL_END,
  mode: 'ONLINE'
})
check('时段重叠预约 → 409', bookOverlap.status === 409)
check('409 message 含「时段冲突」', bookOverlap.body.message.includes('时段冲突'))

// 非重叠时段换教师可正常预约（验证冲突判定不受误伤）→ 201
const bookOtherSlot = parent.handleMockRequest('POST', '/v1/trials', {
  demandNo: trialDemandNo,
  teacherNo: 'T20260002',
  startAt: '2026-12-11T18:00:00',
  endAt: '2026-12-11T19:00:00',
  mode: 'ONLINE'
})
check('不同师生非重叠时段预约 → 201', bookOtherSlot.status === 201)

// 三方评价：GUARDIAN/STUDENT/TEACHER 各一条；学生家长代评 → proxyFlag=true
const smokeRoles = [
  { role: 'GUARDIAN', expectedWeight: 4000, proxy: undefined, expectedProxyFlag: false },
  { role: 'STUDENT', expectedWeight: 3000, proxy: true, expectedProxyFlag: true },
  { role: 'TEACHER', expectedWeight: 3000, proxy: undefined, expectedProxyFlag: false }
]
for (const item of smokeRoles) {
  const reviewRes = parent.handleMockRequest(
    'POST',
    `/v1/trials/${bookedTrialNo}/reviews`,
    {
      reviewerRole: item.role,
      scores: { clarity: 5, patience: 4, effectiveness: 5, punctuality: 3 },
      content: `${item.role}试课反馈`,
      proxyByGuardian: item.proxy
    }
  )
  check(
    `${item.role} 评价 → 201 / 权重 ${item.expectedWeight}bps / proxyFlag=${item.expectedProxyFlag}`,
    reviewRes.status === 201 &&
      reviewRes.body.data.reviewerRole === item.role &&
      reviewRes.body.data.weightBps === item.expectedWeight &&
      reviewRes.body.data.proxyFlag === item.expectedProxyFlag
  )
  check(`${item.role} 评价返回 reviewNo`, typeof reviewRes.body.data.reviewNo === 'string' && reviewRes.body.data.reviewNo.length > 0)
}
const reviewDup = parent.handleMockRequest('POST', `/v1/trials/${bookedTrialNo}/reviews`, {
  reviewerRole: 'GUARDIAN',
  scores: { clarity: 5, patience: 5, effectiveness: 5, punctuality: 5 }
})
check('同角色二次评价 → 409', reviewDup.status === 409)
check('409 message 含「已提交」', reviewDup.body.message.includes('已提交'))
const reviewBadScore = parent.handleMockRequest('POST', `/v1/trials/${bookedTrialNo}/reviews`, {
  reviewerRole: 'GUARDIAN',
  scores: { clarity: 6, patience: 5, effectiveness: 5, punctuality: 5 }
})
check('评分越界（clarity=6）→ 422', reviewBadScore.status === 422 && reviewBadScore.body.code === 42200)

// refundTrial：202 受理（PROCESSING）→ mock 立即 DONE + 试课置 REFUNDED
const refundRes = parent.handleMockRequest('POST', `/v1/trials/${bookedTrialNo}/refund`)
check('refundTrial → 202', refundRes.status === 202)
check('Refund 返回 refundNo / amount=试课价 / PROCESSING / 预计到账 3 天',
  typeof refundRes.body.data.refundNo === 'string' &&
  refundRes.body.data.amount === 15000 &&
  refundRes.body.data.status === 'PROCESSING' &&
  refundRes.body.data.expectedArrivalDays === 3
)
const snapshotAfterRefund = parent.mockParentSnapshot()
const refundedTrial = snapshotAfterRefund.trials.find((t) => t.trialNo === bookedTrialNo)
assertEq('mock 立即置试课状态 = REFUNDED', refundedTrial.status, 'REFUNDED')
const refundRecord = snapshotAfterRefund.refunds.find((r) => r.trialNo === bookedTrialNo)
assertEq('mock 立即置退款状态 = DONE', refundRecord.status, 'DONE')
const refundDup = parent.handleMockRequest('POST', `/v1/trials/${bookedTrialNo}/refund`)
check('重复退款 → 409', refundDup.status === 409)

// createOrder：CREATED / totalAmount = 课时 × 单价 / platformFeeBps ∈ [800, 1200]
const orderRes = parent.handleMockRequest('POST', '/v1/orders', {
  demandNo: trialDemandNo,
  teacherNo: teacherNoSmoke,
  packageLessons: 10,
  expectedUnitPrice: 30000
})
check('createOrder → 201 / status=CREATED', orderRes.status === 201 && orderRes.body.data.status === 'CREATED')
const orderData = orderRes.body.data
const orderNo = orderData.orderNo
check('返回 orderNo', typeof orderNo === 'string' && orderNo.length > 0)
assertEq('unitPrice = 教师明码单价', orderData.unitPrice, 30000)
assertEq('totalAmount = 课时 × 单价（10×30000）', orderData.totalAmount, 300000)
check(
  'platformFeeBps ∈ [800, 1200]',
  orderData.platformFeeBps >= 800 && orderData.platformFeeBps <= 1200
)
assertEq('escrowTxnNo 初始为 null', orderData.escrowTxnNo, null)

// getOrder：OrderDetail 含课次与托管余额
const orderDetailRes = parent.handleMockRequest('GET', `/v1/orders/${orderNo}`)
check('getOrder → 200', orderDetailRes.status === 200)
assertEq('OrderDetail.remainingLessons = packageLessons', orderDetailRes.body.data.remainingLessons, 10)
check(
  'OrderDetail.lessons 为空数组（尚未排课）',
  Array.isArray(orderDetailRes.body.data.lessons) && orderDetailRes.body.data.lessons.length === 0
)

// expectedUnitPrice 与明码单价不符 → 409 价格已变化
const orderPriceChanged = parent.handleMockRequest('POST', '/v1/orders', {
  demandNo: trialDemandNo,
  teacherNo: 'T20260003',
  packageLessons: 10,
  expectedUnitPrice: 99999
})
check('expectedUnitPrice 不符 → 409', orderPriceChanged.status === 409)
check('409 message 含「价格已变化」', orderPriceChanged.body.message.includes('价格已变化'))

// simulateEscrowDeposit：CREATED → IN_ESCROW + escrowTxnNo
const escrowRes = parent.mockSimulateEscrowDeposit(orderNo)
check('simulateEscrowDeposit → 200 / IN_ESCROW', escrowRes.status === 200 && escrowRes.body.data.status === 'IN_ESCROW')
check('escrowTxnNo 已生成', typeof escrowRes.body.data.escrowTxnNo === 'string' && escrowRes.body.data.escrowTxnNo.length > 0)
const orderAfterEscrow = parent.handleMockRequest('GET', `/v1/orders/${orderNo}`)
assertEq('getOrder 回读状态 = IN_ESCROW', orderAfterEscrow.body.data.status, 'IN_ESCROW')
assertEq('getOrder 回读托管流水号一致', orderAfterEscrow.body.data.escrowTxnNo, escrowRes.body.data.escrowTxnNo)
const escrowAgain = parent.mockSimulateEscrowDeposit(orderNo)
check('重复托管入账 → 409', escrowAgain.status === 409)

console.log('== 消课域（订单详情 / 消课确认 / 退费 / 教师收入，T063） ==')

// 托管入账后自动排课：生成 N 节 SCHEDULED 课次（seq 1..N）
const detailAfterEscrow = parent.handleMockRequest('GET', `/v1/orders/${orderNo}`)
const lessonsAfterEscrow = detailAfterEscrow.body.data.lessons
check('托管入账后自动生成 10 节课', Array.isArray(lessonsAfterEscrow) && lessonsAfterEscrow.length === 10)
assertEq(
  '课次 seqNo = 1..N',
  lessonsAfterEscrow.map((l) => l.seqNo),
  [1, 2, 3, 4, 5, 6, 7, 8, 9, 10]
)
check('课次初始状态均为 SCHEDULED', lessonsAfterEscrow.every((l) => l.status === 'SCHEDULED'))
check(
  'lessonNo 齐全且唯一',
  lessonsAfterEscrow.every((l) => typeof l.lessonNo === 'string' && l.lessonNo.length > 0) &&
    new Set(lessonsAfterEscrow.map((l) => l.lessonNo)).size === 10
)
check(
  'confirmDeadline = scheduledStart + 48h',
  lessonsAfterEscrow.every(
    (l) => Date.parse(l.confirmDeadline) - Date.parse(l.scheduledStart) === 48 * 60 * 60 * 1000
  )
)
assertEq('排课后 remainingLessons = packageLessons', detailAfterEscrow.body.data.remainingLessons, 10)
assertEq('排课后 pendingArbitrationLessons = 0', detailAfterEscrow.body.data.pendingArbitrationLessons, 0)

const lesson1No = lessonsAfterEscrow[0].lessonNo
const lesson2No = lessonsAfterEscrow[1].lessonNo

// finishLesson（dev 开关）：SCHEDULED → PENDING_CONFIRM；非本教师课次 → 404
const finishRes = parent.mockFinishLesson(teacherNoSmoke, lesson1No)
check('finishLesson（dev 开关）→ 202 / status=PENDING_CONFIRM', finishRes.status === 202 && finishRes.body.data.status === 'PENDING_CONFIRM')
const finishWrongTeacher = parent.mockFinishLesson('T20260002', lesson2No)
check('非本教师课次完课 → 404', finishWrongTeacher.status === 404)

// confirmLesson：PENDING_CONFIRM → CONFIRMED，consumed=1 / remaining=N-1
const confirmRes = parent.handleMockRequest('POST', `/v1/orders/${orderNo}/lessons/${lesson1No}/confirm`)
check('confirmLesson → 202 / status=CONFIRMED', confirmRes.status === 202 && confirmRes.body.data.status === 'CONFIRMED')
assertEq('确认返回同一 lessonNo', confirmRes.body.data.lessonNo, lesson1No)
const detailAfterConfirm = parent.handleMockRequest('GET', `/v1/orders/${orderNo}`)
assertEq('确认后 consumedLessons = 1', detailAfterConfirm.body.data.consumedLessons, 1)
assertEq('确认后 remainingLessons = N-1', detailAfterConfirm.body.data.remainingLessons, 9)
assertEq('确认后订单状态 = PARTIALLY_CONSUMED', detailAfterConfirm.body.data.status, 'PARTIALLY_CONSUMED')

// 重复确认幂等：同 Lesson 返回、状态不变
const confirmAgain = parent.handleMockRequest('POST', `/v1/orders/${orderNo}/lessons/${lesson1No}/confirm`)
check('重复确认 → 202 幂等受理', confirmAgain.status === 202)
assertEq('重复确认返回同一 Lesson（lessonNo 一致）', confirmAgain.body.data.lessonNo, lesson1No)
assertEq('重复确认状态不变（CONFIRMED）', confirmAgain.body.data.status, 'CONFIRMED')
const detailAfterDup = parent.handleMockRequest('GET', `/v1/orders/${orderNo}`)
assertEq('重复确认后 consumedLessons 仍 = 1', detailAfterDup.body.data.consumedLessons, 1)
assertEq('重复确认后订单状态不变', detailAfterDup.body.data.status, 'PARTIALLY_CONSUMED')

// 非 PENDING_CONFIRM 确认 → 409（SCHEDULED 未完课）
const confirmScheduled = parent.handleMockRequest('POST', `/v1/orders/${orderNo}/lessons/${lesson2No}/confirm`)
check('非 PENDING_CONFIRM 课次确认 → 409', confirmScheduled.status === 409)
check('409 message 含「不允许确认」', confirmScheduled.body.message.includes('不允许确认'))

// requestOrderRefund：amount = 剩余课时 × 单价（consumed 部分不退）
const orderRefundRes = parent.handleMockRequest('POST', `/v1/orders/${orderNo}/refunds`, {
  reasonCode: 'SCHEDULE_CONFLICT',
  note: '时间冲突申请退费'
})
check('requestOrderRefund → 202 / status=PROCESSING', orderRefundRes.status === 202 && orderRefundRes.body.data.status === 'PROCESSING')
assertEq('退款金额 = 剩余 9 × 单价 30000', orderRefundRes.body.data.amount, 270000)
check(
  '返回 refundNo / 预计到账 3 个工作日',
  typeof orderRefundRes.body.data.refundNo === 'string' && orderRefundRes.body.data.refundNo.length > 0 &&
    orderRefundRes.body.data.expectedArrivalDays === 3
)
const snapshotAfterOrderRefund = parent.mockParentSnapshot()
assertEq('mock 立即置订单状态 = REFUNDED', snapshotAfterOrderRefund.orders.find((o) => o.orderNo === orderNo).status, 'REFUNDED')
assertEq('mock 立即置退款记录 = DONE', snapshotAfterOrderRefund.refunds.find((r) => r.orderNo === orderNo).status, 'DONE')
const detailAfterRefund = parent.handleMockRequest('GET', `/v1/orders/${orderNo}`)
assertEq('退费后 remainingLessons = 0（未消课全额退）', detailAfterRefund.body.data.remainingLessons, 0)
assertEq('退费后 consumedLessons 保持 1（已消不退）', detailAfterRefund.body.data.consumedLessons, 1)
check(
  '退费后未消课课次全部置 CANCELED',
  detailAfterRefund.body.data.lessons.filter((l) => l.seqNo > 1).every((l) => l.status === 'CANCELED')
)
const orderRefundAgain = parent.handleMockRequest('POST', `/v1/orders/${orderNo}/refunds`, { reasonCode: 'OTHER' })
check('重复退费 → 409', orderRefundAgain.status === 409)
const refundBadReason = parent.handleMockRequest('POST', `/v1/orders/${orderNo}/refunds`, { reasonCode: 'NOT_A_CODE' })
check('reasonCode 非法 → 422', refundBadReason.status === 422 && refundBadReason.body.code === 42200)

// listTeacherLessons：教师视角课次（学生昵称 + 未成年人脱敏字段）
const teacherLessonsRes = parent.handleMockRequest('GET', '/v1/teacher/lessons')
check('listTeacherLessons → 200', teacherLessonsRes.status === 200)
const teacherLesson0 = teacherLessonsRes.body.data[0]
check(
  '课次含 orderNo/status/confirmDeadline/studentNickname',
  typeof teacherLesson0.orderNo === 'string' &&
    typeof teacherLesson0.status === 'string' &&
    typeof teacherLesson0.confirmDeadline === 'string' &&
    typeof teacherLesson0.studentNickname === 'string'
)
assertEq('未成年人 studentMinorFlag = true', teacherLesson0.studentMinorFlag, true)
assertEq('未成年人 maskedFields 脱敏学生实名', teacherLesson0.maskedFields, ['studentRealName'])

// listEarnings：已确认课次生成台账（gross / platformFee 12% / net 三项分列）
const earningsRes = parent.handleMockRequest('GET', '/v1/teacher/earnings')
check('listEarnings → 200', earningsRes.status === 200)
const earningsData = earningsRes.body.data
assertEq('台账行数 = 已确认课次数（1）', earningsData.items.length, 1)
const ledger = earningsData.items[0]
assertEq('grossAmount = 订单单价（30000）', ledger.grossAmount, 30000)
assertEq('platformFee = unitPrice × 12%', ledger.platformFee, 3600)
assertEq('netAmount = gross − fee（26400）', ledger.netAmount, 26400)
check(
  '台账三项分列（grossAmount/platformFee/netAmount 均为独立数值字段）',
  typeof ledger.grossAmount === 'number' && typeof ledger.platformFee === 'number' && typeof ledger.netAmount === 'number'
)
assertEq('periodNetTotal = ΣnetAmount', earningsData.periodNetTotal, earningsData.items.reduce((sum, item) => sum + item.netAmount, 0))
check('settledAt 已记录（家长确认时间）', typeof ledger.settledAt === 'string' && ledger.settledAt.length > 0)

console.log('== 双评与信用积分（T072） ==')

// 代评开关：学生 <12 岁出现
check('学生 11 岁 → 显示家长代评开关', proxyMod.shouldShowProxySwitch(11) === true)
check('学生 12 岁 → 不显示代评开关', proxyMod.shouldShowProxySwitch(12) === false)
check('年龄缺失 → 不显示代评开关', proxyMod.shouldShowProxySwitch(undefined) === false)

// 信用页纯逻辑：来源映射 / 权益标签 / 可兑换判断
assertEq(
  '积分来源标签映射（事件 → 可读文案 + 增减分值）',
  creditMod
    .buildCreditSources([
      { eventType: 'LESSON_DONE', sourceNo: 'L1', delta: 10, occurredAt: '2026-11-02T10:00:00Z' }
    ])
    .map((s) => [s.label, s.delta]),
  [['完成课次', 10]]
)
assertEq('权益类型标签 FEE_TIER = 费率档位', creditMod.creditItemLabel('FEE_TIER'), '费率档位')

// mock 信用接口：白名单 / 余额 / 同类唯一 / 来源明细
mock.mockResetCredit()
const creditList = mock.handleMockRequest('GET', '/v1/teacher/credit/redemptions')
check('GET credit/redemptions → 200', creditList.status === 200)
assertEq(
  '可兑换权益恰为三类',
  creditList.body.data.items.map((item) => item.itemType).sort(),
  ['EXPOSURE_QUOTA', 'FEE_TIER', 'PRIORITY_BOOST']
)
assertEq('初始可用积分 = 600', creditList.body.data.availablePoints, 600)
check('canRedeem(EXPOSURE_QUOTA) = true', creditMod.canRedeem(creditList.body.data, 'EXPOSURE_QUOTA') === true)

const creditSourcesRes = mock.handleMockRequest('GET', '/v1/teacher/credit/sources')
check(
  'GET credit/sources → 200 且含每笔来源',
  creditSourcesRes.status === 200 && creditSourcesRes.body.data.length >= 3
)
check(
  '来源含正向与负向分值',
  creditSourcesRes.body.data.some((item) => item.delta > 0) &&
    creditSourcesRes.body.data.some((item) => item.delta < 0)
)

const cashRes = mock.handleMockRequest('POST', '/v1/teacher/credit/redemptions', { itemType: 'CASH' })
check(
  '兑换 CASH → 422 / code=CREDIT_ITEM_NOT_ALLOWED',
  cashRes.status === 422 && cashRes.body.code === 'CREDIT_ITEM_NOT_ALLOWED'
)

const redeemRes = mock.handleMockRequest('POST', '/v1/teacher/credit/redemptions', {
  itemType: 'EXPOSURE_QUOTA'
})
check(
  '兑换曝光配额 → 201',
  redeemRes.status === 201 && redeemRes.body.data.itemType === 'EXPOSURE_QUOTA'
)
assertEq('兑换后剩余积分 = 600 − 100', redeemRes.body.data.remainingPoints, 500)

const dupRes = mock.handleMockRequest('POST', '/v1/teacher/credit/redemptions', {
  itemType: 'EXPOSURE_QUOTA'
})
check(
  '同类权益重复兑换 → 409 / code=CREDIT_ITEM_ACTIVE',
  dupRes.status === 409 && dupRes.body.code === 'CREDIT_ITEM_ACTIVE'
)

const listAfterRedeem = mock.handleMockRequest('GET', '/v1/teacher/credit/redemptions')
assertEq('兑换记录数 = 1', listAfterRedeem.body.data.history.length, 1)
assertEq('余额回读 = 500', listAfterRedeem.body.data.availablePoints, 500)
check(
  'redeemable 对已生效权益返回 false',
  creditMod.redeemable(listAfterRedeem.body.data, 'EXPOSURE_QUOTA') === false
)
mock.mockResetCredit()

console.log('== 线下与安全（T083） ==')

// 求助按钮二次确认：IDLE 不能触发，点击一次进入 CONFIRMING 才可触发
check('求助按钮初始不可触发', sosMod.canTriggerSos('IDLE') === false)
check('首次点击进入确认态', sosMod.toggleSosConfirm('IDLE') === 'CONFIRMING')
check('确认态可触发求助', sosMod.canTriggerSos('CONFIRMING') === true)

// 首访未开启行程共享 → 打卡 409
const checkinBlocked = parent.handleLessonDomainRequest(
  'POST',
  `/v1/teacher/lessons/${lesson1No}/checkin`,
  { latitude: 39.9042, longitude: 116.4074, firstVisit: true }
)
check(
  '首访未开启行程共享 → 409 / code=TRIP_SHARE_REQUIRED',
  checkinBlocked.status === 409 && checkinBlocked.body.code === 'TRIP_SHARE_REQUIRED'
)

// 家长端初始行程：未开启
const tripBefore = parent.handleMockRequest('GET', `/v1/parent/lessons/${lesson1No}/trip`)
assertEq('家长端初始 tripShared = false', tripBefore.body.data.tripShared, false)
assertEq('家长端初始 etaMinutes = null', tripBefore.body.data.etaMinutes, null)

// 教师开启行程共享 → 家长端可见预计到达时间
const shareOn = parent.handleLessonDomainRequest(
  'POST',
  '/v1/teacher/safety/trip-share',
  { lessonNo: lesson1No, enabled: true }
)
check('教师开启行程共享 → 200 / tripShared=true', shareOn.status === 200 && shareOn.body.data.tripShared === true)
const tripAfter = parent.handleMockRequest('GET', `/v1/parent/lessons/${lesson1No}/trip`)
assertEq('家长端可见 tripShared = true', tripAfter.body.data.tripShared, true)
assertEq('家长端可见预计到达 15 分钟', tripAfter.body.data.etaMinutes, 15)

// 开启后可正常打卡（含时间与坐标结果）
const checkinOk = parent.handleLessonDomainRequest(
  'POST',
  `/v1/teacher/lessons/${lesson1No}/checkin`,
  { latitude: 39.9042, longitude: 116.4074, firstVisit: true }
)
check(
  '开启行程共享后打卡 → 200 / withinRadius=true',
  checkinOk.status === 200 && checkinOk.body.data.withinRadius === true
)
check('打卡返回 checkinAt', typeof checkinOk.body.data.checkinAt === 'string' && checkinOk.body.data.checkinAt.length > 0)

// 一键求助：双通道通知 + 5 分钟内合并同一单号
const sosRes = parent.handleLessonDomainRequest(
  'POST',
  '/v1/teacher/safety/sos',
  { lessonNo: lesson1No, latitude: 39.9042, longitude: 116.4074 }
)
check(
  'SOS → 202 / notifiedGuardian=true / notifiedOps=true',
  sosRes.status === 202 &&
    sosRes.body.data.notifiedGuardian === true &&
    sosRes.body.data.notifiedOps === true
)
check('SOS 返回 triggeredAt 与 sosNo', typeof sosRes.body.data.triggeredAt === 'string' && typeof sosRes.body.data.sosNo === 'string')
const sosAgain = parent.handleLessonDomainRequest(
  'POST',
  '/v1/teacher/safety/sos',
  { lessonNo: lesson1No, latitude: 39.9042, longitude: 116.4074 }
)
assertEq('5 分钟内重复 SOS 合并同一单号', sosAgain.body.data.sosNo, sosRes.body.data.sosNo)
const sosBadCoords = parent.handleLessonDomainRequest(
  'POST',
  '/v1/teacher/safety/sos',
  { lessonNo: lesson1No }
)
check('SOS 缺坐标 → 422', sosBadCoords.status === 422 && sosBadCoords.body.code === 42200)

console.log('== 运营端（T095：四个列表 + 处置理由必填） ==')

const ops = await import(pathToFileURL(path.join(outDir, 'mockOpsBackend.js')).href)
const opsAction = await import(pathToFileURL(path.join(outDir, 'opsAction.js')).href)

// 纯校验逻辑：理由必填、冻结/清退双人复核
assertEq('缺少目标 → 请选择处置对象',
  opsAction.validateAction({ targetNo: '', actionType: 'DOWNWEIGHT', reason: 'x' }), '请选择处置对象')
assertEq('缺少理由 → 处置必须填写理由',
  opsAction.validateAction({ targetNo: 'T001', actionType: 'FREEZE', reason: '  ' }), '处置必须填写理由')
check('理由为空不可提交', opsAction.canSubmitAction({ targetNo: 'T001', actionType: 'DOWNWEIGHT', reason: '' }) === false)
check('理由与目标齐全可提交',
  opsAction.canSubmitAction({ targetNo: 'T001', actionType: 'DOWNWEIGHT', reason: '刷分' }) === true)
check('冻结需双人复核', opsAction.requiresDualReview('FREEZE') === true)
check('降权无需双人复核', opsAction.requiresDualReview('DOWNWEIGHT') === false)

// 四个列表可打开
ops.mockResetOps()
const opsTeachers = ops.handleOpsMockRequest('GET', '/v1/ops/teachers/pending')
check('待审资质列表可打开（≥2 条）', opsTeachers.status === 200 && opsTeachers.body.data.items.length >= 2)
const opsReviews = ops.handleOpsMockRequest('GET', '/v1/ops/reviews/anomalies')
check('异常评价列表可打开（≥1 条）', opsReviews.status === 200 && opsReviews.body.data.items.length >= 1)
const opsDisputes = ops.handleOpsMockRequest('GET', '/v1/ops/disputes')
check('纠纷工单列表可打开（≥1 条）', opsDisputes.status === 200 && opsDisputes.body.data.items.length >= 1)
const opsActionsBefore = ops.handleOpsMockRequest('GET', '/v1/ops/actions')
check('处置记录列表可打开（≥1 条）', opsActionsBefore.status === 200 && opsActionsBefore.body.data.items.length >= 1)

// 处置必须填写理由
const opsNoReason = ops.handleOpsMockRequest('POST', '/v1/ops/actions', {
  targetNo: 'T20260009', actionType: 'FREEZE', reason: '   '
})
check('处置理由为空 → 400 / code=40000', opsNoReason.status === 400 && opsNoReason.body.code === 40000)

// 冻结提交 → 待双人复核；降权 → 立即生效
const opsFreeze = ops.handleOpsMockRequest('POST', '/v1/ops/actions', {
  targetNo: 'T20260009', actionType: 'FREEZE', reason: '多次骚扰家长'
})
check('冻结处置 → 201 / PENDING_REVIEW', opsFreeze.status === 201 && opsFreeze.body.data.status === 'PENDING_REVIEW')
const opsDownweight = ops.handleOpsMockRequest('POST', '/v1/ops/actions', {
  targetNo: 'T20260010', actionType: 'DOWNWEIGHT', reason: '异常评分集中'
})
check('降权处置 → 201 / APPROVED', opsDownweight.status === 201 && opsDownweight.body.data.status === 'APPROVED')
const opsActionsAfter = ops.handleOpsMockRequest('GET', '/v1/ops/actions')
assertEq('处置记录累计 +2', opsActionsAfter.body.data.items.length, opsActionsBefore.body.data.items.length + 2)
ops.mockResetOps()

rmSync(outDir, { recursive: true, force: true })

if (failures.length > 0) {
  console.error(`\n冒烟失败：${failures.length} 项断言未通过`)
  process.exit(1)
}
console.log(`\n冒烟通过：共 ${passed} 项断言全部通过`)
