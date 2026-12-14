import http, { requestData } from './http'

export interface MeetingItem {
  id: number
  title: string
  plannedDurationSec: number
  actualDurationSec: number
  videoPath?: string | null
  audioPath?: string | null
  hasVideo: boolean
  hasAudio: boolean
  videoFileSize?: number | null
  meetingStatus: number
  meetingStatusLabel: string
  transcribeStatus?: number | null
  transcribeStatusLabel: string
  startTime: string
  endTime?: string | null
  createTime: string
}

export interface StartMeetingPayload {
  title: string
  plannedDurationSec: number
}

export function startMeetingApi(payload: StartMeetingPayload) {
  return requestData<MeetingItem>(http.post('/meetings/start', payload))
}

export function uploadMeetingRecordingApi(
  meetingId: number,
  blob: Blob,
  actualDurationSec: number,
  onProgress?: (percent: number) => void
) {
  const formData = new FormData()
  formData.append('file', blob, `meeting_${meetingId}.webm`)
  formData.append('actualDurationSec', String(Math.max(1, Math.round(actualDurationSec))))

  return requestData<MeetingItem>(
    http.post(`/meetings/${meetingId}/upload`, formData, {
      timeout: 600_000,
      headers: { 'Content-Type': 'multipart/form-data' },
      onUploadProgress: (evt) => {
        if (onProgress && evt.total && evt.total > 0) {
          onProgress(Math.min(100, Math.round((evt.loaded * 100) / evt.total)))
        }
      }
    })
  )
}

export function cancelMeetingApi(meetingId: number) {
  return requestData<null>(http.post(`/meetings/${meetingId}/cancel`))
}

export function listMeetingsApi() {
  return requestData<MeetingItem[]>(http.get('/meetings'))
}

export function getMeetingDetailApi(meetingId: number) {
  return requestData<MeetingItem>(http.get(`/meetings/${meetingId}`))
}

export function deleteMeetingApi(meetingId: number) {
  return requestData<null>(http.delete(`/meetings/${meetingId}`))
}

/**
 * 拼接使用认证 Cookie 的 Range 视频流地址，供 <video src="..."> 直接拖动播放
 */
export function buildVideoStreamUrl(meetingId: number): string {
  return `/api/meetings/${meetingId}/video`
}

/**
 * 拼接使用认证 Cookie 的 WAV 音频下载地址
 */
export function buildAudioDownloadUrl(meetingId: number): string {
  return `/api/meetings/${meetingId}/audio`
}
