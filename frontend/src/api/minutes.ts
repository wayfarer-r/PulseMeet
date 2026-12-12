import http, { requestData, TOKEN_STORAGE_KEY } from './http'

export interface TranscriptSegmentItem {
  id: number
  startSec: number
  endSec: number
  text: string
}

export interface TranscribeProgressEvent {
  meetingId: number
  stage: string
  stageLabel: string
  percent: number
  transcribeStatus: number
  message: string
  timestamp?: string
}

export interface MinutesListItem {
  id: number
  meetingId: number
  title: string
  snippet: string
  matchCount: number
  transcribeStatus: number
  transcribeStatusLabel: string
  errorMsg?: string | null
  filePath?: string | null
  hasVideo: boolean
  actualDurationSec: number
  meetingStartTime: string
  createTime: string
  updateTime: string
}

export interface MinutesDetail {
  id: number
  meetingId: number
  title: string
  content?: string | null
  segments: TranscriptSegmentItem[]
  summaryMd?: string | null
  filePath?: string | null
  transcribeStatus: number
  transcribeStatusLabel: string
  errorMsg?: string | null
  hasVideo: boolean
  hasAudio: boolean
  actualDurationSec: number
  meetingStartTime: string
  createTime: string
  updateTime: string
}

export interface MinutesSearchResult {
  keyword: string
  totalMeetings: number
  totalMatches: number
  items: MinutesListItem[]
}

export interface MinutesSearchParams {
  keyword?: string
  startDate?: string
  endDate?: string
  status?: number | null
}

export interface UpdateMinutesPayload {
  title: string
  summaryMd: string
  content: string
  segments?: TranscriptSegmentItem[]
}

export function listMinutesApi() {
  return requestData<MinutesListItem[]>(http.get('/minutes'))
}

export function searchMinutesApi(params: MinutesSearchParams) {
  return requestData<MinutesSearchResult>(http.get('/minutes/search', { params }))
}

export function getMinutesDetailApi(meetingId: number) {
  return requestData<MinutesDetail>(http.get(`/minutes/${meetingId}`))
}

export function updateMinutesApi(meetingId: number, payload: UpdateMinutesPayload) {
  return requestData<MinutesDetail>(http.put(`/minutes/${meetingId}`, payload))
}

export function retranscribeMinutesApi(meetingId: number) {
  return requestData<TranscribeProgressEvent>(http.post(`/minutes/${meetingId}/retranscribe`))
}

export function buildMinutesExportUrl(meetingId: number, format: 'md' | 'txt' = 'md'): string {
  const token = encodeURIComponent(localStorage.getItem(TOKEN_STORAGE_KEY) || '')
  return `/api/minutes/${meetingId}/export?format=${format}&token=${token}`
}

/**
 * 订阅指定会议的 SSE 转录进度流
 * 返回关闭订阅的清理函数，供组件卸载或切换会议时释放连接
 */
export function subscribeTranscribeProgress(
  meetingId: number,
  callbacks: {
    onProgress: (evt: TranscribeProgressEvent) => void
    onError?: () => void
  }
): () => void {
  const token = encodeURIComponent(localStorage.getItem(TOKEN_STORAGE_KEY) || '')
  const url = `/api/minutes/${meetingId}/progress?token=${token}`
  const source = new EventSource(url)

  const handleProgress = (raw: MessageEvent) => {
    try {
      const parsed = JSON.parse(raw.data) as TranscribeProgressEvent
      callbacks.onProgress(parsed)
      if (parsed.transcribeStatus === 2 || parsed.transcribeStatus === 3) {
        source.close()
      }
    } catch {
      // ignore malformed payload
    }
  }

  source.addEventListener('progress', handleProgress as EventListener)
  source.onerror = () => {
    source.close()
    callbacks.onError?.()
  }

  return () => {
    source.removeEventListener('progress', handleProgress as EventListener)
    source.close()
  }
}
