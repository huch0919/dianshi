/**
 * 生产环境构建覆盖（`npm run build:weapp` 走这里）。
 * 真机必须使用 HTTPS 且已在微信公众平台配置 request 合法域名；
 * DIANSHI_API_BASE 未显式设置时回落本地地址（仅自检用，正式发布 MUST 显式设置）。
 * 同 dev：`.env` 里写 `TARO_APP_API_BASE` 优先级更高（Taro CLI 自动注入）。
 */
import { resolveApiBase, resolveTelemetryUrl, resolveWechatPayEnabled } from './env'

const apiBase = resolveApiBase()

export default {
  env: {
    NODE_ENV: '"production"',
    TARO_APP_API_BASE: JSON.stringify(apiBase),
    // R1 合入闸门：支付入口默认关闭，仅在显式配置时打开
    TARO_APP_WECHAT_PAY_ENABLED: JSON.stringify(resolveWechatPayEnabled() ? 'true' : 'false'),
    // T077 崩溃/白屏埋点上报地址（空 = 只本地缓冲）
    TARO_APP_TELEMETRY_URL: JSON.stringify(resolveTelemetryUrl()),
  },
  defineConstants: {},
  mini: {},
}
