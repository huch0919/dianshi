/**
 * 纯逻辑工具：UUID v4 与幂等键生成。
 * 单独成文件的原因：`http.ts` 依赖 `@tarojs/taro`，而本文件零依赖，
 * 便于在 Node 环境的单元测试里直接断言幂等键格式（tests/core/uuid.test.ts）。
 * 平台红线：所有写操作 MUST 携带 `Idempotency-Key`（specs/001 基线契约与 mobile-api.yaml 一致）。
 */

/** 半字节字符表 */
const HEX_DIGITS = '0123456789abcdef'

/**
 * 取一个 [0, max) 区间的随机整数。
 * 小程序端不保证有 `crypto.getRandomValues`，这里用 Math.random；
 * 幂等键只需「本次请求唯一」，不是安全令牌，因此可接受。
 */
function randomInt(max: number): number {
  return Math.floor(Math.random() * max)
}

/**
 * 生成 RFC 4122 版本的 UUID v4 字符串（8-4-4-4-12，共 36 字符）。
 * 同时满足契约对 `Idempotency-Key` 的长度约束（maxLength 96）。
 */
export function uuidv4(): string {
  let out = ''
  for (let i = 0; i < 36; i += 1) {
    if (i === 8 || i === 13 || i === 18 || i === 23) {
      out += '-'
    } else if (i === 14) {
      out += '4' // version 位固定为 4
    } else if (i === 19) {
      // variant 位取 8/9/a/b 之一
      out += HEX_DIGITS[(randomInt(4) + 8) % 16]
    } else {
      out += HEX_DIGITS[randomInt(16)]
    }
  }
  return out
}

/**
 * 生成一次写操作的幂等键。
 * 形如 `<uuid>`；同一业务动作重试（例如超时后的「再试一次」）MUST 复用同一个键，
 * 由调用方（页面层）持有并重复传入，`http.ts` 只在缺省时调用本函数。
 */
export function newIdempotencyKey(): string {
  return uuidv4()
}
