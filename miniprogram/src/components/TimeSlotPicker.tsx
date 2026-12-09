/**
 * 可上课时段选择器（T039）：纯受控组件，窄屏友好。
 * 每一行 = 星期 + 开始时间 + 结束时间；只做输入收集，业务校验（起止先后）由页面负责。
 */
import { Button, Picker, Text, View } from '@tarojs/components'
import { chipStyle, mutedStyle } from './ui'

export interface TimeSlotValue {
  dayOfWeek: number
  startTime: string
  endTime: string
}

export interface TimeSlotPickerProps {
  value: TimeSlotValue[]
  onChange: (next: TimeSlotValue[]) => void
  /** 最多可添加的行数，默认 7 */
  max?: number
}

const DAY_LABELS = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']

/** 兜底时段（父组件未提供值时使用） */
function defaultSlot(): TimeSlotValue {
  return { dayOfWeek: 6, startTime: '09:00', endTime: '11:00' }
}

export default function TimeSlotPicker({ value, onChange, max = 7 }: TimeSlotPickerProps) {
  const slots = value.length > 0 ? value : [defaultSlot()]

  function patch(index: number, part: Partial<TimeSlotValue>): void {
    const next = slots.map((item, i) => (i === index ? { ...item, ...part } : item))
    onChange(next)
  }

  function addSlot(): void {
    if (slots.length >= max) return
    onChange([...slots, { dayOfWeek: 1, startTime: '18:00', endTime: '20:00' }])
  }

  function removeSlot(index: number): void {
    if (slots.length <= 1) return
    onChange(slots.filter((_, i) => i !== index))
  }

  return (
    <View>
      {slots.map((slot, index) => (
        <View
          key={`slot-${index}`}
          style={{
            display: 'flex',
            flexDirection: 'row',
            flexWrap: 'wrap',
            alignItems: 'center',
            marginBottom: '16rpx',
          }}
        >
          <Picker
            mode='selector'
            range={DAY_LABELS}
            value={slot.dayOfWeek - 1}
            onChange={(event) => patch(index, { dayOfWeek: Number(event.detail.value) + 1 })}
          >
            <View style={chipStyle}>
              <Text>{DAY_LABELS[slot.dayOfWeek - 1] ?? DAY_LABELS[0]}</Text>
            </View>
          </Picker>
          <Picker
            mode='time'
            value={slot.startTime}
            onChange={(event) => patch(index, { startTime: String(event.detail.value) })}
          >
            <View style={{ ...chipStyle, marginLeft: '12rpx' }}>
              <Text>{slot.startTime}</Text>
            </View>
          </Picker>
          <Text style={{ ...mutedStyle, marginLeft: '12rpx', marginRight: '12rpx' }}>至</Text>
          <Picker
            mode='time'
            value={slot.endTime}
            onChange={(event) => patch(index, { endTime: String(event.detail.value) })}
          >
            <View style={chipStyle}>
              <Text>{slot.endTime}</Text>
            </View>
          </Picker>
          <Button
            size='mini'
            style={{ ...chipStyle, marginLeft: '12rpx', color: slots.length <= 1 ? '#c9cdd4' : '#cb2634' }}
            disabled={slots.length <= 1}
            onClick={() => removeSlot(index)}
          >
            移除
          </Button>
        </View>
      ))}
      <Button
        size='mini'
        style={{ ...chipStyle, color: slots.length >= max ? '#c9cdd4' : '#165dff', backgroundColor: '#ffffff' }}
        disabled={slots.length >= max}
        onClick={addSlot}
      >
        添加时段
      </Button>
    </View>
  )
}
