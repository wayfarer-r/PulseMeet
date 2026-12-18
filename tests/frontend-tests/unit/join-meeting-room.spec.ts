import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { DisconnectReason } from 'livekit-client'
import JoinMeetingView from '@/views/JoinMeetingView.vue'

const apiMock = vi.hoisted(() => ({
  getPublicMeetingRoomInfoApi: vi.fn(),
  joinPublicMeetingRoomApi: vi.fn(),
  openMeetingRoomApi: vi.fn(),
  closeMeetingRoomApi: vi.fn(),
  muteParticipantApi: vi.fn(),
  grantParticipantPublishApi: vi.fn(),
  kickParticipantApi: vi.fn()
}))

let capturedCallbacks: any = null
const clientMock = vi.hoisted(() => ({
  connect: vi.fn(),
  setMicrophoneEnabled: vi.fn(),
  setCameraEnabled: vi.fn(),
  sendChat: vi.fn(),
  setHandRaised: vi.fn(),
  unlockAudioPlayback: vi.fn(),
  disconnect: vi.fn()
}))

const msgMock = vi.hoisted(() => ({
  success: vi.fn(),
  warning: vi.fn(),
  info: vi.fn(),
  error: vi.fn()
}))

vi.mock('@/api/meetingRoom', () => apiMock)
vi.mock('@/utils/liveMeetingClient', () => ({
  LiveMeetingClient: function (callbacks: any) {
    capturedCallbacks = callbacks
    return clientMock
  }
}))
vi.mock('element-plus', async () => {
  const actual = await vi.importActual<any>('element-plus')
  return { ...actual, ElMessage: msgMock }
})

describe('参会者免登录入会与实时互动页 (JoinMeetingView)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    capturedCallbacks = null
    clientMock.connect.mockResolvedValue(undefined)
    clientMock.unlockAudioPlayback.mockResolvedValue(undefined)
    clientMock.setMicrophoneEnabled.mockResolvedValue(true)
    clientMock.setCameraEnabled.mockResolvedValue(true)
    clientMock.setHandRaised.mockResolvedValue(undefined)
    clientMock.disconnect.mockResolvedValue(undefined)
    clientMock.sendChat.mockImplementation(async (text: string) => ({
      id: 'chat-1',
      senderIdentity: 'p-abc',
      senderName: '李华',
      isHost: false,
      text,
      timestamp: Date.now()
    }))
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  async function mountJoinPage(code = '839201475') {
    const pinia = createPinia()
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/join/:code', component: JoinMeetingView, meta: { public: true } },
        { path: '/auth', component: { template: '<div>auth</div>' }, meta: { public: true } },
        { path: '/dashboard', component: { template: '<div>dashboard</div>' } }
      ]
    })
    await router.push(`/join/${code}`)
    const wrapper = mount(RouterView, {
      global: {
        plugins: [pinia, router],
        stubs: {
          ElSwitch: {
            props: ['modelValue', 'disabled'],
            template: `<input type="checkbox" :checked="modelValue" :disabled="disabled" @change="$emit('update:modelValue', $event.target.checked)" />`
          },
          ElInput: {
            props: ['modelValue', 'id', 'type', 'placeholder', 'maxlength'],
            template: `<input :id="id" :type="type || 'text'" :value="modelValue" :placeholder="placeholder" @input="$emit('update:modelValue', $event.target.value)" />`
          }
        }
      }
    })
    await flushPromises()
    return { wrapper, router }
  }

  it('免登录查询会议信息后展示候场页，未输入昵称拦截，加入后可开麦、举手、发聊天与收到散会通知', async () => {
    apiMock.getPublicMeetingRoomInfoApi.mockResolvedValueOnce({
      meetingCode: '839201475',
      title: 'Q4 架构联合评审会',
      hostName: '张主持人',
      status: 'ACTIVE',
      requiresPassword: false,
      allowParticipantMic: true,
      allowParticipantCamera: true,
      startedAt: '2026-12-18 17:00:00',
      expiresAt: '2026-12-18 18:00:00'
    })
    apiMock.joinPublicMeetingRoomApi.mockResolvedValueOnce({
      meetingId: 101,
      title: 'Q4 架构联合评审会',
      hostName: '张主持人',
      meetingCode: '839201475',
      inviteUrl: 'http://10.160.204.77:3000/join/839201475',
      localInviteUrl: 'http://localhost:3000/join/839201475',
      serverUrl: 'ws://10.160.204.77:7880',
      roomName: 'pm_101_room',
      token: 'viewer-jwt-token',
      identity: 'p-abc',
      displayName: '李华',
      role: 'PARTICIPANT',
      requiresPassword: false,
      allowParticipantMic: true,
      allowParticipantCamera: true,
      expiresAt: '2026-12-18 18:00:00'
    })

    const { wrapper } = await mountJoinPage('839201475')
    expect(wrapper.text()).toContain('Q4 架构联合评审会')
    expect(wrapper.text()).toContain('839 201 475')
    expect(wrapper.text()).toContain('张主持人')
    expect(wrapper.text()).not.toContain('腾讯会议')

    const joinBtn = wrapper.findAll('button').find((b) => b.text().includes('加入会议'))!
    await joinBtn.trigger('click')
    expect(msgMock.warning).toHaveBeenCalledWith('请输入您的参会昵称')
    expect(apiMock.joinPublicMeetingRoomApi).not.toHaveBeenCalled()

    await wrapper.get('#join-nickname').setValue('李华')
    await joinBtn.trigger('click')
    await flushPromises()

    expect(apiMock.joinPublicMeetingRoomApi).toHaveBeenCalledWith('839201475', {
      nickname: '李华',
      password: undefined
    })
    expect(clientMock.connect).toHaveBeenCalledWith('ws://10.160.204.77:7880', 'viewer-jwt-token')
    expect(wrapper.text()).toContain('安全会议中')
    expect(wrapper.text()).toContain('李华')
    expect(wrapper.find('[data-testid="welcome-banner"]').exists()).toBe(false)

    // 切换麦克风与举手
    const micBtn = wrapper.findAll('button').find((b) => b.text().includes('解除静音'))!
    await micBtn.trigger('click')
    expect(clientMock.setMicrophoneEnabled).toHaveBeenCalledWith(true)

    const handBtn = wrapper.findAll('button').find((b) => b.text().includes('举手'))!
    await handBtn.trigger('click')
    expect(clientMock.setHandRaised).toHaveBeenCalledWith(true)

    // 切换到聊天发送纯文本消息（验证 XSS 转义）
    const chatTabBtn = wrapper.findAll('button').find((b) => b.text().trim() === '聊天')!
    await chatTabBtn.trigger('click')
    const chatInput = wrapper.get('input[placeholder*="输入消息"]')
    await chatInput.setValue('<img src=x onerror=alert(1)>大家好')
    await chatInput.trigger('keyup.enter')
    await flushPromises()
    expect(clientMock.sendChat).toHaveBeenCalledWith('<img src=x onerror=alert(1)>大家好')
    expect(wrapper.text()).toContain('<img src=x onerror=alert(1)>大家好')
    expect(wrapper.find('img').exists()).toBe(false)

    // 模拟主持人结束会议触发 ROOM_DELETED
    capturedCallbacks?.onDisconnected?.(DisconnectReason.ROOM_DELETED)
    await flushPromises()
    expect(wrapper.text()).toContain('主持人已结束本场会议')
  })

  it('已结束的会议链接打开后直接提示散会，不展示入会按钮', async () => {
    apiMock.getPublicMeetingRoomInfoApi.mockResolvedValueOnce({
      meetingCode: '839201475',
      title: '已归档周会',
      hostName: '王主持人',
      status: 'ENDED',
      requiresPassword: false,
      allowParticipantMic: true,
      allowParticipantCamera: true,
      startedAt: '2026-12-18 15:00:00',
      expiresAt: '2026-12-18 16:00:00'
    })

    const { wrapper } = await mountJoinPage('839201475')
    expect(wrapper.text()).toContain('本场会议已结束')
    expect(wrapper.text()).toContain('已归档周会')
    expect(wrapper.find('#join-nickname').exists()).toBe(false)
  })
})
