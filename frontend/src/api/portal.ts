// 门户 BFF 接口封装：前端不接触任何令牌，只靠 BFF 的 HttpOnly 会话 Cookie（credentials: same-origin）

export interface Me {
  authenticated: boolean
  // 登录态：unauthenticated 未登录 / token_expired 令牌过期须重登 / ok / demo / refresh_unavailable
  authState?: 'unauthenticated' | 'token_expired' | 'ok' | 'demo' | 'refresh_unavailable'
  reLoginRequired?: boolean
  loginUrl?: string
  error?: string
  username?: string
  displayName?: string
  email?: string
  roles?: string[]
  storeCode?: string
  regionCode?: string
  costCenter?: string
  demo?: boolean
  oidcEnabled?: boolean
  demoEnabled?: boolean
}

export interface SystemCard {
  system: 'ordering' | 'erp' | 'mes' | 'hr' | 'tms' | 'wms' | 'finance'
  displayName: string
  description: string
  entryUrl: string
}

export interface TodoItem {
  title: string
  count: number
  link: string
}

export interface SystemTodos {
  system: string
  displayName: string
  // ok 正常 / unauthorized 令牌或权限问题 / unavailable 系统不可用（三态可辨）
  status: 'ok' | 'unauthorized' | 'unavailable'
  reason?: 'token_expired' | 'forbidden' | 'timeout' | 'unavailable' | string
  total: number
  items: TodoItem[]
}

export interface TodosResult {
  total: number
  systems: SystemTodos[]
  authState?: Me['authState']
  // 明确 re-login 信号：true 时前端提示重新登录，不静默失效
  reLoginRequired: boolean
  loginUrl?: string
}

/** 跨系统事件核对报表行（口径见 docs/事件契约总表.md，数据源接入前 rows 为空） */
export interface EventHealthRow {
  topic: string
  eventType: string
  producer: string
  produced: number
  consumers: { system: string; consumed: number; skipped: number; failed: number; deadLetter: number }[]
  diff: number
}

export interface EventHealth {
  status: 'not_connected' | 'ok' | 'diff_alert'
  date: string
  rows: EventHealthRow[]
  message?: string
}

/** 待办状态文案：区分令牌过期 / 无权限 / 系统不可用，供卡片与汇总共用（纯函数可单测） */
export function todoStatusLabel(sys: SystemTodos | undefined): string {
  if (!sys) return '待办加载中…'
  if (sys.status === 'ok') return `待办 ${sys.total} 项`
  if (sys.status === 'unauthorized' && sys.reason === 'forbidden') return '无该系统访问权限'
  if (sys.status === 'unauthorized') return '登录已过期，请重新登录'
  if (sys.reason === 'timeout') return '待办暂不可达（响应超时）'
  return '待办暂不可达（系统维护或未启动）'
}

// 子路径部署（nginx /portal/）时 BASE_URL=/portal/，接口路径随之带前缀
const API_BASE = import.meta.env.BASE_URL.replace(/\/$/, '')

async function getJson<T>(url: string): Promise<{ status: number; body: T }> {
  const resp = await fetch(url, { credentials: 'same-origin' })
  const body = (await resp.json().catch(() => ({}))) as T
  return { status: resp.status, body }
}

/** 当前用户；未登录返回 authenticated=false（BFF 401） */
export async function fetchMe(): Promise<Me> {
  const { body } = await getJson<Me>(`${API_BASE}/api/me`)
  return body
}

/** 系统入口卡片（BFF 已按角色过滤，前端只渲染） */
export async function fetchCards(): Promise<SystemCard[]> {
  const { body } = await getJson<{ cards: SystemCard[] }>(`${API_BASE}/api/portal/cards`)
  return body.cards ?? []
}

/** 跨系统待办汇总：单系统降级保留其余；令牌过期时带 reLoginRequired 明确信号（含 401 响应） */
export async function fetchTodos(): Promise<TodosResult> {
  const { body } = await getJson<TodosResult>(`${API_BASE}/api/portal/todos`)
  return {
    total: body.total ?? 0,
    systems: body.systems ?? [],
    authState: body.authState,
    reLoginRequired: !!body.reLoginRequired,
    loginUrl: body.loginUrl,
  }
}

/** 跨系统事件核对报表（预留展示位：数据源未接入时 status=not_connected、rows 为空） */
export async function fetchEventHealth(): Promise<EventHealth> {
  const { body } = await getJson<EventHealth>(`${API_BASE}/api/portal/event-health`)
  return { status: body.status ?? 'not_connected', date: body.date ?? '', rows: body.rows ?? [], message: body.message }
}

/** 重新登录跳转地址（BFF 登录入口，带子路径前缀） */
export function loginEntryUrl(loginUrl?: string): string {
  return loginUrl ? `${API_BASE}${loginUrl}` : `${API_BASE}/api/auth/login`
}

/** 统一退出：BFF 清本地会话并返回 Keycloak end-session 地址，前端跳转完成单点登出 */
export async function logout(): Promise<string> {
  const resp = await fetch(`${API_BASE}/api/auth/logout`, { method: 'POST', credentials: 'same-origin' })
  const body = (await resp.json().catch(() => ({}))) as { logoutUrl?: string }
  return body.logoutUrl ?? `${API_BASE}/login`
}

/** 演示登录（仅 OIDC 关闭 + demo 开关时 BFF 才放行） */
export async function demoLogin(role: string): Promise<boolean> {
  const resp = await fetch(`${API_BASE}/api/auth/demo-login?role=${encodeURIComponent(role)}`, {
    credentials: 'same-origin',
  })
  return resp.ok
}

/**
 * 角色 → 可见系统（与 BFF SystemCatalog 同口径的纯函数镜像）。
 * 仅供前端单测与无 BFF 时的降级展示参考；权威过滤在 BFF，前端隐藏不等于权限控制。
 */
export const ROLE_VISIBLE_SYSTEMS: Record<string, string[]> = {
  'group-admin': ['ordering', 'erp', 'mes', 'hr', 'tms', 'wms', 'finance'],
  'hq-purchasing': ['ordering', 'erp'],
  'area-manager': ['ordering', 'erp'],
  // 店长复用进 HR 做本店排班审批（与 BFF SystemCatalog 同口径）
  'store-manager': ['ordering', 'hr', 'finance'],
  'procurement-specialist': ['ordering', 'erp'],
  warehouse: ['erp'],
  logistics: ['erp'],
  // 中央厨房生产岗只进 MES（与 BFF SystemCatalog 同口径）
  'production-manager': ['mes'],
  // operator 复用：MES 操作工 + WMS 仓储作业员（与 BFF/WMS 本地角色同名直映）
  operator: ['mes', 'wms'],
  quality: ['mes'],
  // 人事岗/普通员工只进 HR（与 BFF SystemCatalog 同口径）
  'hr-admin': ['hr'],
  employee: ['hr'],
  // 调度/司机只进 TMS（与 BFF SystemCatalog 同口径）
  dispatcher: ['tms'],
  driver: ['tms'],
  // 仓储管理员只进 WMS（与 BFF 同口径）；既有 warehouse（ERP 仓库账）
  // 不自动扩权进 WMS，作业员复用 operator（见上）
  'warehouse-admin': ['wms'],
  'finance-accountant': ['finance'],
  'finance-reviewer': ['finance'],
  cashier: ['finance'],
  'executive-readonly': ['ordering', 'erp', 'mes', 'hr', 'tms', 'wms', 'finance'],
}

export function visibleSystemsForRoles(roles: string[]): string[] {
  const order = ['ordering', 'erp', 'mes', 'hr', 'tms', 'wms', 'finance']
  const set = new Set<string>()
  for (const role of roles) {
    for (const s of ROLE_VISIBLE_SYSTEMS[role] ?? []) set.add(s)
  }
  return order.filter((s) => set.has(s))
}
