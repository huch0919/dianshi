/**
 * 小程序 ESLint 配置（tasks.md T002）。
 *
 * 只启用「能证明代码有问题」的规则（未定义变量、未使用变量、显式 any 等），
 * 不做风格类校验（缩进/引号交给 .editorconfig + Prettier，避免与 Taro 模板冲突）。
 */
module.exports = {
  root: true,
  env: {
    browser: true,
    es2022: true,
    node: true,
    jest: true,
  },
  parser: '@typescript-eslint/parser',
  parserOptions: {
    ecmaVersion: 2022,
    sourceType: 'module',
    ecmaFeatures: { jsx: true },
  },
  plugins: ['@typescript-eslint'],
  extends: ['eslint:recommended', 'plugin:@typescript-eslint/recommended'],
  settings: {
    react: { version: 'detect' },
  },
  ignorePatterns: ['dist/', 'node_modules/', 'config/*.d.ts', '.swc/'],
  rules: {
    // Taro 的 defineAppConfig / definePageConfig 为全局注入函数
    'no-undef': 'off',
    '@typescript-eslint/no-explicit-any': 'warn',
    '@typescript-eslint/no-unused-vars': ['error', { argsIgnorePattern: '^_', varsIgnorePattern: '^_' }],
    'no-console': ['warn', { allow: ['warn', 'error'] }],
  },
  overrides: [
    {
      files: ['tests/**/*.ts'],
      rules: {
        // 测试里允许使用任意断言与 console
        '@typescript-eslint/no-explicit-any': 'off',
        'no-console': 'off',
      },
    },
  ],
}
