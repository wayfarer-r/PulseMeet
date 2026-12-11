import http, { requestData } from './http'
import type { UserProfile } from '@/stores/auth'

export interface MembershipPlan {
  code: string
  name: string
  days: number
  amount: number
  description: string
  recommended: boolean
  features: string[]
}

export interface RechargeLogItem {
  id: number
  orderNo: string
  planCode: string
  planName: string
  addDays: number
  amount: number
  beforeEndTime: string | null
  afterEndTime: string
  createTime: string
}

export interface RechargeResult {
  log: RechargeLogItem
  user: UserProfile
}

export function fetchMembershipPlansApi() {
  return requestData<MembershipPlan[]>(http.get('/membership/plans'))
}

export function rechargeMembershipApi(planCode: string) {
  return requestData<RechargeResult>(http.post('/membership/recharge', { planCode }))
}

export function fetchRechargeLogsApi() {
  return requestData<RechargeLogItem[]>(http.get('/membership/logs'))
}
