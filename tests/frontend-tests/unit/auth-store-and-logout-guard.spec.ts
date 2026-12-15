import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { mount, flushPromises } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'

const authApiMocks = vi.hoisted(() => ({
  loginApi: vi.fn(),
  registerApi: vi.fn(),
  logoutApi: vi.fn(),
  fetchCurrentUserApi: vi.fn(),
  updateProfileApi: vi.fn()
}))

const msgBoxMocks = vi.hoisted(() => ({
  alert: vi.fn(),
  confirm: vi.fn()
}))

vi.mock('@/api/auth', () => authApiMocks)
vi.mock('element-plus', async () => {
  const actual = await vi.importActual<any>('element-plus')
  return {
    ...actual,
    ElMessage: {
      success: vi.fn(),
      warning: vi.fn(),
      error: vi.fn(),
      info: vi.fn()
    },
    ElMessageBox: msgBoxMocks
  }
})

import { useAuthStore } from '@/stores/auth'
import { TOKEN_STORAGE_KEY } from '@/api/http'
import AppShell from '@/layouts/AppShell.vue'

describe('M1/M2 前端认证状态管理、录制中退出拦截保护与多标签页会话专项测试', () => {
  beforeEach(() => {
    localStorage.clear()
    setActivePinia(createPinia())
    vi.clearAllMocks()
  })

  it('IT-01 & M2-TC-01: registerAndLogin 串联调用注册与登录接口，持久化 Token 并正确计算会员状态', async () => {
    authApiMocks.registerApi.mockResolvedValueOnce({
      id: 101,
      username: 'fe_user',
      memberName: '前端测试员',
      contact: '13800138000',
      userType: 0,
      remainingDays: 0,
      maxMeetingDurationSec: 180
    })
    authApiMocks.loginApi.mockResolvedValueOnce({
      token: 'uuid-token-101',
      user: {
        id: 101,
        username: 'fe_user',
        memberName: '前端测试员',
        contact: '13800138000',
        userType: 0,
        remainingDays: 0,
        maxMeetingDurationSec: 180
      }
    })

    const store = useAuthStore()
    await store.registerAndLogin({
      username: 'fe_user',
      password: 'Pulse123',
      memberName: '前端测试员',
      contact: '13800138000'
    })

    expect(authApiMocks.registerApi).toHaveBeenCalledTimes(1)
    expect(authApiMocks.loginApi).toHaveBeenCalledWith({
      username: 'fe_user',
      password: 'Pulse123'
    })
    expect(store.token).toBe('uuid-token-101')
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBe('uuid-token-101')
    expect(store.isAuthenticated).toBe(true)
    expect(store.isMember).toBe(false)

    // 升级会员后 isMember 立即响应式变为 true；过期 remainingDays=0 时自动为 false
    store.setUser({
      id: 101,
      username: 'fe_user',
      memberName: '前端测试员',
      contact: '13800138000',
      userType: 1,
      remainingDays: 30,
      maxMeetingDurationSec: 3600
    })
    expect(store.isMember).toBe(true)

    store.setUser({
      id: 101,
      username: 'fe_user',
      memberName: '前端测试员',
      contact: '13800138000',
      userType: 1,
      remainingDays: 0,
      maxMeetingDurationSec: 180
    })
    expect(store.isMember).toBe(false)
  })

  it('M2-TC-04 & M2-TC-05: fetchProfile 服务端鉴权失效时自动清理本地残留凭证', async () => {
    localStorage.setItem(TOKEN_STORAGE_KEY, 'expired-token')
    setActivePinia(createPinia())
    const store = useAuthStore()
    authApiMocks.fetchCurrentUserApi.mockRejectedValueOnce(new Error('401 Unauthorized'))

    await expect(store.fetchProfile()).rejects.toThrow('401')
    expect(store.token).toBe('')
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull()
    expect(store.isAuthenticated).toBe(false)
  })

  it('IT-06 & M2-TC-06: AppShell 录制进行中点击「安全退出登录」强制弹窗阻断，结束后允许正常退出', async () => {
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/auth', name: 'auth', component: { template: '<div>Auth</div>' } },
        {
          path: '/',
          component: AppShell,
          children: [
            { path: 'dashboard', name: 'dashboard', component: { template: '<div>Dash</div>' } }
          ]
        }
      ]
    })
    await router.push('/dashboard')
    await router.isReady()

    const store = useAuthStore()
    store.setToken('active-rec-token')
    store.setUser({
      id: 202,
      username: 'rec_user',
      memberName: '录制员',
      contact: '13800138000',
      userType: 1,
      remainingDays: 30,
      maxMeetingDurationSec: 3600
    })

    const wrapper = mount(AppShell, {
      global: {
        plugins: [router]
      }
    })

    // 1. 会议正在录制中 -> 点击安全退出登录必须弹窗阻断且不调用 logoutApi
    store.setRecordingState(true)
    msgBoxMocks.alert.mockResolvedValueOnce('confirm')

    const logoutBtn = wrapper.findAll('button').find((b) => b.text().includes('安全退出登录'))
    expect(logoutBtn).toBeDefined()
    await logoutBtn!.trigger('click')
    await flushPromises()

    expect(msgBoxMocks.alert).toHaveBeenCalledTimes(1)
    expect(authApiMocks.logoutApi).not.toHaveBeenCalled()
    expect(store.isAuthenticated).toBe(true)

    // 2. 会议录制结束归档后 -> 点击安全退出并确认，销毁凭证跳转 /auth
    store.setRecordingState(false)
    msgBoxMocks.confirm.mockResolvedValueOnce('confirm')
    authApiMocks.logoutApi.mockResolvedValueOnce(null)

    await logoutBtn!.trigger('click')
    await flushPromises()

    expect(msgBoxMocks.confirm).toHaveBeenCalledTimes(1)
    expect(authApiMocks.logoutApi).toHaveBeenCalledTimes(1)
    expect(store.isAuthenticated).toBe(false)
    expect(router.currentRoute.value.path).toBe('/auth')
  })

  it('ADV-13: 同浏览器跨标签页切换不同账号登录时 localStorage storage 事件同步检测', async () => {
    const store = useAuthStore()
    store.setToken('token-user-A')
    store.setUser({
      id: 1,
      username: 'user_a',
      memberName: '用户A',
      contact: '13800138001',
      userType: 0,
      remainingDays: 0,
      maxMeetingDurationSec: 180
    })

    // 模拟另一标签页登录了用户 B 并改写了 localStorage 中的 pulsemeet_token
    localStorage.setItem(TOKEN_STORAGE_KEY, 'token-user-B')
    window.dispatchEvent(
      new StorageEvent('storage', {
        key: TOKEN_STORAGE_KEY,
        oldValue: 'token-user-A',
        newValue: 'token-user-B'
      })
    )
    await flushPromises()

    // 高标准预期：跨标签页凭证被替换后，当前未刷新标签页的 Pinia 内存 token 应同步感知更新或失效，避免界面显示用户A却用用户B凭证发请求
    expect(store.token).toBe('token-user-B')
  })
})
