import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import TranscribeProgressCard from '@/components/TranscribeProgressCard.vue'

const post = vi.hoisted(() => vi.fn())
vi.mock('element-plus', () => ({ ElMessage: { success: vi.fn() } }))
vi.mock('@/api/http', () => ({
  default: { post },
  requestData: (response: Promise<unknown>) => response
}))

// 保留真实 subscribeTranscribeProgress，在浏览器接口边界模拟 SSE 消息和连接。
const streams: ProgressStream[] = []
class ProgressStream extends EventTarget {
  close = vi.fn()
  onerror: ((event: Event) => void) | null = null
  constructor(readonly url: string, readonly options: EventSourceInit) {
    super()
    streams.push(this)
  }

  push(stage: string, percent: number, transcribeStatus: number) {
    const meetingId = Number(this.url.split('/')[3])
    this.dispatchEvent(new MessageEvent('progress', {
      data: JSON.stringify({ meetingId, stage, stageLabel: stage, percent, transcribeStatus, message: '转录进度' })
    }))
  }
}

function mountCard(autoConnect: boolean) {
  return mount(TranscribeProgressCard, {
    props: { meetingId: 11, autoConnect },
    global: { stubs: { ElProgress: { props: ['percentage'], template: '<progress :value="percentage" max="100" />' } } }
  })
}

enableAutoUnmount(afterEach)
beforeEach(() => {
  streams.length = 0
  vi.stubGlobal('EventSource', ProgressStream)
})
afterEach(() => {
  vi.unstubAllGlobals()
  vi.clearAllMocks()
})

describe('转录进度卡片与 SSE 客户端联动', () => {
  it('M5-TC-05 显式关闭自动订阅时切换会议也不发起连接', async () => {
    const card = mountCard(false)
    await card.setProps({ meetingId: 12 })
    expect(streams).toHaveLength(0)
  })

  it('M5-TC-05 实时更新进度，完成后关闭连接，晚连快照可直接进入终态', async () => {
    const card = mountCard(true)
    const stream = streams[0]
    expect(stream.url).toBe('/api/minutes/11/progress')
    expect(stream.options.withCredentials).toBe(true)
    for (const [stage, percent] of [
      ['PREPARING_AUDIO', 20], ['TRANSCRIBING', 40], ['TRANSCRIBING', 80], ['SUMMARIZING', 88]
    ] as const) {
      stream.push(stage, percent, 1)
      await flushPromises()
      expect(card.text()).toContain(stage)
      expect(card.get('progress').element.value).toBe(percent)
      expect(card.get('button').element.disabled).toBe(true)
      expect(stream.close).not.toHaveBeenCalled()
    }
    stream.push('COMPLETED', 100, 2)
    await flushPromises()
    expect(card.get('progress').element.value).toBe(100)
    expect(card.emitted('completed')).toHaveLength(1)
    expect(card.get('button').element.disabled).toBe(false)
    expect(stream.close).toHaveBeenCalledOnce()

    const lateCard = mountCard(true)
    streams[1].push('COMPLETED', 100, 2)
    await flushPromises()
    expect(lateCard.get('progress').element.value).toBe(100)
    expect(lateCard.emitted('completed')).toHaveLength(1)
    expect(streams[1].close).toHaveBeenCalledOnce()
  })

  it('M5-TC-06 / ADV-16 失败后点击重转，新订阅完成前禁用按钮', async () => {
    const card = mountCard(true)
    streams[0].push('FAILED', 55, 3)
    await flushPromises()
    expect(streams[0].close).toHaveBeenCalledOnce()
    expect(card.emitted('failed')).toHaveLength(1)
    post.mockResolvedValueOnce({ meetingId: 11, transcribeStatus: 1, percent: 20 })
    await card.get('button').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/minutes/11/retranscribe')
    expect(card.get('button').element.disabled).toBe(true)
    expect(streams).toHaveLength(2)
    expect(streams[1].url).toBe('/api/minutes/11/progress')
    streams[1].push('COMPLETED', 100, 2)
    await flushPromises()
    expect(card.get('button').element.disabled).toBe(false)
    expect(card.emitted('completed')).toHaveLength(1)
    expect(streams[1].close).toHaveBeenCalledOnce()
  })

  it('M5-TC-05 / ADV-12 忽略异常报文，连接中断主动关闭 EventSource', async () => {
    const card = mountCard(true)
    const stream = streams[0]
    stream.push('TRANSCRIBING', 45, 1)
    stream.dispatchEvent(new MessageEvent('progress', { data: '{' }))
    await flushPromises()
    expect(card.emitted('update')).toHaveLength(1)
    expect(card.get('progress').element.value).toBe(45)
    expect(stream.close).not.toHaveBeenCalled()
    stream.onerror?.(new Event('error'))
    expect(stream.close).toHaveBeenCalledOnce()
  })

  it('ADV-12 连续切换 12 次会议，旧订阅全部解绑，卸载后无活动连接', async () => {
    const card = mountCard(true)
    for (let id = 12; id <= 23; id++) {
      const previous = streams.at(-1)!
      await card.setProps({ meetingId: id })
      expect(previous.close).toHaveBeenCalledOnce()
      expect(streams.at(-1)?.url).toBe(`/api/minutes/${id}/progress`)
      previous.push('COMPLETED', 100, 2)
      expect(card.emitted('completed')).toBeUndefined()
    }
    expect(streams).toHaveLength(13)
    expect(streams.at(-1)?.close).not.toHaveBeenCalled()
    card.unmount()
    for (const stream of streams) expect(stream.close).toHaveBeenCalledOnce()
  })
})
