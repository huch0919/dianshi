/**
 * 通用占位组件（工程骨架阶段用，保证构建可过、路由可达、任何失败态都有出口）。
 * 业务页面任务（T024~T026、T028~T038、T047~T052、T057、T067~T068）逐个替换对应页面实现。
 */
import { View, Text, Button } from '@tarojs/components'
import Taro from '@tarojs/taro'
import { homePageOf, restoreSession, LOGIN_PAGE } from '../core/auth'

export interface PlaceholderProps {
  /** 占位说明文案（默认提示等待后端联调） */
  text?: string
  /** 页面标题，用于占位卡片顶部展示 */
  title?: string
}

/** 占位卡片样式（内联，避免骨架阶段引入样式文件） */
const styles = {
  wrap: {
    display: 'flex',
    flexDirection: 'column',
    minHeight: '100vh',
    padding: '48rpx 32rpx',
    boxSizing: 'border-box',
    backgroundColor: '#f5f6f8',
  } as const,
  card: {
    padding: '32rpx',
    borderRadius: '16rpx',
    backgroundColor: '#ffffff',
    boxShadow: '0 2rpx 12rpx rgba(0,0,0,0.04)',
  } as const,
  title: { display: 'block', fontSize: '34rpx', fontWeight: '600', color: '#1f2329', marginBottom: '16rpx' } as const,
  text: { display: 'block', fontSize: '28rpx', lineHeight: '40rpx', color: '#646a73' } as const,
  actions: { marginTop: '40rpx' } as const,
}

/**
 * 「返回首页」：有会话回到该角色首页，无会话回登录页——两种情况都保证用户能离开当前页，
 * 不出现无出口死胡同（SC-107）。
 */
function backToHome(): void {
  const role = restoreSession()
  Taro.reLaunch({ url: role ? homePageOf(role) : LOGIN_PAGE }).catch(() => undefined)
}

export default function Placeholder({ text = '开发中，请先完成后端联调', title }: PlaceholderProps) {
  return (
    <View style={styles.wrap}>
      <View style={styles.card}>
        {title ? <Text style={styles.title}>{title}</Text> : null}
        <Text style={styles.text}>{text}</Text>
        <View style={styles.actions}>
          <Button type='primary' size='mini' onClick={backToHome}>
            返回首页
          </Button>
        </View>
      </View>
    </View>
  )
}
