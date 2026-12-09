/**
 * 一键求助悬浮按钮（T069/T070，FR-118、US4-AC3）。
 *
 * 设计要点：
 * 1. 家长端与教师端核心页直接挂载，一步可达（不埋二级菜单）；
 * 2. 求助必须关联课次：页面已知课次时直接带出，未知时用可编辑弹窗补齐，避免无出口；
 * 3. 定位失败/被拒仍立即受理——坐标可选，服务端入运营队列并如实标记无定位来源（FR-119）；
 * 4. 百忙之中误触是最大风险：先二次确认，确认按钮文案明确「发起求助」。
 */
import { useState } from 'react'
import { Text, View } from '@tarojs/components'
import Taro from '@tarojs/taro'
import { triggerSos, type AccountRole, type SosRecord } from '../api/client'
import { getLocationSafely } from '../core/location'
import { newIdempotencyKey } from '../core/uuid'

export interface SosFabProps {
  /** 当前课次编号；缺省时点击后弹窗要求输入 */
  lessonNo?: string
  /** 当前账号角色，决定调用家长还是教师求助端点 */
  role: AccountRole
  /** 距底部的偏移（rpx 数值），用于避开页面底部按钮 */
  bottom?: number
}

const FAB_SIZE = 108

/** 描述受理结果：双通道是否均已通知 */
function describeRecord(record: SosRecord): string {
  const channels: string[] = []
  if (record.notifiedGuardian) channels.push('家长')
  if (record.notifiedOps) channels.push('运营')
  return `求助已受理${record.sosNo ? `（编号 ${record.sosNo}）` : ''}；${
    channels.length > 0 ? `已通知${channels.join('、')}` : '正在进入运营队列'
  }。请保持手机畅通，如情况紧急请同时拨打 110/120。`
}

export default function SosFab({ lessonNo, role, bottom = 160 }: SosFabProps) {
  const [busy, setBusy] = useState(false)

  async function fire(targetLessonNo: string): Promise<void> {
    setBusy(true)
    try {
      // 定位失败返回 null（不抛错）：仍发起求助，不阻断（FR-119）
      const location = await getLocationSafely(false)
      const record = await triggerSos(targetLessonNo, role, location, newIdempotencyKey())
      await Taro.showModal({
        title: '已发起求助',
        content: describeRecord(record),
        showCancel: false,
        confirmText: '知道了',
      })
    } catch (err) {
      await Taro.showModal({
        title: '求助未送达',
        content: `${err instanceof Error ? err.message : '网络异常'}。如情况紧急，请立即拨打 110/120，或联系客服人工介入。`,
        showCancel: false,
        confirmText: '知道了',
      })
    } finally {
      setBusy(false)
    }
  }

  async function onTap(): Promise<void> {
    if (busy) return
    let target = lessonNo ?? ''
    // Taro 4 的 showModal 类型未声明 editable/placeholderText，这里按微信基础库 2.17+ 的
    // 可编辑弹窗能力做一次薄封装；旧基础库忽略该字段，仍要求从课次页进入。
    const showEditableModal = Taro.showModal as unknown as (options: {
      title: string
      content: string
      editable?: boolean
      placeholderText?: string
      confirmText?: string
      confirmColor?: string
    }) => Promise<{ confirm: boolean; content?: string }>
    const confirm = await showEditableModal({
      title: '一键求助',
      content: target
        ? `将立即通知家长与运营，并记录当前课次（${target}）与所在位置。是否发起？`
        : '求助需关联正在进行的课次，请输入课次编号：',
      editable: !target,
      placeholderText: target ? undefined : '课次编号，如 L20261209001',
      confirmText: '发起求助',
      confirmColor: '#cb2634',
    })
    if (!confirm.confirm) return
    if (!target) {
      target = String(confirm.content ?? '').trim()
    }
    if (!target) {
      await Taro.showToast({ title: '缺少课次编号，未发起求助', icon: 'none' })
      return
    }
    await fire(target)
  }

  return (
    <View
      onClick={() => void onTap()}
      style={{
        position: 'fixed',
        right: '24rpx',
        bottom: `${bottom}rpx`,
        width: `${FAB_SIZE}rpx`,
        height: `${FAB_SIZE}rpx`,
        borderRadius: '50%',
        backgroundColor: busy ? '#e08a92' : '#cb2634',
        boxShadow: '0 8rpx 24rpx rgba(203, 38, 52, 0.35)',
        display: 'flex',
        flexDirection: 'column',
        alignItems: 'center',
        justifyContent: 'center',
        zIndex: 999,
      }}
    >
      <Text style={{ color: '#ffffff', fontSize: '28rpx', fontWeight: 600, lineHeight: '32rpx' }}>
        {busy ? '发送中' : '求助'}
      </Text>
      <Text style={{ color: '#ffffff', fontSize: '20rpx', lineHeight: '24rpx' }}>SOS</Text>
    </View>
  )
}
