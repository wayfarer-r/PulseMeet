import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { TOKEN_STORAGE_KEY } from '@/api/http'

export interface UserProfile {
  id: number
  username: string
  memberName: string
  contact: string
  userType: number
  memberStartTime?: string | null
  memberEndTime?: string | null
  remainingDays: number
  maxMeetingDurationSec: number
}

export const useAuthStore = defineStore('auth', () => {
  const token = ref<string>(localStorage.getItem(TOKEN_STORAGE_KEY) || '')
  const user = ref<UserProfile | null>(null)
  /**
   * 会议录制状态标志：用于退出登录前拦截提醒
   */
  const isRecordingMeeting = ref<boolean>(false)

  const isAuthenticated = computed(() => Boolean(token.value))
  const isMember = computed(() => user.value?.userType === 1 && (user.value?.remainingDays ?? 0) > 0)

  function setToken(nextToken: string) {
    token.value = nextToken
    if (nextToken) {
      localStorage.setItem(TOKEN_STORAGE_KEY, nextToken)
    } else {
      localStorage.removeItem(TOKEN_STORAGE_KEY)
    }
  }

  function setUser(profile: UserProfile | null) {
    user.value = profile
  }

  function setRecordingState(recording: boolean) {
    isRecordingMeeting.value = recording
  }

  function clearSession() {
    setToken('')
    user.value = null
    isRecordingMeeting.value = false
  }

  return {
    token,
    user,
    isRecordingMeeting,
    isAuthenticated,
    isMember,
    setToken,
    setUser,
    setRecordingState,
    clearSession
  }
})
