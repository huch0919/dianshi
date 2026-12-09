/**
 * 应用入口（Taro + React 18）——tasks.md T003 / T017。
 *
 * onLaunch 只做两件事，保持主包启动路径最短：
 * 1. `restoreSession()` 恢复本地会话（只看本地存储、不依赖内存态）；已登录且落在默认启动页时
 *    直接 reLaunch 到对应角色首页（GUARDIAN → pages/parent/home，TEACHER → pages/teacher/home）；
 * 2. 无法恢复时停留在默认启动页（app.config.pages[0] = pages/common/login），MUST NOT 白屏
 *    （FR-103、SC-107）。
 *
 * 深链冷启动（例如从订阅消息进入某课次页）不改写目标页：该页自行判定「未登录先登录、
 * 登录后回原目标页」，由 T024 的登录页承接回跳。
 */
import type { PropsWithChildren } from 'react'
import Taro from '@tarojs/taro'
import { homePageOf, restoreSession, LOGIN_PAGE } from './core/auth'
import { installTelemetry } from './core/telemetry'
import AppErrorBoundary from './components/AppErrorBoundary'

// T077：注册崩溃/未捕获异常埋点（未配置上报端点时只留本地缓冲，不影响启动）
installTelemetry()

/** 去掉 query 后比较路由路径，例如 pages/parent/home?x=1 → /pages/parent/home */
function normalizePath(rawPath?: string): string {
  if (!rawPath) return ''
  const pure = rawPath.split('?')[0]
  return pure.startsWith('/') ? pure : `/${pure}`
}

export default function App({ children }: PropsWithChildren<Record<string, unknown>>) {
  // Taro 生命周期：onLaunch 在小程序实例创建时触发一次
  Taro.useLaunch((options) => {
    const role = restoreSession()
    if (!role) {
      // 冷启动无会话：留在启动页，页面自身保证有出口（不白屏、不死胡同）
      return
    }
    // 仅当落在默认启动页（非深链目标页）时按角色归位，避免覆盖深链意图
    const launched = normalizePath(options?.path)
    if (!launched || launched === LOGIN_PAGE || launched === '/app') {
      Taro.reLaunch({ url: homePageOf(role) }).catch(() => undefined)
    }
  })

  return <AppErrorBoundary>{children}</AppErrorBoundary>
}
