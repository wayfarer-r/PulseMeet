import http, { requestData } from './http'
import type { UserProfile } from '@/stores/auth'

export interface RegisterPayload {
  username: string
  password: string
  memberName: string
  contact: string
}

export interface LoginPayload {
  username: string
  password: string
}

export interface LoginResponse {
  token: string
  user: UserProfile
}

export interface UpdateProfilePayload {
  memberName: string
  contact: string
}

export function registerApi(payload: RegisterPayload) {
  return requestData<UserProfile>(http.post('/auth/register', payload))
}

export function loginApi(payload: LoginPayload) {
  return requestData<LoginResponse>(http.post('/auth/login', payload))
}

export function logoutApi() {
  return requestData<null>(http.post('/auth/logout'))
}

export function fetchCurrentUserApi() {
  return requestData<UserProfile>(http.get('/auth/me'))
}

export function updateProfileApi(payload: UpdateProfilePayload) {
  return requestData<UserProfile>(http.put('/auth/profile', payload))
}
