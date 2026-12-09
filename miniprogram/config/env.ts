/**
 * 构建期 .env 读取（零依赖的极简解析）。
 *
 * 背景：Taro CLI 自带的 dotenv 解析只注入 `TARO_APP_` 前缀的键（@tarojs/helper dotenvParse），
 * 而本工程的契约约定用 `DIANSHI_API_BASE` 表达「后端地址」（见 .env.example 与 quickstart.md 第 4 节）。
 * 因此这里在 config 求值前自行读取 `miniprogram/.env`（以及 `.env.local` 覆盖），
 * 已存在的 shell/CI 环境变量优先级更高（不被 .env 覆盖）。
 *
 * ⚠️ 只允许读取非敏感变量；AppSecret MUST NOT 出现在前端工程的任何 env 文件中。
 */
import fs from 'fs'
import path from 'path'

/** 按顺序读取的 env 文件（后者覆盖前者） */
const ENV_FILES = ['.env', '.env.local']

/** 已被解析过的结果（config/dev.ts、config/prod.ts 只会各调用一次，成本可忽略） */
let loaded = false

/** 逐行解析 KEY=VALUE，忽略空行与 # 注释，去掉值两侧的引号 */
function parseEnvLine(line: string): [string, string] | null {
  const text = line.trim()
  if (!text || text.startsWith('#')) return null
  const eq = text.indexOf('=')
  if (eq <= 0) return null
  const key = text.slice(0, eq).trim()
  let value = text.slice(eq + 1).trim()
  if (
    (value.startsWith('"') && value.endsWith('"') && value.length >= 2) ||
    (value.startsWith("'") && value.endsWith("'") && value.length >= 2)
  ) {
    value = value.slice(1, -1)
  }
  return [key, value]
}

/** 读取 .env* 到 process.env（不覆盖已存在的变量） */
export function loadDotEnv(): void {
  if (loaded) return
  loaded = true
  const root = path.resolve(__dirname, '..')
  for (const file of ENV_FILES) {
    const fullPath = path.join(root, file)
    if (!fs.existsSync(fullPath)) continue
    const content = fs.readFileSync(fullPath, 'utf8')
    for (const line of content.split(/\r?\n/)) {
      const parsed = parseEnvLine(line)
      if (!parsed) continue
      const [key, value] = parsed
      if (process.env[key] === undefined) {
        process.env[key] = value
      }
    }
  }
}

/** 后端 API 基址：shell/CI 变量 > .env > 默认本地地址 */
export function resolveApiBase(): string {
  loadDotEnv()
  return process.env.DIANSHI_API_BASE || 'http://localhost:8080'
}

/** 微信 AppID（仅用于写入构建产物 project.config.json，不参与业务逻辑） */
export function resolveWechatAppId(): string | undefined {
  loadDotEnv()
  return process.env.DIANSHI_WECHAT_APPID || process.env.TARO_APP_ID || undefined
}

/**
 * 微信支付入托管总开关（R1 合入闸门），默认 false。
 * 只有显式设置 `DIANSHI_WECHAT_PAY_ENABLED=true` 才会打开下单页的支付入口；
 * 打开也不意味着已实现支付流程（本工程 MUST NOT 调用 wechat-pay-params）。
 */
export function resolveWechatPayEnabled(): boolean {
  loadDotEnv()
  return process.env.DIANSHI_WECHAT_PAY_ENABLED === 'true'
}

/**
 * 崩溃/白屏埋点上报地址（T077），默认空 = 只本地缓冲不对外发送。
 * 上报体只含会话/页面/错误摘要，不含个人信息。
 */
export function resolveTelemetryUrl(): string {
  loadDotEnv()
  return process.env.DIANSHI_TELEMETRY_URL || ''
}
