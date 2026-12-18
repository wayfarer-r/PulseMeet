import axios from 'axios'
import http, { requestData, type ApiResult } from './http'

export interface MeetingRoomSession {
  meetingId: number
  title: string
  hostName: string
  meetingCode: string
  inviteUrl: string
  localInviteUrl: string
  serverUrl: string
  roomName: string
  token: string
  identity: string
  displayName: string
  role: 'HOST' | 'PARTICIPANT'
  requiresPassword: boolean
  allowParticipantMic: boolean
  allowParticipantCamera: boolean
  expiresAt: string
}

export interface PublicMeetingRoomInfo {
  meetingCode: string
  title: string
  hostName: string
  status: 'ACTIVE' | 'ENDED' | 'EXPIRED'
  requiresPassword: boolean
  allowParticipantMic: boolean
  allowParticipantCamera: boolean
  startedAt: string
  expiresAt: string
}

export interface OpenMeetingRoomPayload {
  password?: string
  allowParticipantMic?: boolean
  allowParticipantCamera?: boolean
}

export interface JoinMeetingRoomPayload {
  nickname: string
  password?: string
}

/**
 * 参会者免登录公共请求实例：不携带本地登录 token，也不触发 /auth 登录页强跳
 */
const publicHttp = axios.create({
  baseURL: '/api',
  timeout: 20000
})

async function requestPublicData<T>(promise: Promise<{ data: ApiResult<T> }>): Promise<T> {
  const res = await promise
  if (res.data.code !== 200) {
    throw new Error(res.data.message || '请求失败')
  }
  return res.data.data
}

export function openMeetingRoomApi(meetingId: number, payload: OpenMeetingRoomPayload = {}) {
  return requestData<MeetingRoomSession>(http.post(`/meetings/${meetingId}/room/open`, payload))
}

export function closeMeetingRoomApi(meetingId: number) {
  return requestData<null>(http.post(`/meetings/${meetingId}/room/close`))
}

export function muteParticipantApi(meetingId: number, identity: string, trackSid: string, muted = true) {
  return requestData<null>(
    http.post(`/meetings/${meetingId}/room/participants/${encodeURIComponent(identity)}/mute`, {
      trackSid,
      muted
    })
  )
}

export function grantParticipantPublishApi(
  meetingId: number,
  identity: string,
  allowMic: boolean,
  allowCamera = true
) {
  return requestData<null>(
    http.post(`/meetings/${meetingId}/room/participants/${encodeURIComponent(identity)}/publish-permission`, {
      allowMic,
      allowCamera
    })
  )
}

export function kickParticipantApi(meetingId: number, identity: string) {
  return requestData<null>(
    http.post(`/meetings/${meetingId}/room/participants/${encodeURIComponent(identity)}/kick`)
  )
}

export function getPublicMeetingRoomInfoApi(code: string) {
  return requestPublicData<PublicMeetingRoomInfo>(
    publicHttp.get(`/public/meeting-rooms/${encodeURIComponent(code.trim())}`)
  )
}

export function joinPublicMeetingRoomApi(code: string, payload: JoinMeetingRoomPayload) {
  return requestPublicData<MeetingRoomSession>(
    publicHttp.post(`/public/meeting-rooms/${encodeURIComponent(code.trim())}/join`, payload)
  )
}
