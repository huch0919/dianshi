/**
 * 轻量内存缓存（T077）：首屏关键接口的短 TTL 复用，避免页面往返时重复串行请求（目标首屏 ≤1s）。
 *
 * 约束：
 * - 只在单次小程序运行期内缓存，退后台/重进不持久化；
 * - TTL 宜短（10–60 秒），写操作成功后由调用方 invalidate，避免展示过期状态；
 * - 失败不缓存：loader 抛错时直接向上抛，调用方按既有错误态处理。
 */
interface CacheEntry<T> {
  value: T
  expiresAt: number
}

const store = new Map<string, CacheEntry<unknown>>()

/** 取缓存值；未命中或过期时执行 loader 并写入缓存 */
export async function cached<T>(key: string, ttlMs: number, loader: () => Promise<T>): Promise<T> {
  const now = Date.now()
  const hit = store.get(key) as CacheEntry<T> | undefined
  if (hit && hit.expiresAt > now) {
    return hit.value
  }
  const value = await loader()
  store.set(key, { value, expiresAt: now + ttlMs })
  return value
}

/** 精确失效（写操作成功后调用） */
export function invalidate(key: string): void {
  store.delete(key)
}

/** 按前缀批量失效（如 'demands:' 覆盖所有需求相关派生数据） */
export function invalidatePrefix(prefix: string): void {
  for (const key of store.keys()) {
    if (key.startsWith(prefix)) {
      store.delete(key)
    }
  }
}

/** 清空全部缓存（退出登录时调用，避免下一个账号读到上一个账号的数据） */
export function clearCache(): void {
  store.clear()
}
