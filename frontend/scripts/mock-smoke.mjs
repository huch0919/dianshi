/**
 * Mock 状态机 + 页面状态映射 纯逻辑冒烟脚本（node 运行，无需浏览器）。
 * 通过 esbuild 将真实 TS 源码打包为 ESM 后在内存中执行断言：
 *   提交 → PENDING →（dev 开关 approve）→ APPROVED，以及 REJECTED / EXPIRED / 409 守卫 / 状态映射。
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
    { in: 'src/modules/teacher/onboarding/status.ts', out: 'status' }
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

rmSync(outDir, { recursive: true, force: true })

if (failures.length > 0) {
  console.error(`\n冒烟失败：${failures.length} 项断言未通过`)
  process.exit(1)
}
console.log(`\n冒烟通过：共 ${passed} 项断言全部通过`)
