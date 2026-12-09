/**
 * Taro 构建配置（微信小程序端，weapp-only）——tasks.md T001。
 * 参考 specs/002-mobile-app-spec/plan.md「Project Structure → miniprogram/config」。
 * 约定：
 * - sourceRoot = src、outputRoot = dist（与 project.config.json 的 miniprogramRoot 对应）
 * - framework = react、compiler = webpack5、plugins = []（平台插件由 CLI 按 --type weapp 注入）
 * - 主包 pages/common/*，分包 pages/parent、pages/teacher（见 src/app.config.ts），主包预算 ≤2MB（T077）
 * - 后端地址：DIANSHI_API_BASE（.env / 构建期环境变量）→ 注入 process.env.TARO_APP_API_BASE，
 *   由 src/core/config.ts 读取；详见 config/dev.ts、config/prod.ts。
 *   微信 AppID 由 Taro 约定的 TARO_APP_ID 覆盖 project.config.json 的 appid（占位 touristappid）。
 */
import path from 'path'
import { defineConfig } from '@tarojs/cli'
import devConfig from './dev'
import prodConfig from './prod'
import { resolveWechatAppId } from './env'

/** 生产构建走 prod 覆盖，其余（含 dev:weapp 的 watch 构建）走 dev 覆盖 */
const envConfig = process.env.NODE_ENV === 'production' ? prodConfig : devConfig

/**
 * AppID 走环境变量，仓库内不落真实值（tasks.md T001）：
 * `DIANSHI_WECHAT_APPID`（或 .env / Taro 约定的 `TARO_APP_ID`）存在时写入构建产物
 * dist/project.config.json 的 appid；未设置则保留 project.config.json 里的占位 touristappid，
 * 由微信开发者工具导入时手工填写。
 */
const wechatAppId = resolveWechatAppId()
if (wechatAppId) {
  process.env.TARO_APP_ID = wechatAppId
}

export default defineConfig({
  projectName: 'dianshi-miniprogram',
  date: '2026-12-08',
  designWidth: 750,
  deviceRatio: {
    640: 2.34 / 2,
    750: 1,
    828: 1.81 / 2,
  },
  sourceRoot: 'src',
  outputRoot: 'dist',
  plugins: [],
  defineConstants: {
    // 本工程只做微信小程序端（weapp-only），锁定 TARO_ENV 便于 core/* 里的分支裁剪
    'process.env.TARO_ENV': '"weapp"',
    ...envConfig.defineConstants,
  },
  env: envConfig.env,
  copy: {
    patterns: [],
    options: {},
  },
  framework: 'react',
  compiler: {
    type: 'webpack5',
    // 依赖预编译对纯 TS + 分包工程收益有限，首版关闭以保证构建结果稳定
    prebundle: { enable: false },
  },
  alias: {
    '@': path.resolve(__dirname, '..', 'src'),
  },
  sass: {},
  mini: {
    postcss: {
      pxtransform: { enable: true, config: {} },
      cssModules: {
        enable: false,
        config: { namingPattern: 'module', generateScopedName: '[name]__[local]___[hash:base64:5]' },
      },
    },
    ...envConfig.mini,
    // 需要抽取公共模块或调整 webpack 链时在此加 optimizeMainPackage / webpackChain（T077）
  },
})
