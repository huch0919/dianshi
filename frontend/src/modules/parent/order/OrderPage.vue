<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { ApiError, USE_MOCK } from '../../../shared/api/http'
import { mockSimulateEscrowDeposit } from '../../../shared/api/mockParentBackend'
import {
  createOrder,
  ensureGuardianToken,
  getOrder,
  type Order
} from '../../../shared/api/parentApi'

/** 课时包档位 */
const LESSON_OPTIONS = [1, 10, 20, 50]

/** 平台服务费费率说明：契约区间 800–1200 bps（8%–12%），mock 当前档位 12% */
const FEE_NOTE = '平台服务费费率区间为 8%–12%（由教师服务分决定），当前订单按 12% 计，从教师结算款中收取，不加价到课时费。'

/** 托管说明文案：资金进第三方托管账户，按消课确认 T+1 结算，未消课可退 */
const ESCROW_NOTE =
  '托管说明：课时费在下单支付后进入第三方托管账户，不直接打给教师；每节课家长确认消课后，平台于 T+1 日按消课课时结算给教师（扣除服务费），未消课部分可随时申请退款。'

const ORDER_STATUS_LABELS: Record<string, string> = {
  CREATED: '待支付',
  PAID: '已支付',
  IN_ESCROW: '托管中',
  PARTIALLY_CONSUMED: '部分消课',
  COMPLETED: '已完成',
  REFUNDING: '退款中',
  REFUNDED: '已退款',
  CLOSED: '已关闭'
}

const route = useRoute()

const demandNo = ref('')
const teacherNo = ref('')
/** 教师明码单价（分/课时），由匹配页入口经 query 传入 */
const unitPriceFen = ref(0)

const packageLessons = ref(10)
const creating = ref(false)
const createError = ref('')
const priceChanged = ref('')

/** 订单列表（mock 内存态）：展示 CREATED → IN_ESCROW 状态流转 */
const orders = ref<Order[]>([])
const payingOrderNo = ref('')
const payError = ref('')

const hasParams = computed(() => demandNo.value.trim().length > 0 && teacherNo.value.trim().length > 0 && unitPriceFen.value > 0)
const totalAmount = computed(() => packageLessons.value * unitPriceFen.value)

function fenToYuan(fen: number): string {
  return (fen / 100).toFixed(2)
}

function statusLabel(status: string | undefined): string {
  return status ? ORDER_STATUS_LABELS[status] ?? status : '-'
}

function readQuery(): void {
  const q = route.query
  demandNo.value = typeof q.demandNo === 'string' ? q.demandNo : ''
  teacherNo.value = typeof q.teacherNo === 'string' ? q.teacherNo : ''
  const price = Number.parseInt(typeof q.unitPrice === 'string' ? q.unitPrice : '', 10)
  unitPriceFen.value = Number.isFinite(price) && price > 0 ? price : 0
}

/** 创建订单：expectedUnitPrice 自动带明码单价；409 价格已变化 → 提示刷新重试 */
async function submitOrder(): Promise<void> {
  createError.value = ''
  priceChanged.value = ''
  creating.value = true
  try {
    const order = await createOrder({
      demandNo: demandNo.value.trim(),
      teacherNo: teacherNo.value.trim(),
      packageLessons: packageLessons.value,
      expectedUnitPrice: unitPriceFen.value
    })
    orders.value = [order, ...orders.value]
  } catch (err) {
    if (err instanceof ApiError && err.status === 409) {
      priceChanged.value = err.message
    } else {
      createError.value = err instanceof Error ? err.message : '下单失败，请稍后重试'
    }
  } finally {
    creating.value = false
  }
}

/** 模拟支付入托管（仅 mock）：CREATED → IN_ESCROW + escrowTxnNo；真实端由后端支付回调触发 */
async function payToEscrow(orderNo: string): Promise<void> {
  payError.value = ''
  payingOrderNo.value = orderNo
  try {
    if (USE_MOCK) {
      mockSimulateEscrowDeposit(orderNo)
    }
    // 入账后拉取订单详情，刷新状态与托管流水号
    const detail = await getOrder(orderNo)
    const index = orders.value.findIndex((o) => o.orderNo === orderNo)
    if (index >= 0) {
      orders.value.splice(index, 1, detail)
    } else {
      orders.value.unshift(detail)
    }
  } catch (err) {
    payError.value = err instanceof Error ? err.message : '托管入账失败，请稍后重试'
  } finally {
    payingOrderNo.value = ''
  }
}

onMounted(async () => {
  try {
    await ensureGuardianToken()
    readQuery()
  } catch (err) {
    createError.value = err instanceof Error ? err.message : '初始化失败，请稍后重试'
  }
})
</script>

<template>
  <section>
    <h1>购买课时包</h1>
    <p v-if="!hasParams" class="card">
      缺少需求档案、教师编号或单价参数，请从匹配结果页选择教师后进入。
      <RouterLink class="link-button" to="/parent/matching">前往匹配结果</RouterLink>
    </p>

    <template v-else>
      <!-- 课时数选择 -->
      <div class="card">
        <h2>选择课时数</h2>
        <div class="package-row">
          <label v-for="count in LESSON_OPTIONS" :key="count" class="package-option">
            <input v-model.number="packageLessons" type="radio" :value="count" />
            {{ count }} 课时
          </label>
        </div>
        <p class="muted meta-line">
          需求 {{ demandNo }} · 教师 {{ teacherNo }} · 契约限 1–200 课时
        </p>
        <p v-if="priceChanged" class="banner banner-error">{{ priceChanged }}（请返回匹配结果重新进入）</p>
        <p v-if="createError" class="banner banner-error">{{ createError }}</p>
        <button type="button" :disabled="creating" @click="submitOrder">
          {{ creating ? '创建订单中…' : '创建订单' }}
        </button>
      </div>

      <!-- 费用明细 + 托管说明（明码价格） -->
      <div class="card detail-card">
        <h2>费用明细</h2>
        <ul class="detail-list">
          <li><span>单价（明码）</span><strong>¥{{ fenToYuan(unitPriceFen) }}</strong>/课时</li>
          <li><span>课时数</span><strong>{{ packageLessons }}</strong> 课时</li>
          <li><span>总额</span><strong>¥{{ fenToYuan(totalAmount) }}</strong></li>
        </ul>
        <p class="note">{{ FEE_NOTE }}</p>
        <p class="note escrow-note">{{ ESCROW_NOTE }}</p>
      </div>

      <p v-if="payError" class="banner banner-error">{{ payError }}</p>

      <!-- 订单列表：状态流转 CREATED → IN_ESCROW -->
      <div v-for="order in orders" :key="order.orderNo" class="card order-card">
        <div class="order-head">
          <h2>订单 {{ order.orderNo }}</h2>
          <span class="badge" :class="order.status === 'IN_ESCROW' ? 'badge-approved' : 'badge-pending'">
            {{ order.status }} · {{ statusLabel(order.status) }}
          </span>
        </div>
        <ul class="detail-list">
          <li><span>课时包</span><strong>{{ order.packageLessons }}</strong> 课时 × ¥{{ fenToYuan(order.unitPrice ?? 0) }}</li>
          <li><span>总额</span><strong>¥{{ fenToYuan(order.totalAmount ?? 0) }}</strong></li>
          <li>
            <span>平台服务费率</span>
            <strong>{{ (((order.platformFeeBps ?? 0) / 100)).toFixed(0) }}%</strong>
            <span class="muted">（区间 8%–12%，结算时从教师款中收取）</span>
          </li>
          <li>
            <span>托管流水号</span>
            <strong v-if="order.escrowTxnNo">{{ order.escrowTxnNo }}</strong>
            <span v-else class="muted">待支付入托管</span>
          </li>
        </ul>
        <button
          v-if="USE_MOCK && order.status === 'CREATED'"
          type="button"
          :disabled="payingOrderNo === order.orderNo"
          @click="payToEscrow(order.orderNo ?? '')"
        >
          {{ payingOrderNo === order.orderNo ? '入账中…' : '模拟支付入托管' }}
        </button>
        <p v-if="order.status === 'CREATED'" class="muted">
          {{ USE_MOCK ? '点击上方按钮模拟支付成功后的托管入账回调。' : '支付成功后由后端回调完成托管入账。' }}
        </p>
        <RouterLink class="detail-link" :to="`/parent/order/${order.orderNo}`">查看详情（消课确认 / 申请退费）</RouterLink>
      </div>

      <p v-if="orders.length === 0" class="muted">暂无订单，选择课时数后点击「创建订单」。</p>
      <p><RouterLink to="/parent/matching">返回匹配结果</RouterLink> · <RouterLink to="/parent">返回家长端首页</RouterLink></p>
    </template>
  </section>
</template>

<style scoped>
.card {
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  padding: 16px;
  max-width: 760px;
  margin-bottom: 16px;
}
.card h2 {
  margin-top: 0;
}
.package-row {
  display: flex;
  gap: 16px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}
.package-option {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: 1px solid #d0d3d9;
  border-radius: 6px;
  padding: 8px 14px;
  cursor: pointer;
}
.meta-line {
  margin: 8px 0 12px;
}
.detail-card {
  border-color: #b8d0ff;
  background: #f4f8ff;
}
.detail-list {
  list-style: none;
  padding: 0;
  margin: 0 0 12px;
}
.detail-list li {
  display: flex;
  align-items: baseline;
  gap: 8px;
  line-height: 2;
}
.detail-list li > span:first-child {
  display: inline-block;
  min-width: 96px;
  color: #4e5969;
}
.note {
  font-size: 13px;
  color: #4e5969;
  background: #f7f8fa;
  border-radius: 4px;
  padding: 8px 12px;
  margin: 8px 0 0;
}
.escrow-note {
  background: #fff7e8;
  color: #8a5300;
}
.order-head {
  display: flex;
  align-items: center;
  gap: 12px;
}
.order-head h2 {
  margin: 0;
}
.badge {
  display: inline-block;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 13px;
}
.badge-pending {
  background: #fff3e0;
  color: #b26a00;
}
.badge-approved {
  background: #e8f7ec;
  color: #0f8a3d;
}
button {
  padding: 6px 14px;
  border: 1px solid #165dff;
  background: #165dff;
  color: #fff;
  border-radius: 4px;
  cursor: pointer;
  margin-right: 8px;
}
button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.link-button {
  display: inline-block;
  padding: 6px 14px;
  border: 1px solid #165dff;
  background: #165dff;
  color: #fff;
  border-radius: 4px;
  text-decoration: none;
  margin-left: 12px;
}
.detail-link {
  display: inline-block;
  padding: 6px 14px;
  border: 1px solid #165dff;
  background: #fff;
  color: #165dff;
  border-radius: 4px;
  text-decoration: none;
}
.banner {
  padding: 8px 12px;
  border-radius: 4px;
  max-width: 760px;
  margin-bottom: 12px;
}
.banner-error {
  background: #fdecec;
  color: #cb2634;
}
.muted {
  color: #86909c;
}
</style>
