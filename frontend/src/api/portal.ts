// 门户 BFF 接口封装：前端不接触任何令牌，只靠 BFF 的 HttpOnly 会话 Cookie（credentials: same-origin）

export interface Me {
  authenticated: boolean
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
  status: 'ok' | 'unavailable'
  total: number
  items: TodoItem[]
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

/** 跨系统待办汇总（单系统不可达时该项 status=unavailable） */
export async function fetchTodos(): Promise<{ total: number; systems: SystemTodos[] }> {
  const { body } = await getJson<{ total: number; systems: SystemTodos[] }>(`${API_BASE}/api/portal/todos`)
  return { total: body.total ?? 0, systems: body.systems ?? [] }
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
