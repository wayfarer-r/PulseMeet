import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { TOKEN_STORAGE_KEY } from '@/api/http'
import {
  fetchCurrentUserApi,
  loginApi,
  logoutApi,
  registerApi,
  updateProfileApi,
  type LoginPayload,
  type RegisterPayload,
  type UpdateProfilePayload
} from '@/api/auth'

export interface UserProfile {
  id: number
  username: string
  memberName: string
  contact: string
  userType: number
  userTypeLabel?: string
  memberStartTime?: string | null
  memberEndTime?: string | null
  remainingDays: number
  maxMeetingDurationSec: number
  createTime?: string
}

export const useAuthStore = defineStore('auth', () => {
  const token = ref<string>(localStorage.getItem(TOKEN_STORAGE_KEY) || '')
  const user = ref<UserProfile | null>(null)
  const profileLoaded = ref<boolean>(false)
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
    profileLoaded.value = Boolean(profile)
  }

  function setRecordingState(recording: boolean) {
    isRecordingMeeting.value = recording
  }

  async function login(payload: LoginPayload) {
    const res = await loginApi(payload)
    setToken(res.token)
    setUser(res.user)
    return res
  }

  async function registerAndLogin(payload: RegisterPayload) {
    await registerApi(payload)
    return login({ username: payload.username, password: payload.password })
  }

  async function fetchProfile(force = false) {
    if (!token.value) return null
    if (profileLoaded.value && !force && user.value) {
      return user.value
    }
    try {
      const profile = await fetchCurrentUserApi()
      setUser(profile)
      return profile
    } catch (err) {
      clearSession()
      throw err
    }
  }

  async function updateProfile(payload: UpdateProfilePayload) {
    const updated = await updateProfileApi(payload)
    setUser(updated)
    return updated
  }

  async function logout() {
    try {
      if (token.value) {
        await logoutApi()
      }
    } finally {
      clearSession()
    }
  }

  function clearSession() {
    setToken('')
    user.value = null
    profileLoaded.value = false
    isRecordingMeeting.value = false
  }

  function handleStorageSync(event: StorageEvent) {
    if (event.key !== null && event.key !== TOKEN_STORAGE_KEY) {
      return
    }
    const nextToken = event.key === null ? '' : (event.newValue ?? localStorage.getItem(TOKEN_STORAGE_KEY) ?? '')
    if (nextToken === token.value) {
      return
    }
    token.value = nextToken
    user.value = null
    profileLoaded.value = false
    if (!nextToken) {
      isRecordingMeeting.value = false
    }
  }

  if (typeof window !== 'undefined') {
    window.addEventListener('storage', handleStorageSync)
  }

  return {
    token,
    user,
    profileLoaded,
    isRecordingMeeting,
    isAuthenticated,
    isMember,
    setToken,
    setUser,
    setRecordingState,
    login,
    registerAndLogin,
    fetchProfile,
    updateProfile,
    logout,
    clearSession
  }
})
