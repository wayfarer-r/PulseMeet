import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter, RouterView, type Router } from 'vue-router'
import { nextTick } from 'vue'
import AppShell from '@/layouts/AppShell.vue'
import MeetingRoomView from '@/views/MeetingRoomView.vue'
import { useAuthStore } from '@/stores/auth'
import type { MediaStartOptions } from '@/utils/meetingRecorder'

const api = vi.hoisted(() => ({
  startMeetingApi: vi.fn(),
  cancelMeetingApi: vi.fn(),
  uploadMeetingRecordingApi: vi.fn()
}))
const logout = vi.hoisted(() => vi.fn())
const recorder = vi.hoisted(() => ({
  start: vi.fn<(options: MediaStartOptions) => Promise<unknown>>(),
  toggleMic: vi.fn(),
  toggleCamera: vi.fn(),
  toggleScreenShare: vi.fn(),
  getLiveStream: vi.fn(() => null),
  getHostOutboundStream: vi.fn(() => null),
  attachRemoteAudioTrack: vi.fn(),
  detachRemoteAudioTrack: vi.fn(),
  stopAndBuildBlob: vi.fn(),
  dispose: vi.fn()
}))
const liveApi = vi.hoisted(() => ({
  openMeetingRoomApi: vi.fn(),
  closeMeetingRoomApi: vi.fn(),
  muteParticipantApi: vi.fn(),
  grantParticipantPublishApi: vi.fn(),
  kickParticipantApi: vi.fn()
}))
const liveClientMock = vi.hoisted(() => ({
  connect: vi.fn(),
  publishHostCompositeStream: vi.fn(),
  sendChat: vi.fn(),
  unlockAudioPlayback: vi.fn(),
  disconnect: vi.fn()
}))
const dialogs = vi.hoisted(() => ({ confirm: vi.fn(), alert: vi.fn() }))
const messages = vi.hoisted(() => ({
  success: vi.fn(), warning: vi.fn(), info: vi.fn(), error: vi.fn()
}))
vi.mock('@/api/meeting', () => api)
vi.mock('@/api/meetingRoom', () => liveApi)
vi.mock('@/utils/liveMeetingClient', () => ({
  LiveMeetingClient: function () { return liveClientMock }
}))
vi.mock('@/api/auth', () => ({ logoutApi: logout }))
vi.mock('@/utils/meetingRecorder', () => ({
  MeetingMediaController: function () { return recorder }
}))
vi.mock('element-plus', () => ({ ElMessageBox: dialogs, ElMessage: messages }))

const account = {
  id: 1, username: 'room_user', memberName: '测试员', contact: '13800138000',
  userType: 0, remainingDays: 0, maxMeetingDurationSec: 180
}
const meeting = { id: 501, title: '架构评审会' }
const saved = { ...meeting, videoPath: 'videos/meeting_501.mp4', audioPath: 'audios/meeting_501.wav' }
const recording = new Blob(['recording'], { type: 'video/webm' })

function blocksRefresh() {
  const event = new Event('beforeunload', { cancelable: true })
  window.dispatchEvent(event)
  return event.defaultPrevented
}

describe('真实会议室页面与侧栏、路由、录制状态联动', () => {
  let wrapper: VueWrapper
  let router: Router
  let store: ReturnType<typeof useAuthStore>

  beforeEach(async () => {
    vi.resetAllMocks()
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] })
    vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined)
    api.startMeetingApi.mockResolvedValue(meeting)
    api.cancelMeetingApi.mockResolvedValue(null)
    api.uploadMeetingRecordingApi.mockResolvedValue(saved)
    liveApi.openMeetingRoomApi.mockResolvedValue({
      meetingId: 501,
      title: meeting.title,
      hostName: '测试员',
      meetingCode: '839201475',
      inviteUrl: 'http://localhost:3000/join/839201475',
      localInviteUrl: 'http://localhost:3000/join/839201475',
      serverUrl: 'ws://localhost:7880',
      roomName: 'pm_501_test',
      token: 'mock-jwt',
      identity: 'host-1',
      displayName: '测试员',
      role: 'HOST',
      requiresPassword: false,
      allowParticipantMic: true,
      allowParticipantCamera: true,
      expiresAt: '2099-01-01 00:00:00'
    })
    liveApi.closeMeetingRoomApi.mockResolvedValue(null)
    liveClientMock.connect.mockResolvedValue(undefined)
    liveClientMock.publishHostCompositeStream.mockResolvedValue(undefined)
    liveClientMock.disconnect.mockResolvedValue(undefined)
    recorder.start.mockResolvedValue({
      screenActive: true, cameraActive: true, micActive: true, warnings: [], previewStream: {}
    })
    recorder.stopAndBuildBlob.mockResolvedValue(recording)
    dialogs.confirm.mockResolvedValue('confirm')
    dialogs.alert.mockResolvedValue('confirm')

    const pinia = createPinia()
    store = useAuthStore(pinia)
    store.setToken('room-test')
    store.setUser({ ...account })
    const blank = { template: '<div />' }
    router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/auth', component: blank },
        {
          path: '/', component: AppShell,
          children: [
            { path: 'meeting-room', component: MeetingRoomView },
            { path: 'dashboard', component: blank },
            { path: 'membership', component: blank }
          ]
        }
      ]
    })
    await router.push('/meeting-room')
    wrapper = mount(RouterView, {
      global: {
        plugins: [pinia, router],
        stubs: {
          ElSwitch: true, ElProgress: true, ElSlider: true, TranscribeProgressCard: true,
          ElInput: {
            props: ['modelValue', 'size'],
            template: `<input :value="modelValue" @input="$emit('update:modelValue', $event.target.value)" />`
          },
          ElInputNumber: {
            props: ['modelValue', 'size'],
            template: `<input type="number" :value="modelValue" @input="$emit('update:modelValue', $event.target.valueAsNumber)" />`
          }
        }
      }
    })
  })

  afterEach(() => {
    wrapper?.unmount()
    localStorage.clear()
    vi.restoreAllMocks()
    vi.useRealTimers()
  })

  async function click(label: string) {
    const button = wrapper.findAll('button').find(b => b.text() === label || b.attributes('aria-label') === label)
    if (!button) throw new Error(`未找到按钮「${label}」`)
    await button.trigger('click')
    await flushPromises()
  }

  const start = () => click('开始录制会议')
  const finish = () => click('结束并保存')

  it('M3-TC-01 标题和时长越界时不申请设备，合法标题去除首尾空格后提交', async () => {
    const title = wrapper.get('#meeting-title-input')
    expect(title.attributes('maxlength')).toBe('120')
    for (const value of ['', ' 会 ']) {
      await title.setValue(value)
      await start()
      expect(messages.warning).toHaveBeenLastCalledWith(expect.stringContaining('至少 2 个字'))
    }
    await title.setValue(' 架构评审会 ')
    const duration = wrapper.get('input[type="number"]')
    await duration.setValue(9)
    await start()
    expect(messages.warning).toHaveBeenLastCalledWith(expect.stringContaining('至少为 10 秒'))
    expect(api.startMeetingApi).not.toHaveBeenCalled()
    expect(recorder.start).not.toHaveBeenCalled()
    await duration.setValue(60)
    await start()
    expect(api.startMeetingApi).toHaveBeenCalledWith({ title: meeting.title, plannedDurationSec: 60 })
    expect(store.isRecordingMeeting).toBe(true)
  })

  it('IT-08 普通用户上限为 180 秒，更新会员资料后立即解锁 15、30、60 分钟', async () => {
    expect(wrapper.get('el-slider-stub').attributes('max')).toBe('180')
    expect(wrapper.text()).not.toContain('30 分钟')
    store.setUser({ ...account, userType: 1, remainingDays: 90, maxMeetingDurationSec: 3600 })
    await nextTick()
    expect(wrapper.get('el-slider-stub').attributes('max')).toBe('3600')
    expect(wrapper.text()).toContain('15 分钟')
    expect(wrapper.text()).toContain('60 分钟')
    await click('30 分钟')
    await start()
    expect(api.startMeetingApi).toHaveBeenCalledWith(expect.objectContaining({ plannedDurationSec: 1800 }))
    expect(wrapper.text()).toContain('倒计时 30:00')
  })

  it('IT-09 本地仍显示会员时，后端拒绝超时长会议不启动录制，也不取消未创建的会议', async () => {
    store.setUser({ ...account, userType: 1, remainingDays: 1, maxMeetingDurationSec: 3600 })
    await nextTick()
    await click('15 分钟')
    const message = '普通用户单次会议上限为 3 分钟，开通会员可解锁最长 60 分钟'
    api.startMeetingApi.mockRejectedValueOnce(new Error(message))
    await start()
    expect(api.startMeetingApi).toHaveBeenCalledWith(expect.objectContaining({ plannedDurationSec: 900 }))
    expect(messages.error).toHaveBeenCalledWith(message)
    expect(recorder.start).not.toHaveBeenCalled()
    expect(api.cancelMeetingApi).not.toHaveBeenCalled()
    expect(store.isRecordingMeeting).toBe(false)
  })

  it('M3-TC-03 摄像头不可用时提示降级，保留屏幕共享与麦克风录制', async () => {
    const warning = '未检测到可用摄像头或权限受限，已自动降级为仅屏幕/音频模式'
    recorder.start.mockResolvedValueOnce({
      screenActive: true, cameraActive: false, micActive: true, warnings: [warning], previewStream: {}
    })
    await start()
    expect(messages.warning).toHaveBeenCalledWith(warning)
    expect(wrapper.text()).toContain(warning)
    expect(wrapper.text()).toContain('已降级/关闭')
    expect(wrapper.text()).toContain('屏幕共享中')
    expect(wrapper.text()).toContain('拾音中')
    expect(store.isRecordingMeeting).toBe(true)
  })

  it('M3-TC-02/04 预览、拾音、静音、摄像头开关及原生停止共享不打断录制', async () => {
    await start()
    expect(wrapper.text()).toContain('REC 00:00 · 录制中')
    expect(wrapper.text()).toContain('屏幕共享中')
    expect(wrapper.text()).toContain('拾音中')
    expect(wrapper.get('video').element.srcObject).toBeTruthy()
    const [options] = recorder.start.mock.calls[0]
    expect(options).toMatchObject({ enableMic: true, enableScreen: true, enableCamera: true })
    options.onAudioLevel?.(72)
    await nextTick()
    expect(wrapper.find('aside [style*="width: 72%"]').exists()).toBe(true)
    recorder.toggleMic.mockResolvedValueOnce(false).mockResolvedValueOnce(true)
    await click('静音麦克风')
    options.onAudioLevel?.(0)
    await nextTick()
    expect(wrapper.text()).toContain('已静音')
    expect(wrapper.find('aside [style*="width: 0%"]').exists()).toBe(true)
    await click('取消静音')
    expect(wrapper.text()).toContain('拾音中')
    recorder.toggleCamera.mockResolvedValueOnce(false).mockResolvedValueOnce(true)
    await click('关闭摄像头画中画')
    expect(wrapper.text()).toContain('已降级/关闭')
    await click('开启摄像头画中画')
    expect(wrapper.text()).toContain('右下角叠加')
    options.onScreenEnded?.()
    await nextTick()
    expect(wrapper.text()).not.toContain('屏幕共享中')
    expect(messages.info).toHaveBeenCalledWith('屏幕共享已停止，会议仍在继续录制')
    recorder.toggleScreenShare.mockResolvedValueOnce(true)
    await click('开启屏幕共享')
    expect(wrapper.text()).toContain('屏幕共享中')
    expect(recorder.stopAndBuildBlob).not.toHaveBeenCalled()
  })

  it('M3-TC-05 35 秒会议在 30 秒时开始红色闪烁，归零自动保存一次', async () => {
    await wrapper.get('input[type="number"]').setValue(35)
    await start()
    expect(wrapper.text()).toContain('倒计时 00:35')
    await vi.advanceTimersByTimeAsync(4000)
    expect(wrapper.text()).toContain('倒计时 00:31')
    expect(wrapper.find('.bg-rose-600.animate-pulse').exists()).toBe(false)
    expect(messages.warning).not.toHaveBeenCalled()
    await vi.advanceTimersByTimeAsync(1000)
    expect(wrapper.get('.bg-rose-600.animate-pulse').text()).toContain('倒计时 00:30')
    expect(messages.warning).toHaveBeenCalledWith(expect.stringContaining('剩余 30 秒'))
    await vi.advanceTimersByTimeAsync(29_999)
    expect(recorder.stopAndBuildBlob).not.toHaveBeenCalled()
    await vi.advanceTimersByTimeAsync(1)
    expect(wrapper.text()).toContain(saved.videoPath)
    expect(wrapper.text()).toContain(saved.audioPath)
    await vi.advanceTimersByTimeAsync(5000)
    expect(messages.warning).toHaveBeenCalledTimes(1)
    expect(dialogs.confirm).not.toHaveBeenCalled()
    expect(recorder.stopAndBuildBlob).toHaveBeenCalledTimes(1)
    expect(api.uploadMeetingRecordingApi).toHaveBeenCalledTimes(1)
    expect(api.uploadMeetingRecordingApi).toHaveBeenCalledWith(501, recording, 35, expect.any(Function))
  })

  it('M3-TC-05 确认弹窗尚未关闭时倒计时归零，确认操作不得重复停止或上传', async () => {
    let confirm!: () => void
    let build!: (value: Blob) => void
    dialogs.confirm.mockReturnValueOnce(new Promise<void>(resolve => { confirm = resolve }))
    recorder.stopAndBuildBlob.mockReturnValueOnce(new Promise<Blob>(resolve => { build = resolve }))
    await wrapper.get('input[type="number"]').setValue(10)
    await start()
    await vi.advanceTimersByTimeAsync(9000)
    await finish()
    expect(dialogs.confirm).toHaveBeenCalledTimes(1)
    expect(recorder.stopAndBuildBlob).not.toHaveBeenCalled()
    await vi.advanceTimersByTimeAsync(1000)
    expect(recorder.stopAndBuildBlob).toHaveBeenCalledTimes(1)
    confirm()
    await flushPromises()
    expect(recorder.stopAndBuildBlob).toHaveBeenCalledTimes(1)
    expect(api.uploadMeetingRecordingApi).not.toHaveBeenCalled()
    build(recording)
    await flushPromises()
    expect(api.uploadMeetingRecordingApi).toHaveBeenCalledTimes(1)
    expect(api.uploadMeetingRecordingApi).toHaveBeenCalledWith(501, recording, 10, expect.any(Function))
  })

  it('M3-TC-06/07、IT-06 从录制到上传完成前阻止刷新、跳转和退出，归档后恢复', async () => {
    let archive!: (value: typeof saved) => void
    api.uploadMeetingRecordingApi.mockReturnValueOnce(new Promise(resolve => { archive = resolve }))
    expect(blocksRefresh()).toBe(false)
    await start()
    expect(store.isRecordingMeeting).toBe(true)
    expect(blocksRefresh()).toBe(true)
    await click('工作台')
    expect(router.currentRoute.value.path).toBe('/meeting-room')
    expect(dialogs.alert.mock.calls[0][0]).toContain('结束并保存')
    await click('安全退出登录')
    expect(dialogs.alert.mock.calls[1][1]).toBe('无法直接退出登录')
    expect(logout).not.toHaveBeenCalled()
    expect(store.isAuthenticated).toBe(true)

    dialogs.confirm.mockRejectedValueOnce('cancel')
    await finish()
    expect(recorder.stopAndBuildBlob).not.toHaveBeenCalled()
    await vi.advanceTimersByTimeAsync(15_000)
    await finish()
    expect(api.uploadMeetingRecordingApi).toHaveBeenCalledWith(501, recording, 15, expect.any(Function))
    expect(wrapper.text()).toContain('正在处理并归档会议音视频')
    const onProgress = api.uploadMeetingRecordingApi.mock.calls[0][3]
    onProgress(50)
    await nextTick()
    expect(wrapper.get('el-progress-stub').attributes('percentage')).toBe('50')
    onProgress(100)
    await nextTick()
    expect(wrapper.text()).toContain('正在生成高清 MP4 视频与标准音频归档')
    expect(blocksRefresh()).toBe(true)
    await click('会员与权益')
    expect(router.currentRoute.value.path).toBe('/meeting-room')
    expect(messages.warning).toHaveBeenCalledWith(expect.stringContaining('正在上传并归档'))
    await click('安全退出登录')
    expect(logout).not.toHaveBeenCalled()
    expect(store.isRecordingMeeting).toBe(true)

    archive(saved)
    await flushPromises()
    expect(wrapper.text()).toContain('会议录制已完成归档')
    expect(store.isRecordingMeeting).toBe(false)
    expect(blocksRefresh()).toBe(false)
    await click('安全退出登录')
    expect(logout).toHaveBeenCalledTimes(1)
    expect(store.isAuthenticated).toBe(false)
    expect(router.currentRoute.value.path).toBe('/auth')
  })

  it.each([
    ['M3-TC-08', 'FFmpeg 转码失败'],
    ['ADV-16', 'Network Error']
  ])('%s 上传或转码失败时提示 %s 并解除离开拦截，允许再次开会和保存', async (_, reason) => {
    api.uploadMeetingRecordingApi.mockRejectedValueOnce(new Error(reason))
    await start()
    await finish()
    expect(messages.error).toHaveBeenCalledWith(reason)
    expect(wrapper.text()).not.toContain('正在处理并归档会议音视频')
    expect(wrapper.text()).not.toContain('会议录制已完成归档')
    expect(store.isRecordingMeeting).toBe(false)
    expect(blocksRefresh()).toBe(false)
    await start()
    await finish()
    expect(api.uploadMeetingRecordingApi).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('会议录制已完成归档')
  })

  it('M3-TC-08 创建设备失败后释放媒体、取消已创建的会议并允许重新发起', async () => {
    recorder.start.mockRejectedValueOnce(new Error('设备初始化失败'))
    await start()
    expect(recorder.dispose).toHaveBeenCalledTimes(1)
    expect(api.cancelMeetingApi).toHaveBeenCalledWith(501)
    expect(messages.error).toHaveBeenCalledWith('设备初始化失败')
    expect(store.isRecordingMeeting).toBe(false)
    expect(blocksRefresh()).toBe(false)
    await start()
    expect(store.isRecordingMeeting).toBe(true)
  })

  it('ADV-10 后台两分钟仅唤醒一次时，倒计时与归档上报时长误差均应在 ±2 秒内', async () => {
    await start()
    expect(wrapper.text()).toContain('倒计时 03:00')
    // 调整系统时钟不会补发错过的定时器回调，最后一秒模拟恢复前台时首次唤醒。
    vi.setSystemTime(Date.now() + 119_000)
    await vi.advanceTimersByTimeAsync(1000)
    const countdown = wrapper.text().match(/倒计时 (\d+):(\d+)/)
    expect(countdown).not.toBeNull()
    const remaining = Number(countdown![1]) * 60 + Number(countdown![2])
    await finish()
    const reported = api.uploadMeetingRecordingApi.mock.calls[0][2]
    expect.soft(Math.abs(remaining - 60), `剩余 ${remaining} 秒，应约为 60 秒`).toBeLessThanOrEqual(2)
    expect.soft(Math.abs(reported - 120), `上报 ${reported} 秒，应约为 120 秒`).toBeLessThanOrEqual(2)
  })
})
