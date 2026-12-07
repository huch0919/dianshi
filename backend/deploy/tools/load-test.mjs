/**
 * T096 峰值压测：匹配接口 50 QPS 与消课确认 50 QPS，输出 p50/p95/p99。
 *
 * 前置：Compose 五容器 healthy；platform-bootstrap 已在 127.0.0.1:8080 启动（MQ_ENABLED=true）；
 *      python 可 import pymysql（SQL 数据准备）。
 * 用法：node backend/deploy/tools/load-test.mjs [--qps 50] [--seconds 10]
 */
import { createHmac, randomUUID } from 'node:crypto'
import { spawnSync } from 'node:child_process'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const here = path.dirname(fileURLToPath(import.meta.url))
const API = process.env.API ?? 'http://127.0.0.1:8080'
const ESCROW_SECRET = process.env.ESCROW_SECRET ?? 'dianshi-escrow-dev-secret-0123456789abcdef'
const args = process.argv.slice(2)
const qps = Number(process.env.QPS ?? readArg('--qps', 50))
const seconds = Number(process.env.SECONDS ?? readArg('--seconds', 10))

function readArg(name, fallback) {
  const index = args.indexOf(name)
  return index >= 0 ? args[index + 1] : fallback
}

function mysql(sql, database = 'ds_domain') {
  const result = spawnSync('python', [path.join(here, 'mysql-query.py'), database, sql], {
    encoding: 'utf8'
  })
  if (result.status !== 0) {
    throw new Error(`SQL 失败：${result.stderr || result.stdout}`)
  }
  return result.stdout.trim()
}

async function call(method, urlPath, token, body, extraHeaders = {}) {
  const headers = { Accept: 'application/json', ...extraHeaders }
  if (token) headers.Authorization = `Bearer ${token}`
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json'
    headers['Idempotency-Key'] = randomUUID()
  }
  const response = await fetch(`${API}${urlPath}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body)
  })
  const text = await response.text()
  let payload = null
  try {
    payload = JSON.parse(text)
  } catch {
    payload = text
  }
  return { status: response.status, body: payload }
}

async function token(username, role) {
  const res = await call('POST', '/v1/auth/token', null, { username, role })
  if (res.status !== 200) throw new Error(`登录失败 ${role}: ${res.status} ${JSON.stringify(res.body)}`)
  return res.body.token
}

async function prepare() {
  const stamp = Date.now()
  const guardianToken = await token(`load-guardian-${stamp}`, 'GUARDIAN')
  const opsToken = await token(`load-ops-${stamp}`, 'OPS')

  let teacherToken = null
  let teacherNo = null
  for (let i = 1; i <= 3; i += 1) {
    const token_i = await token(`load-teacher-${stamp}-${i}`, 'TEACHER')
    const application = await call('POST', '/v1/teacher/applications', token_i, {
      realNameRef: `PR-LOAD-${stamp}-${i}`,
      certificates: [
        { type: 'TEACHER_QUALIFICATION', certNo: `CQ-LOAD-${stamp}-${i}`, issuedAt: '2020-07-01', expireAt: '2030-07-01' }
      ],
      education: '本科·美术',
      teachYears: 5
    })
    if (application.status !== 201) throw new Error(`入驻失败：${JSON.stringify(application.body)}`)
    const profile = await call('GET', '/v1/teacher/profile', token_i)
    const no = profile.body.data.teacherNo
    const price = 18000 + i * 1000
    mysql(
      `UPDATE teacher SET subject_codes=JSON_ARRAY('ART'), grade_band='JUNIOR', price_per_lesson=${price}, ` +
        `online_enabled=1, availability=JSON_ARRAY(JSON_OBJECT('dayOfWeek',6,'startTime','09:00','endTime','11:00')), ` +
        `base_location=ST_SRID(Point(${116.4074 + i * 0.002}, 39.9042), 4326), radius_m=5000 WHERE teacher_no='${no}';`
    )
    const approve = await call(
      'POST',
      `/v1/ops/verify/applications/${application.body.data.applicationNo}/approve`,
      opsToken,
      {}
    )
    if (approve.status !== 200) throw new Error(`审核失败：${JSON.stringify(approve.body)}`)
    if (i === 1) {
      teacherToken = token_i
      teacherNo = no
    }
  }

  const demand = await call('POST', '/v1/demands', guardianToken, {
    studentNo: `ST-LOAD-${stamp}`,
    gradeBand: 'JUNIOR',
    weakSubjects: ['ART'],
    personalityTags: ['耐心'],
    learningGoal: '美术兴趣培养',
    budgetMin: 10000,
    budgetMax: 30000,
    timeSlots: [{ dayOfWeek: 6, startTime: '09:00', endTime: '11:00' }],
    mode: 'ONLINE',
    guardianConsent: { confirmed: true, policyVersion: 'v1.0', channel: 'APP' }
  })
  if (demand.status !== 201) throw new Error(`建档失败：${JSON.stringify(demand.body)}`)
  const demandNo = demand.body.data.demandNo

  const order = await call('POST', '/v1/orders', guardianToken, {
    demandNo,
    teacherNo,
    packageLessons: 8,
    expectedUnitPrice: 19000
  })
  if (order.status !== 201) throw new Error(`下单失败：${JSON.stringify(order.body)}`)
  const orderNo = order.body.data.orderNo
  const total = order.body.data.totalAmount

  const callbackBody = JSON.stringify({
    eventType: 'DEPOSIT',
    status: 'SUCCESS',
    escrowTxnNo: `ESC-LOAD-${stamp}`,
    orderNo,
    amountCents: total,
    currency: 'CNY',
    occurredAt: new Date().toISOString()
  })
  const t = Math.floor(Date.now() / 1000)
  const nonce = randomUUID().replaceAll('-', '')
  const signature = createHmac('sha256', ESCROW_SECRET)
    .update(`${t}.${nonce}.${callbackBody}`)
    .digest('hex')
  const callback = await fetch(`${API}/internal/escrow/deposit-callback`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'X-Escrow-Signature': `t=${t},n=${nonce},v1=${signature}`
    },
    body: callbackBody
  })
  if (!callback.ok) throw new Error(`托管回调失败：${callback.status}`)

  // 等待 MQ 事件驱动 IN_ESCROW 并排课
  let lessons = []
  for (let i = 0; i < 40; i++) {
    const detail = await call('GET', `/v1/orders/${orderNo}`, guardianToken)
    lessons = detail.body?.data?.lessons ?? []
    if (lessons.length > 0) break
    await sleep(250)
  }
  if (lessons.length === 0) throw new Error('排课未生成')
  const lessonNo = lessons[0].lessonNo
  const finish = await call('POST', `/v1/teacher/lessons/${lessonNo}/finish`, teacherToken, {})
  if (finish.status !== 202) throw new Error(`完课失败：${JSON.stringify(finish.body)}`)

  const match = await call('POST', '/v1/matches', guardianToken, { demandNo, limit: 5 })
  if (match.status !== 200) throw new Error(`匹配失败：${JSON.stringify(match.body)}`)

  return { guardianToken, teacherToken, demandNo, orderNo, lessonNo }
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

async function load(name, fn) {
  const total = qps * seconds
  const latencies = []
  let failures = 0
  const startedAt = Date.now()
  const workers = Array.from({ length: qps }, async (_, worker) => {
    const count = Math.ceil(total / qps)
    for (let i = 0; i < count; i += 1) {
      const due = startedAt + ((worker + i * qps) * 1000) / qps
      const wait = due - Date.now()
      if (wait > 0) await sleep(wait)
      const begin = performance.now()
      try {
        await fn()
      } catch {
        failures += 1
      }
      latencies.push(performance.now() - begin)
    }
  })
  await Promise.all(workers)
  latencies.sort((a, b) => a - b)
  const pick = (p) => latencies[Math.min(latencies.length - 1, Math.floor(latencies.length * p))]
  const summary = {
    name,
    requests: latencies.length,
    failures,
    qps: Number((latencies.length / ((Date.now() - startedAt) / 1000)).toFixed(1)),
    p50: Number(pick(0.5).toFixed(1)),
    p95: Number(pick(0.95).toFixed(1)),
    p99: Number(pick(0.99).toFixed(1))
  }
  console.log(JSON.stringify(summary))
  return summary
}

const context = await prepare()
console.log(`setup done: demand=${context.demandNo} order=${context.orderNo} lesson=${context.lessonNo}`)

const matchSummary = await load('match', async () => {
  const res = await call('POST', '/v1/matches', context.guardianToken, {
    demandNo: context.demandNo,
    limit: 5
  })
  if (res.status !== 200) throw new Error(`match ${res.status}`)
})

const confirmSummary = await load('confirm', async () => {
  const res = await call(
    'POST',
    `/v1/orders/${context.orderNo}/lessons/${context.lessonNo}/confirm`,
    context.guardianToken,
    {}
  )
  if (res.status !== 202 && res.status !== 200) throw new Error(`confirm ${res.status}`)
})

const ok = matchSummary.p95 <= 800 && confirmSummary.p95 <= 300
console.log(`RESULT ${ok ? 'PASS' : 'FAIL'} match.p95<=800 confirm.p95<=300`)
process.exit(ok ? 0 : 1)
