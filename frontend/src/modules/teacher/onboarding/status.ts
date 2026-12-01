/**
 * 入驻申请状态 → 页面展示（徽标 / 提示 / 可用动作）的纯函数映射，便于单测与冒烟验证。
 */
import type { components } from '../../../shared/api/generated/teacher'

export type ApplicationStatus = NonNullable<components['schemas']['Application']['status']>

export interface ApplicationStatusView {
  /** 徽标文案 */
  label: string
  /** 徽标样式类 */
  badgeClass: string
  /** 状态说明 */
  hint: string
  /** 是否展示 rejectReasons 列表 */
  showRejectReasons: boolean
  /** 是否提供「重新提交」按钮 */
  canResubmit: boolean
  /** 是否提供「前往档案页」链接 */
  canGoProfile: boolean
}

export interface ApplicationStatusResult extends ApplicationStatusView {
  /** 过滤后的不通过原因（仅 REJECTED 时非空） */
  rejectReasons: string[]
}

const STATUS_VIEWS: Record<ApplicationStatus, ApplicationStatusView> = {
  PENDING: {
    label: '审核中',
    badgeClass: 'badge badge-pending',
    hint: '资质材料已提交，平台正在人工核验，通常 1 个工作日内完成。',
    showRejectReasons: false,
    canResubmit: false,
    canGoProfile: false
  },
  APPROVED: {
    label: '已通过',
    badgeClass: 'badge badge-approved',
    hint: '资质核验已通过，前往档案页完善对外展示信息后即可接单。',
    showRejectReasons: false,
    canResubmit: false,
    canGoProfile: true
  },
  REJECTED: {
    label: '未通过',
    badgeClass: 'badge badge-rejected',
    hint: '资质核验未通过，请根据以下原因修正材料后重新提交。',
    showRejectReasons: true,
    canResubmit: true,
    canGoProfile: false
  },
  EXPIRED: {
    label: '资质已过期',
    badgeClass: 'badge badge-expired',
    hint: '资质证书已过期，平台已暂停派单，请联系运营更新资质材料。',
    showRejectReasons: false,
    canResubmit: false,
    canGoProfile: false
  }
}

/** 申请记录缺失或状态未返回时的兜底视图 */
const IDLE_VIEW: ApplicationStatusView = {
  label: '待提交',
  badgeClass: 'badge badge-idle',
  hint: '尚未提交入驻申请，请先填写资质材料。',
  showRejectReasons: false,
  canResubmit: false,
  canGoProfile: false
}

export function applicationStatusView(
  status: ApplicationStatus | null | undefined,
  rejectReasons: string[] = []
): ApplicationStatusResult {
  if (!status) {
    return { ...IDLE_VIEW, rejectReasons: [] }
  }
  const view = STATUS_VIEWS[status]
  return {
    ...view,
    rejectReasons: view.showRejectReasons ? rejectReasons.filter((reason) => typeof reason === 'string' && reason.trim()) : []
  }
}
