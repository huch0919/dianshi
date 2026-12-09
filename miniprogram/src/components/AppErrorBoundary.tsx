/**
 * 渲染错误边界（T077）：任何页面渲染异常都转为可离开的错误页，MUST NOT 白屏（SC-107）。
 * 错误同时上报到 telemetry，用于统计崩溃/白屏会话占比。
 */
import { Component, type ErrorInfo, type ReactNode } from 'react'
import { Button, Text, View } from '@tarojs/components'
import Taro from '@tarojs/taro'
import { reportTelemetry } from '../core/telemetry'
import { homePageOf, restoreSession, LOGIN_PAGE } from '../core/auth'

interface Props {
  children: ReactNode
}

interface State {
  error: Error | null
}

export default class AppErrorBoundary extends Component<Props, State> {
  state: State = { error: null }

  static getDerivedStateFromError(error: Error): State {
    return { error }
  }

  componentDidCatch(error: Error, info: ErrorInfo): void {
    reportTelemetry('RENDER_ERROR', `${error.message} ${info.componentStack ?? ''}`)
  }

  private backToHome = (): void => {
    const role = restoreSession()
    this.setState({ error: null })
    Taro.reLaunch({ url: role ? homePageOf(role) : LOGIN_PAGE }).catch(() => undefined)
  }

  render(): ReactNode {
    if (!this.state.error) {
      return this.props.children
    }
    return (
      <View style={{ minHeight: '100vh', padding: '48rpx 32rpx', boxSizing: 'border-box', backgroundColor: '#f5f6f8' }}>
        <View style={{ padding: '32rpx', borderRadius: '16rpx', backgroundColor: '#ffffff' }}>
          <Text style={{ display: 'block', fontSize: '34rpx', fontWeight: 600, marginBottom: '16rpx' }}>
            页面遇到问题
          </Text>
          <Text style={{ display: 'block', fontSize: '28rpx', lineHeight: '40rpx', color: '#646a73' }}>
            页面渲染异常，已自动记录。可返回首页重试；若反复出现请联系客服。
          </Text>
          <View style={{ marginTop: '32rpx' }}>
            <Button type='primary' size='mini' onClick={this.backToHome}>
              返回首页
            </Button>
          </View>
        </View>
      </View>
    )
  }
}
