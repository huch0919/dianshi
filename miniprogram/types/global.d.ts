/**
 * 全局类型声明（Taro 小程序端常用资源模块 + 构建期注入的环境变量）。
 * 说明：`process.env.TARO_APP_API_BASE` 由 config/dev.ts、config/prod.ts 的
 * defineConstants 在编译期替换为字面量；未替换时 src/core/config.ts 会回落本地地址。
 */

/// <reference types="@tarojs/taro" />
/// <reference types="@tarojs/taro/types/compile" />

// 资源与样式模块声明（webpack 处理后不产出类型，这里补齐，避免 tsc 报错）
declare module '*.png' {
  const src: string
  export default src
}
declare module '*.jpg' {
  const src: string
  export default src
}
declare module '*.jpeg' {
  const src: string
  export default src
}
declare module '*.gif' {
  const src: string
  export default src
}
declare module '*.webp' {
  const src: string
  export default src
}
declare module '*.svg' {
  const src: string
  export default src
}
declare module '*.css' {
  const classes: Record<string, string>
  export default classes
}
declare module '*.scss' {
  const classes: Record<string, string>
  export default classes
}

/** 构建期可注入的环境变量集合（与 @types/node 的 ProcessEnv 合并） */
interface TaroEnv {
  /** 后端 API 基址；由 DIANSHI_API_BASE 注入，缺省走 http://localhost:8080 */
  TARO_APP_API_BASE?: string
  /** 构建目标端，本工程固定为 'weapp' */
  TARO_ENV?: string
  /** Node 环境标识（development / production） */
  NODE_ENV?: string
}

declare namespace NodeJS {
  interface ProcessEnv extends TaroEnv {}
}
