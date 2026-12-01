/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** API 基础路径，默认 '/api' */
  readonly VITE_API_BASE?: string
  /** '1' 时启用内存 mock 后端 */
  readonly VITE_USE_MOCK?: string
}

declare module '*.vue' {
  import type { DefineComponent } from 'vue'
  const component: DefineComponent<{}, {}, any>
  export default component
}
