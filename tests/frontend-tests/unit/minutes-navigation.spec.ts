import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { createPinia } from 'pinia'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import DashboardView from '@/views/DashboardView.vue'
import RecordingsView from '@/views/RecordingsView.vue'
import MinutesCenterView from '@/views/MinutesCenterView.vue'
import { listMeetingsApi, deleteMeetingApi, type MeetingItem } from '@/api/meeting'
import { getMinutesDetailApi, searchMinutesApi, updateMinutesApi, type MinutesDetail } from '@/api/minutes'

// 只替换网络请求，保留业务组件、路由、关键词高亮及视频和导出链接构造函数。
vi.mock('@/api/meeting', async (original) => ({
  ...await original<typeof import('@/api/meeting')>(),
  listMeetingsApi: vi.fn(),
  deleteMeetingApi: vi.fn()
}))
vi.mock('@/api/minutes', async (original) => ({
  ...await original<typeof import('@/api/minutes')>(),
  searchMinutesApi: vi.fn(),
  getMinutesDetailApi: vi.fn(),
  updateMinutesApi: vi.fn()
}))
vi.mock('@/api/system', () => ({ fetchSystemHealth: async () => ({ status: 'UP' }) }))
vi.mock('element-plus', async (original) => ({
  ...await original<typeof import('element-plus')>(),
  ElMessage: { success: vi.fn(), warning: vi.fn(), info: vi.fn() },
  ElMessageBox: { confirm: vi.fn() }
}))

const startTime = '2026-12-15 09:00:00'
const meetings: MeetingItem[] = ['预算审批周会', '预算审批终审'].map((title, index) => ({
  id: 41 + index, title, startTime, createTime: startTime,
  plannedDurationSec: 60, actualDurationSec: 45, hasAudio: true, hasVideo: true,
  meetingStatus: 2, meetingStatusLabel: '已归档', transcribeStatus: 2, transcribeStatusLabel: '已解析'
}))

const details: MinutesDetail[] = meetings.map(({ id, title, actualDurationSec }) => ({
  id: id + 100, meetingId: id, title, hasVideo: true, hasAudio: true, actualDurationSec,
  transcribeStatus: 2, transcribeStatusLabel: '已解析',
  meetingStartTime: startTime, createTime: startTime, updateTime: startTime,
  summaryMd: '## 预算审批结果', content: '欢迎大家。预算审批通过。明日跟进。',
  segments: [
    { id: 1, startSec: 0, endSec: 14, text: '欢迎大家。' },
    { id: 2, startSec: 18, endSec: 25, text: '预算审批通过。' },
    { id: 3, startSec: 27, endSec: 40, text: '明日跟进。' }
  ]
}))
const results = {
  keyword: '预算审批', totalMeetings: 2, totalMatches: 6,
  items: details.map(item => ({ ...item, matchCount: 3, snippet: '…预算审批通过…' }))
}
const empty = { keyword: '', totalMeetings: 0, totalMatches: 0, items: [] }
const noFilters = { keyword: undefined, startDate: undefined, endDate: undefined, status: undefined }
const search = vi.mocked(searchMinutesApi)
const getDetail = vi.mocked(getMinutesDetailApi)
const subscribe = vi.fn()

enableAutoUnmount(afterEach)
beforeEach(() => {
  vi.resetAllMocks()
  vi.stubGlobal('EventSource', class extends EventTarget {
    close = vi.fn()
    constructor(url: string) {
      super()
      subscribe(url)
    }
  })
  vi.mocked(listMeetingsApi).mockResolvedValue(meetings)
  search.mockResolvedValue(results)
  getDetail.mockImplementation(async id => {
    const detail = details.find(item => item.meetingId === id)
    if (!detail) throw new Error(`未准备会议 #${id} 的纪要数据`)
    return detail
  })
})
afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

async function openPage(path = '/minutes') {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/dashboard', component: DashboardView },
      { path: '/minutes', component: MinutesCenterView },
      { path: '/recordings', component: RecordingsView }
    ]
  })
  await router.push(path)
  const page = mount({ template: '<router-view />' }, {
    global: {
      plugins: [router, createPinia(), ElementPlus],
      stubs: { ElDatePicker: true, ElProgress: true }
    }
  })
  await flushPromises()
  return { page, router }
}

function button(page: VueWrapper, label: string) {
  const match = page.findAll('button').find(item => item.text().startsWith(label))
  if (!match) throw new Error(`未找到按钮「${label}」`)
  return match
}

describe('工作台、录制库与纪要中心的页面联动', () => {
  it.each(['/minutes', '/recordings'])('M5-TC-05 打开 %s 后进度卡片应自动订阅当前会议', async path => {
    const { page } = await openPage(path)
    expect(page.get('video').attributes('src')).toBe('/api/meetings/41/video')
    expect(page.text()).toContain('Whisper AI 纪要引擎')
    expect(subscribe, '页面应为选中的会议 #41 自动建立 SSE 连接').toHaveBeenCalledWith('/api/minutes/41/progress')
  })

  it('IT-17 / M6-TC-01、04 工作台回车检索后显示命中统计，左右栏同步高亮', async () => {
    const { page, router } = await openPage('/dashboard')
    await page.get('input').setValue('  预算审批  ')
    await page.get('input').trigger('keyup.enter')
    await flushPromises()

    expect(router.currentRoute.value.path).toBe('/minutes')
    expect(router.currentRoute.value.query).toEqual({ keyword: '预算审批' })
    expect(search).toHaveBeenCalledWith({ ...noFilters, keyword: '预算审批' })
    expect(page.text()).toContain('命中 2 场会议 · 6 处')
    for (const card of page.findAll('article')) {
      expect(card.get('h3 mark').text()).toBe('预算审批')
      expect(card.get('p mark').text()).toBe('预算审批')
      expect(card.text()).toContain('命中 3 处')
    }
    expect(page.get('h2 mark').text()).toBe('预算审批')
    expect(page.get('.whitespace-pre-wrap mark').text()).toBe('预算审批')
    expect(button(page, '00:18').get('mark').text()).toBe('预算审批')
  })

  it.each(['/dashboard', '/recordings'])('IT-17 从 %s 选择第二个档案，带 meetingId 跳转并选中目标纪要', async path => {
    const { page, router } = await openPage(path)
    const card = page.findAll('article').find(item => item.text().includes('预算审批终审'))
    await card!.trigger('click')
    if (path === '/recordings') await button(page, '在 AI 纪要中心').trigger('click')
    await flushPromises()

    expect(router.currentRoute.value.fullPath).toBe('/minutes?meetingId=42')
    expect(getDetail).toHaveBeenCalledTimes(1)
    expect(getDetail).toHaveBeenCalledWith(42)
    expect(page.get('h2').text()).toBe('预算审批终审')
    expect(page.get('video').attributes('src')).toBe('/api/meetings/42/video')
    expect(page.findAll('article')[1].classes()).toContain('ring-1')
  })

  it.each([0, 1])('IT-16 视频 readyState=%i 时点击 00:18 定位播放，随后分段高亮跟随 timeupdate', async state => {
    const { page } = await openPage('/minutes?keyword=预算审批')
    const video = page.get('video')
    const play = vi.spyOn(video.element, 'play').mockResolvedValue(undefined)
    const load = vi.spyOn(video.element, 'load').mockImplementation(() => {})
    Object.defineProperty(video.element, 'readyState', { value: state })
    const current = button(page, '00:18')
    const next = button(page, '00:27')

    await current.trigger('click')
    if (state === 0) {
      expect(load).toHaveBeenCalledOnce()
      expect(play).not.toHaveBeenCalled()
      await video.trigger('loadedmetadata')
    }
    expect(video.element.currentTime).toBe(18)
    expect(play).toHaveBeenCalledOnce()
    expect(current.find('.lucide-check-icon').exists()).toBe(true)
    video.element.currentTime = 28
    await video.trigger('timeupdate')
    expect(current.find('.lucide-check-icon').exists()).toBe(false)
    expect(next.find('.lucide-check-icon').exists()).toBe(true)
    expect(page.text()).toContain('00:28 / 00:45')
  })

  it('M3-TC-09 录制库四档倍速、切换会议后默认倍速和媒体下载链接', async () => {
    const { page } = await openPage('/recordings')
    for (const rate of [1.25, 1.5, 1, 2]) {
      await button(page, `${rate}x`).trigger('click')
      expect(page.get('video').element.playbackRate).toBe(rate)
    }
    await page.findAll('article')[1].trigger('click')
    expect(page.get('video').element.playbackRate).toBe(1)
    expect(page.get('video').attributes('src')).toBe('/api/meetings/42/video')
    expect(page.get('a[download="meeting_42.mp4"]').attributes('href')).toBe('/api/meetings/42/video')
    expect(page.get('a[href="/api/meetings/42/audio"]').text()).toContain('下载 16kHz WAV')
  })

  it('IT-13 / M3-TC-10 取消删除不发请求，确认后移除被选会议并切换播放器', async () => {
    const { page } = await openPage('/recordings')
    const remove = page.get('button[aria-label="删除该录制归档"]')
    vi.mocked(ElMessageBox.confirm).mockRejectedValueOnce('cancel').mockResolvedValueOnce('confirm')
    await remove.trigger('click')
    await flushPromises()
    expect(deleteMeetingApi).not.toHaveBeenCalled()
    expect(page.get('video').attributes('src')).toBe('/api/meetings/41/video')
    vi.mocked(listMeetingsApi).mockResolvedValueOnce([meetings[1]])
    await remove.trigger('click')
    await flushPromises()
    expect(deleteMeetingApi).toHaveBeenCalledOnce()
    expect(deleteMeetingApi).toHaveBeenCalledWith(41)
    expect(page.findAll('article')).toHaveLength(1)
    expect(page.text()).not.toContain('预算审批周会')
    expect(page.get('video').attributes('src')).toBe('/api/meetings/42/video')
  })
})

describe('纪要筛选、编辑和导出', () => {
  it('M6-TC-05 去除关键字首尾空格，无命中时可重置或单独清空关键字', async () => {
    const { page } = await openPage()
    const field = page.get('input')
    await field.setValue('  预算审批  ')
    await button(page, '全文检索').trigger('click')
    await flushPromises()
    expect(search).toHaveBeenLastCalledWith({ ...noFilters, keyword: '预算审批' })
    expect(page.get('h2 mark').text()).toBe('预算审批')
    await page.get('button[aria-label="清空关键字"]').trigger('click')
    await flushPromises()
    expect(search).toHaveBeenLastCalledWith(noFilters)
    expect(page.find('mark').exists()).toBe(false)

    await button(page, 'Whisper 已解析').trigger('click')
    await flushPromises()
    search.mockResolvedValueOnce({ ...empty, keyword: '火星基地999' })
    await field.setValue('火星基地999')
    await field.trigger('keyup.enter')
    await flushPromises()
    expect(page.get('h2').text()).toBe('未找到包含「火星基地999」的会议纪要')
    expect(page.find('video').exists()).toBe(false)
    await button(page, '重置筛选条件').trigger('click')
    await flushPromises()
    expect(search).toHaveBeenLastCalledWith(noFilters)
    expect(field.element.value).toBe('')
    expect(page.findAll('article')).toHaveLength(2)
  })

  it('M6-TC-06 最近七天、已解析、单日叠加关键字、历史空区间与全部会议', async () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(2026, 11, 15, 10))
    const { page } = await openPage()
    await button(page, '最近 7 天记录').trigger('click')
    await flushPromises()
    expect(search).toHaveBeenLastCalledWith({ ...noFilters, startDate: '2026-12-09', endDate: '2026-12-15' })
    await button(page, 'Whisper 已解析').trigger('click')
    await flushPromises()
    expect(search).toHaveBeenLastCalledWith(expect.objectContaining({ status: 2 }))

    const picker = page.getComponent({ name: 'ElDatePicker' })
    async function changeRange(start: string, end: string) {
      picker.vm.$emit('update:modelValue', [start, end])
      picker.vm.$emit('change', [start, end])
      await flushPromises()
    }
    await page.get('input').setValue('预算审批')
    await changeRange('2026-12-15', '2026-12-15')
    expect(search).toHaveBeenLastCalledWith({
      keyword: '预算审批', status: 2, startDate: '2026-12-15', endDate: '2026-12-15'
    })
    expect(page.findAll('article')).toHaveLength(2)
    search.mockResolvedValueOnce(empty)
    await changeRange('2026-11-15', '2026-11-25')
    expect(search).toHaveBeenLastCalledWith({
      keyword: '预算审批', status: 2, startDate: '2026-11-15', endDate: '2026-11-25'
    })
    expect(page.findAll('article')).toHaveLength(0)
    await button(page, '全部会议').trigger('click')
    await flushPromises()
    expect(search).toHaveBeenLastCalledWith({ ...noFilters, keyword: '预算审批' })
  })

  it('ADV-15 剪贴板权限被拒绝时，提示用户改用导出链接', async () => {
    const writeText = vi.fn().mockRejectedValue(new DOMException('denied', 'NotAllowedError'))
    vi.stubGlobal('navigator', { clipboard: { writeText } })
    const { page } = await openPage()
    await button(page, '复制全文').trigger('click')
    await flushPromises()
    expect(writeText).toHaveBeenCalledOnce()
    expect(ElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('请直接点击导出按钮下载'))
  })

  it('ADV-01 编辑分段纪要后，详情应展示已保存的新正文', async () => {
    const { page } = await openPage()
    const content = '用户在线修订后的全新逐字稿正文Omega'
    // 后端只改 content 时仍会返回旧 segments，前端不能继续显示旧分段。
    const saved = { ...details[0], content }
    vi.mocked(updateMinutesApi).mockResolvedValueOnce(saved)
    getDetail.mockResolvedValueOnce(saved)
    await button(page, '编辑纪要').trigger('click')
    await page.get('textarea[placeholder*="逐字稿"]').setValue(content)
    await button(page, '保存并同步归档').trigger('click')
    await flushPromises()
    expect(updateMinutesApi).toHaveBeenCalledWith(41, expect.objectContaining({ content }))
    expect(page.find('textarea').exists()).toBe(false)
    expect(page.text()).toContain(content)
  })

  it('M5-TC-08 / IT-15 拦截短标题，保存后刷新列表、详情与全文复制，导出链接绑定同一场会议', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined)
    vi.stubGlobal('navigator', { clipboard: { writeText } })
    const { page } = await openPage('/minutes?meetingId=42')
    await button(page, '编辑纪要').trigger('click')
    const title = page.get('input[maxlength="120"]')
    await title.setValue('会')
    await button(page, '保存并同步归档').trigger('click')
    expect(ElMessage.warning).toHaveBeenCalledWith('纪要标题至少需要 2 个字')
    expect(updateMinutesApi).not.toHaveBeenCalled()

    const edits = { title: 'Q4 终版架构定稿会', summaryMd: '## 结果\n通过', content: '里程碑Omega' }
    await title.setValue(`  ${edits.title}  `)
    const [summary, content] = page.findAll('textarea')
    await summary.setValue(edits.summaryMd)
    await content.setValue(edits.content)
    const saved = { ...details[1], ...edits, segments: [] }
    vi.mocked(updateMinutesApi).mockResolvedValueOnce(saved)
    search.mockResolvedValueOnce({
      ...results, items: [results.items[0], { ...results.items[1], title: edits.title, snippet: edits.content }]
    })
    getDetail.mockResolvedValueOnce(saved)
    await button(page, '保存并同步归档').trigger('click')
    await flushPromises()
    expect(updateMinutesApi).toHaveBeenCalledWith(42, edits)
    expect(search).toHaveBeenCalledTimes(2)
    expect(getDetail).toHaveBeenLastCalledWith(42)
    expect(page.get('h2').text()).toBe(edits.title)
    expect(page.findAll('article')[1].text()).toContain(edits.title)

    await button(page, '复制全文').trigger('click')
    expect(writeText).toHaveBeenCalledWith('# Q4 终版架构定稿会\n\n## 结果\n通过\n\n里程碑Omega')
    for (const format of ['md', 'txt']) {
      const link = page.get(`a[href="/api/minutes/42/export?format=${format}"]`)
      expect(link.text()).toBe(`导出 ${format.toUpperCase()}`)
    }
  })
})
