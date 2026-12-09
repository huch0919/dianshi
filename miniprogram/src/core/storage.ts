/**
 * 本地存储小封装：登录态（token / role / accountNo）与少量业务缓存键。
 * 小程序端没有 localStorage，统一走 Taro storage（同步 API，避免各页面处理异步时序）。
 * 键名与 frontend/src/shared/api/http.ts 的 `dianshi.*` 命名保持同一前缀习惯。
 */
import Taro from '@tarojs/taro'

/** JWT（后端 JwtTokenService 签发，与 Web 端同一套，AuthInterceptor 零改动） */
export const KEY_TOKEN = 'dianshi.token'
/** 当前账号角色：GUARDIAN | TEACHER（决定进入家长还是教师界面，FR-101） */
export const KEY_ROLE = 'dianshi.role'
/** 账号编号（仅用于展示与埋点，业务参数仍以 JWT 为准） */
export const KEY_ACCOUNT_NO = 'dianshi.accountNo'
/** 账号 ID（解绑/绑定管理等接口回显用） */
export const KEY_ACCOUNT_ID = 'dianshi.accountId'

export function readString(key: string): string | null {
  try {
    const value = Taro.getStorageSync(key)
    return typeof value === 'string' && value ? value : null
  } catch {
    // 存储被禁用或数据损坏时按「未登录」处理，MUST NOT 白屏（SC-107）
    return null
  }
}

export function writeString(key: string, value: string): void {
  try {
    Taro.setStorageSync(key, value)
  } catch {
    // 写入失败不抛错：调用方下次读取仍会回到未登录分支
  }
}

export function removeKey(key: string): void {
  try {
    Taro.removeStorageSync(key)
  } catch {
    // 忽略
  }
}

export function getToken(): string | null {
  return readString(KEY_TOKEN)
}

export function setToken(token: string): void {
  writeString(KEY_TOKEN, token)
}

export function clearToken(): void {
  removeKey(KEY_TOKEN)
}

export function getRole(): string | null {
  return readString(KEY_ROLE)
}

export function setRole(role: string): void {
  writeString(KEY_ROLE, role)
}

export function getAccountNo(): string | null {
  return readString(KEY_ACCOUNT_NO)
}

export function setAccountNo(accountNo: string): void {
  writeString(KEY_ACCOUNT_NO, accountNo)
}

export function getAccountId(): string | null {
  return readString(KEY_ACCOUNT_ID)
}

export function setAccountId(accountId: string): void {
  writeString(KEY_ACCOUNT_ID, accountId)
}

/** 清出完整会话（token + 角色 + 账号标识），登录失效与解绑后调用 */
export function clearSession(): void {
  clearToken()
  removeKey(KEY_ROLE)
  removeKey(KEY_ACCOUNT_NO)
  removeKey(KEY_ACCOUNT_ID)
}
