/**
 * Babel 配置（Taro 4 官方模板惯例）。
 * preset `taro` 会根据 framework/ts 注入 React JSX 与 TypeScript 语法插件，
 * 缺少本文件时 webpack5-runner 会用默认配置解析 `import type`，导致构建报错。
 */
module.exports = {
  presets: [
    [
      'taro',
      {
        framework: 'react',
        ts: true,
        compiler: 'webpack5',
      },
    ],
  ],
}
