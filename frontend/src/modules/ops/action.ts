/** 运营处置表单纯逻辑（T095）：类型清单、标签与提交校验（理由必填）。 */

export type OpsActionType = 'DOWNWEIGHT' | 'FREEZE' | 'REMOVE'

export const OPS_ACTION_TYPES: OpsActionType[] = ['DOWNWEIGHT', 'FREEZE', 'REMOVE']

export const ACTION_TYPE_LABELS: Record<OpsActionType, string> = {
  DOWNWEIGHT: '降权',
  FREEZE: '冻结',
  REMOVE: '清退'
}

export interface ActionForm {
  targetNo: string
  actionType: OpsActionType
  reason: string
}

/** 返回校验错误文案；通过返回 null（提交按钮据此禁用）。 */
export function validateAction(form: ActionForm): string | null {
  if (!form.targetNo || !form.targetNo.trim()) {
    return '请选择处置对象'
  }
  if (!OPS_ACTION_TYPES.includes(form.actionType)) {
    return '处置类型不合法'
  }
  if (!form.reason || !form.reason.trim()) {
    return '处置必须填写理由'
  }
  return null
}

export function canSubmitAction(form: ActionForm): boolean {
  return validateAction(form) === null
}

/** 冻结/清退需双人复核。 */
export function requiresDualReview(actionType: OpsActionType): boolean {
  return actionType === 'FREEZE' || actionType === 'REMOVE'
}
