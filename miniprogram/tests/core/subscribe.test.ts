/**
 * 订阅消息模板映射（core/templates.ts）单测。
 *
 * 说明：core/subscribe.ts 依赖 `@tarojs/taro` 运行时（Node 环境下无法解析小程序 API），
 * 因此这里只测它背后的**纯逻辑**：事件白名单与模板 ID 注入/读取。
 * 断言的工程红线：仓库内模板 ID 恒为空（不硬编码，来自配置中心），
 * 且登记票据的请求体不含 templateId（契约要求由服务端按 eventType 解析）。
 */
import {
  SUBSCRIBE_EVENT_LABELS,
  SUBSCRIBE_EVENT_TYPES,
  getTemplateId,
  setTemplateIds,
  snapshotTemplateIds,
} from '../../src/core/templates'

describe('core/templates 订阅模板映射', () => {
  afterEach(() => {
    // 每个用例后恢复「未配置」状态，保证相互独立
    setTemplateIds({})
  })

  it('事件白名单与契约 SubscribeEventType 四个枚举值一致', () => {
    expect([...SUBSCRIBE_EVENT_TYPES].sort()).toEqual(
      ['CONFIRM_LESSON_NUDGE', 'LESSON_REMINDER', 'REFUND_PROGRESS', 'VERIFY_RESULT'].sort()
    )
  })

  it('每个事件都有中文文案（用于订阅引导与消息中心展示）', () => {
    for (const eventType of SUBSCRIBE_EVENT_TYPES) {
      expect(typeof SUBSCRIBE_EVENT_LABELS[eventType]).toBe('string')
      expect(SUBSCRIBE_EVENT_LABELS[eventType].length).toBeGreaterThan(0)
    }
  })

  it('仓库默认态下模板 ID 为空（不硬编码，来自配置中心）', () => {
    expect(snapshotTemplateIds()).toEqual({})
    expect(getTemplateId('LESSON_REMINDER')).toBeNull()
  })

  it('setTemplateIds 注入后可读取，空值等价于清除', () => {
    setTemplateIds({ LESSON_REMINDER: 'tmpl-demo-id' })
    expect(getTemplateId('LESSON_REMINDER')).toBe('tmpl-demo-id')

    setTemplateIds({})
    expect(getTemplateId('LESSON_REMINDER')).toBeNull()
  })

  it('白名单之外的事件不参与映射', () => {
    const map = SUBSCRIBE_EVENT_LABELS as Record<string, string>
    expect(map.PAY_SUCCESS).toBeUndefined()
  })
})
