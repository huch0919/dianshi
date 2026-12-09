/**
 * 类型化 API 集合（tasks.md T027 的骨架版本，本任务只建文件与签名，页面任务后续填充其余业务接口）。
 *
 * 权威来源：specs/002-mobile-app-spec/contracts/mobile-api.yaml（字段名逐字对齐）；
 * 既有家长/教师业务端点完全复用 001 基线契约，移动端不新增、不放宽、不改语义（FR-120）。
 * T072 用 openapi-typescript 生成 `src/api/types/` 后，可整体替换本文件的手写类型。
 *
 * 注意：金额一律为整数「分」；写操作 MUST 携带 Idempotency-Key（core/http.ts 自动注入，
 * 页面重试请复用同一个键，因此各写函数都留了可选的 idemKey 形参）。
 */
import { apiDelete, apiGet, apiPost, type RequestOptions } from '../core/http'

/* ------------------------------------------------------------------ */
/* 组件类型（mobile-api.yaml → components/schemas）                    */
/* ------------------------------------------------------------------ */

/** 账号角色：决定移动端进入家长还是教师界面（契约 WechatLoginResult.role） */
export type AccountRole = 'GUARDIAN' | 'TEACHER'

/**
 * POST /v1/auth/wechat/login、POST /v1/auth/wechat/bind 的响应（契约 WechatLoginResult）。
 * bound=false 时客户端进入手机号授权绑定流程（FR-101/FR-103）。
 */
export interface WechatLoginResult {
  /** 该 openid 是否已绑定平台账号 */
  bound: boolean
  /** 已绑定/绑定成功时签发的标准 JWT（复用服务端 JwtTokenService） */
  token?: string
  accountId?: number
  accountNo?: string
  role?: AccountRole
  /** FR-121：本次是否自动开通了新的家长账号 */
  newAccount?: boolean
  bindingNo?: string
}

/**
 * 409 绑定冲突原因（契约 BindConflict.reason 枚举）。
 * 三种文案在前端分流见 core/auth.ts 的 describeBindConflict。
 */
export type BindConflictReason = 'OPENID_ALREADY_BOUND' | 'PHONE_IS_TEACHER' | 'PHONE_SECONDARY_ISSUE'

/** 绑定状态：解绑后旧记录置 UNBOUND 保留历史（契约 WechatBindingView.status 仅 ACTIVE） */
export type BindingStatus = 'ACTIVE' | 'UNBOUND'

/** GET /v1/account/wechat-binding 的响应（契约 WechatBindingView） */
export interface WechatBindingView {
  bindingNo?: string
  role?: AccountRole
  /** 脱敏手机号（如 138****8000），仅用于展示 */
  maskedPhone?: string
  boundAt?: string
  status?: BindingStatus
}

/** DELETE /v1/account/wechat-binding 的响应 */
export interface UnbindResult {
  bindingNo?: string
  status?: BindingStatus
  unboundAt?: string
}

/** 订阅事件类型白名单（契约 SubscribeEventType，与运营文案一一对应） */
export type SubscribeEventType = 'LESSON_REMINDER' | 'CONFIRM_LESSON_NUDGE' | 'VERIFY_RESULT' | 'REFUND_PROGRESS'

/** 票据状态（契约 SubscribeGrantView.status） */
export type SubscribeGrantStatus = 'PENDING' | 'SENT' | 'FAILED' | 'EXPIRED'

/** POST /v1/notify/subscriptions 请求体（契约 SubscribeGrantCreate；模板 ID MUST NOT 由客户端传入） */
export interface SubscribeGrantCreate {
  eventType: SubscribeEventType
  /** 业务引用（lessonNo/orderNo 等），用于去重与溯源 */
  bizRef?: string
}

/** 订阅票据视图（契约 SubscribeGrantView） */
export interface SubscribeGrantView {
  grantNo?: string
  eventType?: SubscribeEventType
  status?: SubscribeGrantStatus
  bizRef?: string | null
  sentAt?: string | null
  createdAt?: string
}

/** GET /v1/notify/subscriptions 的响应 */
export interface SubscribeGrantList {
  items?: SubscribeGrantView[]
}

/** 位置点类型（契约 TripPointType：仅节点式，无持续后台轨迹） */
export type TripPointType = 'DEPART' | 'ARRIVE' | 'MANUAL'

/** 位置点来源（契约 TripPointView.source） */
export type TripPointSource = 'DEVICE' | 'MANUAL_CONFIRM'

/** POST /v1/teacher/lessons/{lessonNo}/trip-points 请求体（契约 TripPointCreate） */
export interface TripPointCreate {
  pointType: TripPointType
  /** WGS-84，与 safety_event 同精度口径 */
  latitude: number
  /** WGS-84 */
  longitude: number
  /** 定位精度（米） */
  accuracyM?: number | null
  /** 客户端采集时间，MUST 落在课次预约时段 ±2h 内 */
  recordedAt: string
}

/** 位置点视图（契约 TripPointView） */
export interface TripPointView {
  pointNo?: string
  pointType?: TripPointType
  latitude?: number
  longitude?: number
  source?: TripPointSource
  recordedAt?: string
}

/**
 * GET /v1/parent/lessons/{lessonNo}/trip 的响应（契约 TripStatus）。
 * 字段与 frontend/src/shared/api/parentApi.ts 的 TripStatus 对齐（tripShared/etaMinutes/updatedAt），
 * Web 端零改动；updatedAt 在服务端契约里必填，前端保持必填以便与 Web 兼容读取。
 */
export interface TripStatus {
  lessonNo: string
  /** 行程共享开关 */
  tripShared: boolean
  /** 预计到达分钟数（沿用基线 ETA） */
  etaMinutes?: number | null
  /** 最近一个位置点；无位置点时整体为 null，前端显示「教师尚未开始行程」 */
  lastPoint?: TripPointView | null
  updatedAt?: string | null
}

/** POST /v1/teacher/safety/trip-share 的响应（与 Web teacherApi.setTripShare 一致） */
export type TripShareResult = Pick<TripStatus, 'lessonNo' | 'tripShared' | 'etaMinutes'>

/** POST /v1/teacher/lessons/{lessonNo}/checkin-manual 的响应（契约 ManualCheckinResult） */
export interface ManualCheckinResult {
  checkinNo?: string
  checkedInAt?: string
  /** 显式标记无定位来源，不伪装为有定位打卡 */
  source?: 'MANUAL_CONFIRM'
  /** 固定 false */
  located?: boolean
}

/** POST /v1/orders/{orderNo}/wechat-pay-params 的响应（契约 WechatPayParams；R1 闸门默认关闭） */
export interface WechatPayParams {
  orderNo?: string
  timeStamp?: string
  nonceStr?: string
  package?: string
  signType?: 'RSA' | 'MD5' | 'HMAC-SHA256'
  paySign?: string
  /** 托管方代收流水号，与订单 1:1 对账 */
  escrowTxnNo?: string
}

/* ------------------------------------------------------------------ */
/* 微信认证与绑定（tag: wechat-auth）                                   */
/* ------------------------------------------------------------------ */

/**
 * POST /v1/auth/wechat/login：wx.login() 的 code 换登录态。
 * 契约未声明 Idempotency-Key（登录为读语义、可安全重放），故关闭自动注入。
 * silent：由 auth.ts 自己呈现失败文案，避免与绑定引导弹两次 Toast。
 */
export function wechatLogin(code: string, opts?: RequestOptions): Promise<WechatLoginResult> {
  return apiPost<WechatLoginResult>('/v1/auth/wechat/login', { code }, { omitIdempotencyKey: true, silent: true, ...opts })
}

/**
 * POST /v1/auth/wechat/bind：手机号授权后绑定平台账号（FR-102/FR-121）。
 * 幂等键必填；冲突返回 409 + reason，由调用方分流（见 core/auth.ts）。
 */
export function wechatBind(code: string, phoneCode: string, idemKey?: string): Promise<WechatLoginResult> {
  return apiPost<WechatLoginResult>('/v1/auth/wechat/bind', { code, phoneCode }, { idempotencyKey: idemKey, silent: true })
}

/** GET /v1/account/wechat-binding：查当前账号 ACTIVE 绑定；无绑定返回 404（40400） */
export function getBinding(opts?: RequestOptions): Promise<WechatBindingView> {
  return apiGet<WechatBindingView>('/v1/account/wechat-binding', { silent: true, ...opts })
}

/** DELETE /v1/account/wechat-binding：解绑（页面二次确认后调用，服务端保留历史） */
export function unbind(idemKey?: string): Promise<UnbindResult> {
  return apiDelete<UnbindResult>('/v1/account/wechat-binding', { idempotencyKey: idemKey })
}

/* ------------------------------------------------------------------ */
/* 订阅消息票据（tag: notify）                                          */
/* ------------------------------------------------------------------ */

/** POST /v1/notify/subscriptions：登记一次性订阅授权票据（FR-114） */
export function registerSubscription(eventType: SubscribeEventType, bizRef?: string, idemKey?: string): Promise<SubscribeGrantView> {
  const body: SubscribeGrantCreate = bizRef ? { eventType, bizRef } : { eventType }
  return apiPost<SubscribeGrantView>('/v1/notify/subscriptions', body, { idempotencyKey: idemKey, silent: true })
}

/** GET /v1/notify/subscriptions：本人票据与下发记录（应用内兜底查看，FR-115） */
export function listSubscriptions(eventType?: SubscribeEventType, opts?: RequestOptions): Promise<SubscribeGrantList> {
  return apiGet<SubscribeGrantList>('/v1/notify/subscriptions', { query: { eventType }, ...opts })
}

/* ------------------------------------------------------------------ */
/* 行程与安全（tag: trip / checkin）                                    */
/* ------------------------------------------------------------------ */

/** POST /v1/teacher/safety/trip-share：开启/关闭某课次行程共享（FR-117） */
export function setTripShare(lessonNo: string, enabled: boolean, idemKey?: string): Promise<TripShareResult> {
  return apiPost<TripShareResult>('/v1/teacher/safety/trip-share', { lessonNo, enabled }, { idempotencyKey: idemKey })
}

/** POST /v1/teacher/lessons/{lessonNo}/trip-points：上报节点式位置点 */
export function recordTripPoint(lessonNo: string, body: TripPointCreate, idemKey?: string): Promise<TripPointView> {
  return apiPost<TripPointView>(`/v1/teacher/lessons/${encodeURIComponent(lessonNo)}/trip-points`, body, { idempotencyKey: idemKey })
}

/** GET /v1/parent/lessons/{lessonNo}/trip：家长查看课次行程（FR-117/FR-119） */
export function getParentTrip(lessonNo: string, opts?: RequestOptions): Promise<TripStatus> {
  return apiGet<TripStatus>(`/v1/parent/lessons/${encodeURIComponent(lessonNo)}/trip`, opts)
}

/** POST /v1/teacher/lessons/{lessonNo}/checkin-manual：无定位手动确认到课（FR-112 降级） */
export function manualCheckin(lessonNo: string, idemKey?: string): Promise<ManualCheckinResult> {
  return apiPost<ManualCheckinResult>(`/v1/teacher/lessons/${encodeURIComponent(lessonNo)}/checkin-manual`, undefined, {
    idempotencyKey: idemKey,
  })
}

/* ------------------------------------------------------------------ */
/* 微信支付入托管（tag: escrow-pay · R1 闸门，默认关闭）                 */
/* ------------------------------------------------------------------ */

/**
 * POST /v1/orders/{orderNo}/wechat-pay-params：取得小程序 requestPayment 参数。
 * 服务端受 `dianshi.wechat.pay.enabled` 保护，默认 503 关闭；R1 验证通过前页面入口保持置灰。
 */
export function getWechatPayParams(orderNo: string, idemKey?: string): Promise<WechatPayParams> {
  return apiPost<WechatPayParams>(`/v1/orders/${encodeURIComponent(orderNo)}/wechat-pay-params`, undefined, {
    idempotencyKey: idemKey,
  })
}
