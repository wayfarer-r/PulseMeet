import http, { requestData } from './http'

export interface SystemHealthInfo {
  service: string
  status: string
  databaseConnected: boolean
  registeredUsers: number
  storageRoot: string
  storageReady: boolean
  ffmpegAvailable: boolean
  ffmpegVersion: string
  whisperMode: string
  llmEnhanced: boolean
}

export function fetchSystemHealth() {
  return requestData<SystemHealthInfo>(http.get('/health'))
}
