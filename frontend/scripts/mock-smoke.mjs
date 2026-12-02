/**
 * Mock 状态机 + 页面状态映射 纯逻辑冒烟脚本（node 运行，无需浏览器）。
 * 通过 esbuild 将真实 TS 源码打包为 ESM 后在内存中执行断言：
 * - 教师端：提交 → PENDING →（dev 开关 approve）→ APPROVED，以及 REJECTED / EXPIRED / 409 守卫 / 状态映射
 * - 家长端：未成年人授权守卫（422/42200）→ 建档版本（updateDemand version+1）→ 匹配六特征打分
 *   （Σcontribution=totalScore）→ 追问与首次一致 → 候选不足 409 + 放宽建议 → 一键放宽重匹配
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
    { in: 'src/modules/parent/matching/relax.ts', out: 'relax' }
  ],
  outdir: outDir,
  bundle: true,
  format: 'esm',
  platform: 'node',
  logLevel: 'silent'
})

const mock = await import(pathToFileURL(path.join(outDir, 'mockTeacherBackend.js')).href)
const statusMod = await import(pathToFileURL(path.join(outDir, 'status.js')).href)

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

rmSync(outDir, { recursive: true, force: true })

if (failures.length > 0) {
  console.error(`\n冒烟失败：${failures.length} 项断言未通过`)
  process.exit(1)
}
console.log(`\n冒烟通过：共 ${passed} 项断言全部通过`)
