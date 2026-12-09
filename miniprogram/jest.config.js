/**
 * Jest 配置（工程骨架阶段最小可用）。
 * 约定：只测**不依赖微信运行时**的纯逻辑（core/uuid.ts、core/templates.ts 等），
 * 组件/交互测试留给 @tarojs/test-utils（plan「Testing」章节），本任务不引入。
 */
module.exports = {
  preset: 'ts-jest',
  testEnvironment: 'node',
  roots: ['<rootDir>/src', '<rootDir>/tests'],
  testMatch: ['**/tests/**/*.test.ts'],
  moduleNameMapper: {
    '^@/(.*)$': '<rootDir>/src/$1',
  },
  // app.config.ts / 页面 config 里 definePageConfig 等由 Taro 构建期注入，不参与单测
  transform: {
    '^.+\\.tsx?$': ['ts-jest', { tsconfig: { jsx: 'react-jsx', target: 'ES2017', module: 'CommonJS' } }],
  },
}
