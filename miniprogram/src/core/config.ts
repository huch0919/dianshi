/**
 * 运行时配置：后端 API 基址。
 * 优先级：编译期注入的 process.env.TARO_APP_API_BASE（config/dev.ts、config/prod.ts 由
 * DIANSHI_API_BASE 生成）→ 回落本地 http://localhost:8080（微信开发者工具默认关域名校验）。
 * 注意：本文件 MUST NOT 出现任何密钥；AppSecret 只在服务端（contracts/mobile-api.yaml 说明）。
 */

/** 后端本地默认地址（与 quickstart.md 第 3 节的 8080 端口一致） */
export const DEFAULT_API_BASE = 'http://localhost:8080'

/** 去掉结尾多余的斜杠，避免拼出 `//v1/...` */
function normalizeBase(raw: string): string {
  const trimmed = raw.trim()
  return trimmed.endsWith('/') ? trimmed.slice(0, -1) : trimmed
}

/** 后端 API 基址（不含 /v1 前缀） */
export const API_BASE_URL: string = normalizeBase(process.env.TARO_APP_API_BASE || DEFAULT_API_BASE)

/** 单次请求超时（毫秒）：对齐 spec Edge Cases「超时给出可重试反馈」 */
export const REQUEST_TIMEOUT_MS = 15000

/**
 * 微信支付入托管总开关（R1 合入闸门），默认关闭。
 * 由构建期 `DIANSHI_WECHAT_PAY_ENABLED=true` 注入；关闭时下单页支付按钮必须置灰，
 * 并如实提示可改用既有网页端/客服完成支付（MUST NOT 调用 wechat-pay-params）。
 */
export const WECHAT_PAY_ENABLED: boolean = process.env.TARO_APP_WECHAT_PAY_ENABLED === 'true'
