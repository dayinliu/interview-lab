/**
 * 管理运营 API（docs/v2/05 §5.4.7，前缀 /api/admin）
 * O1~O6：驾驶舱总览/趋势/待办/审计日志/系统配置列表与更新
 * （O7 为服务间 internal 审计归口，前端不调用）
 */
import { httpGet, httpPut } from '@/utils/http'
import type { AdminOverviewVO, AdminTodoVO, AdminTrendPoint, AuditLogVO, ConfigVO, PageQuery, PageResult } from './types'

const BASE = '/api/admin'

/** O1 驾驶舱总览（六卡指标） */
export function adminOverview(): Promise<AdminOverviewVO> {
  return httpGet(`${BASE}/dashboard/overview`)
}

/** O2 驾驶舱趋势（days ≤90） */
export function adminTrend(days = 30): Promise<AdminTrendPoint[]> {
  return httpGet(`${BASE}/dashboard/trend`, { days })
}

/** O3 待办清单 */
export function adminTodos(): Promise<AdminTodoVO[]> {
  return httpGet(`${BASE}/dashboard/todos`)
}

/** O4 审计日志（分页） */
export function adminAuditLogs(params: PageQuery & { action?: string; actorId?: number }): Promise<PageResult<AuditLogVO>> {
  return httpGet(`${BASE}/audit-logs`, params)
}

/** O5 系统配置列表 */
export function adminConfigs(): Promise<ConfigVO[]> {
  return httpGet(`${BASE}/configs`)
}

/** O6 更新配置项 */
export function adminUpdateConfig(key: string, value: string): Promise<null> {
  return httpPut(`${BASE}/configs/${key}`, { value })
}
