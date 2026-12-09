/**
 * 幂等键生成（core/uuid.ts）单测：纯逻辑，不依赖微信运行时与网络。
 * 断言内容对应契约对 `Idempotency-Key` 的要求：UUID v4 形态、长度 ≤96、多次调用不重复。
 */
import { newIdempotencyKey, uuidv4 } from '../../src/core/uuid'

/** RFC 4122 v4 形式：8-4-4-4-12 且 version 位为 4、variant 位为 8/9/a/b */
const UUID_V4 = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

describe('core/uuid', () => {
  it('生成符合 RFC 4122 v4 格式的字符串', () => {
    for (let i = 0; i < 200; i += 1) {
      expect(uuidv4()).toMatch(UUID_V4)
    }
  })

  it('长度固定 36，满足契约 Idempotency-Key maxLength 96', () => {
    const key = newIdempotencyKey()
    expect(key).toHaveLength(36)
    expect(key.length).toBeLessThanOrEqual(96)
  })

  it('多次调用不重复（写操作重试各自唯一，页面复用时才共享）', () => {
    const keys = new Set<string>()
    for (let i = 0; i < 1000; i += 1) {
      keys.add(newIdempotencyKey())
    }
    expect(keys.size).toBe(1000)
  })

  it('newIdempotencyKey 与 uuidv4 同格式', () => {
    expect(newIdempotencyKey()).toMatch(UUID_V4)
  })
})
