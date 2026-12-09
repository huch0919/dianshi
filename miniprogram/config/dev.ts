/**
 * 开发环境构建覆盖（由 config/index.ts 按 NODE_ENV 合并；`npm run dev:weapp` 走这里）。
 *
 * 后端地址优先级（最终都注入为业务代码里的 process.env.TARO_APP_API_BASE）：
 * 1. miniprogram/.env 里的 `TARO_APP_API_BASE`（Taro CLI 自带 dotenv 解析，TARO_APP_ 前缀自动注入，优先级最高）；
 * 2. 构建 shell 环境变量 `DIANSHI_API_BASE`（本文件读取，见 quickstart.md 第 4 节）；
 * 3. 缺省 http://localhost:8080（微信开发者工具勾选「不校验合法域名」即可直连本地后端）。
 *
 * ⚠️ 本文件 MUST NOT 写入任何密钥：AppSecret 只在服务端（见 .env.example 安全说明）。
 */
import { resolveApiBase, resolveTelemetryUrl, resolveWechatPayEnabled } from './env'

const apiBase = resolveApiBase()

export default {
  env: {
    NODE_ENV: '"development"',
    // 以字符串字面量注入业务代码；.env 中同名键会覆盖此默认值
    TARO_APP_API_BASE: JSON.stringify(apiBase),
    // R1 合入闸门：支付入口默认关闭，仅在显式配置时打开
    TARO_APP_WECHAT_PAY_ENABLED: JSON.stringify(resolveWechatPayEnabled() ? 'true' : 'false'),
    // T077 崩溃/白屏埋点上报地址（空 = 只本地缓冲）
    TARO_APP_TELEMETRY_URL: JSON.stringify(resolveTelemetryUrl()),
  },
  defineConstants: {},
  mini: {},
}
