/**
 * 求助按钮二次确认状态（T083）：首次点击进入待确认，二次点击才真正触发。
 */
export type SosConfirmState = 'IDLE' | 'CONFIRMING'

export const SOS_CONFIRM_PROMPT = '再次点击确认求助：平台将同步通知家长与运营'

/** 点击切换确认状态：IDLE → CONFIRMING → IDLE */
export function toggleSosConfirm(state: SosConfirmState): SosConfirmState {
  return state === 'IDLE' ? 'CONFIRMING' : 'IDLE'
}

/** 只有处于确认态才允许真正触发求助（防误触） */
export function canTriggerSos(state: SosConfirmState): boolean {
  return state === 'CONFIRMING'
}
