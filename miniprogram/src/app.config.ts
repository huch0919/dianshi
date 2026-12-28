/**
 * 应用配置（页面路由、窗口、权限）——tasks.md T003。
 *
 * 分包策略（plan「Project Structure」+ T077 主包 ≤2MB 预算）：
 * - 主包只放通用页：登录/绑定、角色分流、我的-账号、消息中心；
 * - `pages/parent`、`pages/teacher` 两个分包按角色懒加载，未进入的角色不占主包体积；
 * - 不设 tabBar：进入哪套界面完全由账号角色（JWT role）决定，应用内不做角色切换（Out of Scope）。
 *
 * 当前阶段所有页面均为占位实现（由 T024~T026、T028~T038、T047~T052、T067~T068 逐个替换），
 * 目的是保证构建可过、路由可达、深链可测。
 */
export default defineAppConfig({
  pages: [
    'pages/common/login',
    'pages/common/role-entry',
    'pages/common/account',
    'pages/common/notifications',
    'pages/common/sos',
  ],
  subPackages: [
    {
      root: 'pages/parent',
      pages: [
        'home',
        'students',
        'demand-form',
        'matching',
        'rationale',
        'relax-match',
        'trial-booking',
        'order-new',
        'order-detail',
        'pay',
        'lesson-confirm',
        'review',
        'trip',
      ],
    },
    {
      root: 'pages/teacher',
      pages: [
        'home',
        'onboarding',
        'schedule',
        'checkin',
        'lessons',
        'earnings',
        'trip',
      ],
    },
  ],
  window: {
    backgroundTextStyle: 'light',
    navigationBarBackgroundColor: '#ffffff',
    navigationBarTitleText: '点师',
    navigationBarTextStyle: 'black',
    backgroundColor: '#f5f6f8',
  },
  // 一键求助（T069）与到课打卡（T051）、行程共享（T067）需要位置权限；
  // 用户拒绝后功能不阻断，降级为手动确认（FR-112/FR-119），说明文案必须如实描述用途。
  permission: {
    'scope.userLocation': {
      desc: '用于教师到课打卡、行程共享与一键求助时提供所在位置，帮助你和家长确认安全状态',
    },
  },
  // 声明需要使用的隐私相关接口；拒绝授权后功能不阻断（由 core/location.ts 降级）
  requiredPrivateInfos: ['getLocation'],
})
