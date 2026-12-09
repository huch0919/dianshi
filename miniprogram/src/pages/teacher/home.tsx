/**
 * 教师工作台页（占位实现 + T070 一键求助）。
 * 正式实现见 tasks.md T047：本文件届时整体替换，当前仅保证 app.config.ts 中注册的路由可达、构建可过。
 * 求助按钮在此先行挂载，保证教师端核心页一步可达（US4-AC3）。
 */
import { View } from '@tarojs/components'
import Placeholder from '../../components/Placeholder'
import SosFab from '../../components/SosFab'

export default function HomePage() {
  return (
    <View>
      <Placeholder title="教师工作台" text="开发中，请先完成后端联调（对应任务 T047）" />
      <SosFab role='TEACHER' bottom={48} />
    </View>
  )
}
