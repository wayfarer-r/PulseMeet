import axios, { type AxiosResponse } from 'axios'
import { ElMessage } from 'element-plus'

export interface ApiResult<T = unknown> {
  code: number
  message: string
  data: T
  timestamp?: string
}

export const TOKEN_STORAGE_KEY = 'pulsemeet_token'

const http = axios.create({
  baseURL: '/api',
  timeout: 60000
})

http.interceptors.request.use((config) => {
  const token = localStorage.getItem(TOKEN_STORAGE_KEY)
  if (token) {
    config.headers.set('token', token)
  }
  return config
})

http.interceptors.response.use(
  (response: AxiosResponse<ApiResult>) => {
    const payload = response.data
    if (payload && typeof payload.code === 'number') {
      if (payload.code === 200) {
        return response
      }
      if (payload.code === 401) {
        localStorage.removeItem(TOKEN_STORAGE_KEY)
        if (window.location.pathname !== '/auth') {
          window.location.href = '/auth'
        }
      }
      ElMessage.error(payload.message || '请求处理失败')
      return Promise.reject(new Error(payload.message || '请求处理失败'))
    }
    return response
  },
  (error) => {
    const status = error?.response?.status
    const msg = error?.response?.data?.message || error?.message || '网络连接异常'
    if (status === 401) {
      localStorage.removeItem(TOKEN_STORAGE_KEY)
      if (window.location.pathname !== '/auth') {
        window.location.href = '/auth'
      }
    }
    ElMessage.error(msg)
    return Promise.reject(error)
  }
)

export async function requestData<T>(promise: Promise<AxiosResponse<ApiResult<T>>>): Promise<T> {
  const res = await promise
  return res.data.data
}

export default http
