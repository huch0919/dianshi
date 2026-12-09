/**
 * 角色分流页（T025）：冷启动只读本地会话（restoreSession），有角色直接 reLaunch 到对应首页；
 * 无会话展示登录引导。应用内不做角色切换——教师/家长身份完全由后端绑定唯一性决定。
 */
import { useEffect, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import Taro from '@tarojs/taro'
import { gotoRoleHome, LOGIN_PAGE, restoreSession } from '../../core/auth'
import type { AccountRole } from '../../api/client'
import { cardStyle, mutedStyle, pageStyle, pageTitleStyle, textStyle } from '../../components/ui'

export default function RoleEntryPage() {
  const [checking, setChecking] = useState(true)

  useEffect(() => {
    const role: AccountRole | null = restoreSession()
    if (role) {
      // 统一用 reLaunch 清空页面栈，避免用户回到分流页
      gotoRoleHome(role).catch(() => {
        setChecking(false)
      })
      return
    }
    setChecking(false)
  }, [])

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>点师</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>家教匹配与履约平台</Text>

      <View style={cardStyle}>
        {checking ? (
          <Text style={textStyle}>正在确认登录状态…</Text>
        ) : (
          <View>
            <Text style={{ ...textStyle, fontWeight: 600 }}>尚未登录</Text>
            <Text style={mutedStyle}>
              登录后会按账号角色进入家长端或教师端；同一微信只能绑定一个平台账号，应用内不提供角色切换。
            </Text>
            <View style={{ marginTop: '28rpx' }}>
              <Button
                type='primary'
                onClick={() => Taro.reLaunch({ url: LOGIN_PAGE }).catch(() => undefined)}
              >
                微信登录
              </Button>
            </View>
          </View>
        )}
      </View>

      <Text style={mutedStyle}>
        教师账号需先在教师端完成入驻；家长在首次登录授权手机号时自动开通账号。
      </Text>
    </View>
  )
}
