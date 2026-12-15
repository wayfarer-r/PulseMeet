<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  Calendar,
  Check,
  Clock,
  Copy,
  Download,
  Edit3,
  FileSearch,
  FolderArchive,
  Play,
  Save,
  Search,
  Sparkles,
  Video,
  X
} from 'lucide-vue-next'
import HighlightText from '@/components/HighlightText.vue'
import TranscribeProgressCard from '@/components/TranscribeProgressCard.vue'
import { buildVideoStreamUrl } from '@/api/meeting'
import {
  buildMinutesExportUrl,
  getMinutesDetailApi,
  searchMinutesApi,
  updateMinutesApi,
  type MinutesDetail,
  type MinutesListItem,
  type TranscriptSegmentItem
} from '@/api/minutes'

const route = useRoute()
const router = useRouter()

// 检索与筛选条件
const keyword = ref('')
const dateRange = ref<[string, string] | null>(null)
const quickFilter = ref<'all' | 'week' | 'parsed'>('all')

const loadingList = ref(false)
const loadingDetail = ref(false)
const totalMeetings = ref(0)
const totalMatches = ref(0)
const items = ref<MinutesListItem[]>([])
const selectedMeetingId = ref<number | null>(null)
const selectedDetail = ref<MinutesDetail | null>(null)

// 视频回放与时间戳联动状态
const videoRef = ref<HTMLVideoElement | null>(null)
const currentVideoTime = ref(0)
const videoDuration = ref(0)
const activeSegmentId = ref<number | null>(null)

// 在线编辑模式
const isEditing = ref(false)
const savingEdit = ref(false)
const editForm = reactive({
  title: '',
  summaryMd: '',
  content: ''
})

const selectedVideoUrl = computed(() => {
  if (!selectedDetail.value || !selectedDetail.value.hasVideo) return ''
  return buildVideoStreamUrl(selectedDetail.value.meetingId)
})

const displaySegments = computed(() => {
  const detail = selectedDetail.value
  if (!detail?.segments?.length) return []
  const contentNorm = (detail.content || '').replace(/\s+/g, '')
  if (!contentNorm) return detail.segments
  const segmentsNorm = detail.segments
    .map((s) => s.text || '')
    .join('')
    .replace(/\s+/g, '')
  return segmentsNorm === contentNorm ? detail.segments : []
})

function formatSec(sec?: number | null): string {
  const safe = Math.max(0, Math.floor(sec ?? 0))
  const h = Math.floor(safe / 3600)
  const m = Math.floor((safe % 3600) / 60)
  const s = safe % 60
  const pad = (n: number) => String(n).padStart(2, '0')
  return h > 0 ? `${pad(h)}:${pad(m)}:${pad(s)}` : `${pad(m)}:${pad(s)}`
}

function statusPillClass(status: number): string {
  switch (status) {
    case 2:
      return 'bg-emerald-100/80 text-emerald-800'
    case 1:
      return 'bg-sky-100/80 text-sky-800'
    case 3:
      return 'bg-rose-100/80 text-rose-800'
    default:
      return 'bg-amber-100/80 text-amber-800'
  }
}

function formatDateYmd(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}

function applyQuickFilter(mode: 'all' | 'week' | 'parsed') {
  quickFilter.value = mode
  if (mode === 'week') {
    const today = new Date()
    const weekAgo = new Date(today.getTime() - 6 * 86_400_000)
    dateRange.value = [formatDateYmd(weekAgo), formatDateYmd(today)]
  } else if (mode === 'all') {
    dateRange.value = null
  }
  void runSearch(true)
}

async function runSearch(keepSelection = true) {
  loadingList.value = true
  try {
    const res = await searchMinutesApi({
      keyword: keyword.value.trim() || undefined,
      startDate: dateRange.value?.[0] || undefined,
      endDate: dateRange.value?.[1] || undefined,
      status: quickFilter.value === 'parsed' ? 2 : undefined
    })

    totalMeetings.value = res.totalMeetings
    totalMatches.value = res.totalMatches
    items.value = res.items

    const queryMeetingId = Number(route.query.meetingId || 0)
    if (!keepSelection && queryMeetingId && items.value.some((i) => i.meetingId === queryMeetingId)) {
      await selectMeeting(queryMeetingId)
      return
    }
    if (keepSelection && selectedMeetingId.value && items.value.some((i) => i.meetingId === selectedMeetingId.value)) {
      await selectMeeting(selectedMeetingId.value)
      return
    }
    if (items.value.length > 0) {
      await selectMeeting(items.value[0].meetingId)
    } else {
      selectedMeetingId.value = null
      selectedDetail.value = null
    }
  } finally {
    loadingList.value = false
  }
}

async function selectMeeting(meetingId: number) {
  selectedMeetingId.value = meetingId
  isEditing.value = false
  activeSegmentId.value = null
  currentVideoTime.value = 0
  loadingDetail.value = true
  try {
    selectedDetail.value = await getMinutesDetailApi(meetingId)
  } finally {
    loadingDetail.value = false
  }
}

function handleVideoTimeUpdate() {
  const el = videoRef.value
  if (!el) return
  currentVideoTime.value = el.currentTime
  if (!Number.isNaN(el.duration) && el.duration > 0) {
    videoDuration.value = el.duration
  }
  const segs = displaySegments.value
  const active = segs.find((s) => el.currentTime >= s.startSec && el.currentTime <= Math.max(s.endSec, s.startSec + 1.5))
  if (active) {
    activeSegmentId.value = active.id
  }
}

/**
 * 核心亮点：点击纪要时间戳段落，联动右侧 HTML5 视频播放器跳转至对应秒数播放
 */
function jumpToSegment(seg: TranscriptSegmentItem) {
  activeSegmentId.value = seg.id
  const el = videoRef.value
  if (!el || !selectedDetail.value?.hasVideo) {
    ElMessage.info(`该会议暂无可回放 MP4 视频（时间戳 ${formatSec(seg.startSec)}）`)
    return
  }

  const targetSec = Math.max(0, seg.startSec)
  const seekAndPlay = () => {
    try {
      el.currentTime = targetSec
      void el.play().catch(() => {})
      ElMessage.success(`已跳转至 ${formatSec(targetSec)} 播放`)
    } catch {
      // ignore
    }
  }

  if (el.readyState >= 1) {
    seekAndPlay()
  } else {
    el.addEventListener('loadedmetadata', seekAndPlay, { once: true })
    el.load()
  }
}

function enterEditMode() {
  if (!selectedDetail.value) return
  editForm.title = selectedDetail.value.title || ''
  editForm.summaryMd = selectedDetail.value.summaryMd || ''
  editForm.content = selectedDetail.value.content || ''
  isEditing.value = true
}

async function saveEdits() {
  if (!selectedDetail.value) return
  if (editForm.title.trim().length < 2) {
    ElMessage.warning('纪要标题至少需要 2 个字')
    return
  }

  savingEdit.value = true
  try {
    const updated = await updateMinutesApi(selectedDetail.value.meetingId, {
      title: editForm.title.trim(),
      summaryMd: editForm.summaryMd,
      content: editForm.content
    })
    selectedDetail.value = updated
    isEditing.value = false
    ElMessage.success('纪要已保存并同步更新 MySQL 与本地归档文件')
    await runSearch(true)
  } finally {
    savingEdit.value = false
  }
}

async function copyFullTranscript() {
  if (!selectedDetail.value) return
  const parts: string[] = [`# ${selectedDetail.value.title}`]
  if (selectedDetail.value.summaryMd) parts.push(selectedDetail.value.summaryMd)
  if (selectedDetail.value.content) parts.push(selectedDetail.value.content)
  try {
    await navigator.clipboard.writeText(parts.join('\n\n'))
    ElMessage.success('已复制完整会议纪要至剪贴板')
  } catch {
    ElMessage.warning('浏览器剪贴板受限，请直接点击导出按钮下载')
  }
}

async function handleTranscribeDone() {
  if (selectedMeetingId.value) {
    await selectMeeting(selectedMeetingId.value)
  }
  await runSearch(true)
}

onMounted(() => {
  const initialKeyword = (route.query.keyword as string) || ''
  if (initialKeyword) {
    keyword.value = initialKeyword
  }
  void runSearch(false)
})
</script>

<template>
  <div class="max-w-7xl mx-auto space-y-5">
    <!-- 顶部关键字全文检索 + 日期范围筛选栏（参考 light_04_minutes_search.png） -->
    <section class="pm-glass-card pm-glass-static p-5 space-y-4">
      <div class="flex flex-col lg:flex-row lg:items-center gap-3.5">
        <div class="flex-1 flex items-center gap-2 bg-white/80 border border-white rounded-2xl px-4 py-1.5 shadow-sm">
          <Search class="w-4 h-4 text-sky-600 shrink-0" aria-hidden="true" />
          <input
            v-model="keyword"
            type="text"
            class="flex-1 bg-transparent border-none outline-none text-sm text-slate-900 placeholder:text-slate-400 py-1.5"
            placeholder="输入关键字检索会议标题、摘要与纪要全文（支持 ngram 中文分词与单字检索）..."
            @keyup.enter="runSearch(false)"
          />
          <button
            v-if="keyword"
            type="button"
            class="p-1 text-slate-400 hover:text-slate-700 cursor-pointer"
            aria-label="清空关键字"
            @click="keyword = ''; runSearch(false)"
          >
            <X class="w-4 h-4" />
          </button>
          <span
            v-if="keyword.trim()"
            class="hidden sm:inline-flex px-2.5 py-1 rounded-full text-xs font-semibold bg-sky-100/90 text-sky-800 shrink-0 tabular-nums"
          >
            命中 {{ totalMeetings }} 场会议 · {{ totalMatches }} 处
          </span>
        </div>

        <div class="flex flex-wrap items-center gap-2.5">
          <el-date-picker
            v-model="dateRange"
            type="daterange"
            value-format="YYYY-MM-DD"
            range-separator="至"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            size="default"
            class="!w-64"
            @change="runSearch(false)"
          />
          <button
            type="button"
            class="pm-btn-gradient px-5 py-2 rounded-xl text-sm flex items-center gap-1.5 cursor-pointer"
            @click="runSearch(false)"
          >
            <Search class="w-4 h-4" aria-hidden="true" />
            <span>全文检索</span>
          </button>
        </div>
      </div>

      <!-- 快捷过滤胶囊 -->
      <div class="flex flex-wrap items-center justify-between gap-3">
        <div class="flex flex-wrap items-center gap-2">
          <button
            type="button"
            class="px-3.5 py-1.5 rounded-full text-xs font-semibold transition-all cursor-pointer border"
            :class="
              quickFilter === 'all'
                ? 'bg-sky-600 text-white border-sky-600 shadow-sm'
                : 'bg-white/65 hover:bg-white text-slate-700 border-white/90'
            "
            @click="applyQuickFilter('all')"
          >
            全部会议
          </button>
          <button
            type="button"
            class="px-3.5 py-1.5 rounded-full text-xs font-semibold transition-all cursor-pointer border"
            :class="
              quickFilter === 'week'
                ? 'bg-sky-600 text-white border-sky-600 shadow-sm'
                : 'bg-white/65 hover:bg-white text-slate-700 border-white/90'
            "
            @click="applyQuickFilter('week')"
          >
            最近 7 天记录
          </button>
          <button
            type="button"
            class="px-3.5 py-1.5 rounded-full text-xs font-semibold transition-all cursor-pointer border"
            :class="
              quickFilter === 'parsed'
                ? 'bg-sky-600 text-white border-sky-600 shadow-sm'
                : 'bg-white/65 hover:bg-white text-slate-700 border-white/90'
            "
            @click="applyQuickFilter('parsed')"
          >
            Whisper 已解析
          </button>
        </div>

        <span class="text-xs text-slate-500 tabular-nums">
          共检索到 <strong class="text-slate-800">{{ totalMeetings }}</strong> 场会议纪要
        </span>
      </div>
    </section>

    <!-- 空状态 -->
    <section
      v-if="!loadingList && items.length === 0"
      class="pm-glass-card pm-glass-static p-12 text-center space-y-4"
    >
      <div class="w-14 h-14 rounded-2xl bg-sky-100/80 text-sky-600 flex items-center justify-center mx-auto">
        <FileSearch class="w-7 h-7" aria-hidden="true" />
      </div>
      <h2 class="text-lg font-bold text-slate-900">
        {{ keyword.trim() ? `未找到包含「${keyword.trim()}」的会议纪要` : '暂无会议纪要记录' }}
      </h2>
      <p class="text-sm text-slate-600 max-w-md mx-auto">
        {{
          keyword.trim()
            ? '可尝试更换关键字或放宽日期范围；您也可以在详情页手动补充纪要内容后进行检索。'
            : '完成任意一场会议录制后，系统将自动通过 FFmpeg + Whisper 生成可检索的会议纪要。'
        }}
      </p>
      <div class="flex items-center justify-center gap-3">
        <button
          v-if="keyword.trim() || dateRange"
          type="button"
          class="px-5 py-2.5 rounded-xl text-sm font-semibold bg-white/80 hover:bg-white border border-white/90 text-slate-700 cursor-pointer"
          @click="keyword = ''; dateRange = null; quickFilter = 'all'; runSearch(false)"
        >
          重置筛选条件
        </button>
        <button
          type="button"
          class="pm-btn-gradient px-6 py-2.5 rounded-xl text-sm inline-flex items-center gap-2 cursor-pointer"
          @click="router.push('/meeting-room')"
        >
          <Video class="w-4 h-4" aria-hidden="true" />
          <span>前往实时会议室</span>
        </button>
      </div>
    </section>

    <!-- 左：检索结果与关键字高亮片段 | 右：视频回放 + 摘要 + 时间戳联动 + 编辑导出 -->
    <div v-else class="grid grid-cols-1 lg:grid-cols-12 gap-5 items-start">
      <!-- 左侧结果列表 -->
      <section class="lg:col-span-4 space-y-3" v-loading="loadingList">
        <article
          v-for="item in items"
          :key="item.meetingId"
          class="pm-glass-card p-4 cursor-pointer space-y-2"
          :class="selectedMeetingId === item.meetingId ? '!border-sky-400/90 ring-1 ring-sky-200/85' : ''"
          @click="selectMeeting(item.meetingId)"
        >
          <div class="flex items-start justify-between gap-2">
            <h3 class="text-sm font-bold text-slate-900 leading-snug">
              <HighlightText :text="item.title" :keyword="keyword" />
            </h3>
            <span
              class="px-2 py-0.5 rounded-full text-[11px] font-semibold shrink-0"
              :class="statusPillClass(item.transcribeStatus)"
            >
              {{ item.transcribeStatusLabel }}
            </span>
          </div>

          <div class="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-slate-500 tabular-nums">
            <span class="inline-flex items-center gap-1">
              <Calendar class="w-3.5 h-3.5" aria-hidden="true" />
              {{ item.meetingStartTime?.slice(0, 16) }}
            </span>
            <span class="inline-flex items-center gap-1">
              <Clock class="w-3.5 h-3.5" aria-hidden="true" />
              {{ formatSec(item.actualDurationSec) }}
            </span>
            <span v-if="item.matchCount > 0" class="text-sky-700 font-semibold">
              命中 {{ item.matchCount }} 处
            </span>
          </div>

          <p class="text-xs text-slate-600 line-clamp-3 leading-relaxed">
            <HighlightText
              :text="item.snippet || item.errorMsg || '等待 Whisper 转录完成...'"
              :keyword="keyword"
            />
          </p>
        </article>
      </section>

      <!-- 右侧详情、视频联动与在线编辑区 -->
      <section class="lg:col-span-8 pm-glass-card pm-glass-static p-6 space-y-5" v-loading="loadingDetail">
        <template v-if="selectedDetail">
          <!-- 头部标题与操作按钮组 -->
          <div class="flex flex-wrap items-start justify-between gap-3">
            <div class="min-w-0 flex-1">
              <h2 class="text-xl font-bold text-slate-900">
                <HighlightText :text="selectedDetail.title" :keyword="keyword" />
              </h2>
              <p class="text-xs text-slate-500 mt-1 tabular-nums">
                会议 #{{ selectedDetail.meetingId }} · {{ selectedDetail.meetingStartTime }} · 录制时长 {{ formatSec(selectedDetail.actualDurationSec) }}
              </p>
            </div>

            <div class="flex flex-wrap items-center gap-2">
              <button
                v-if="!isEditing"
                type="button"
                class="px-3.5 py-1.5 rounded-xl text-xs font-semibold bg-white/80 hover:bg-white border border-white/90 text-slate-700 inline-flex items-center gap-1.5 cursor-pointer"
                @click="enterEditMode"
              >
                <Edit3 class="w-3.5 h-3.5 text-sky-600" aria-hidden="true" />
                <span>编辑纪要</span>
              </button>
              <button
                type="button"
                class="px-3.5 py-1.5 rounded-xl text-xs font-semibold bg-white/80 hover:bg-white border border-white/90 text-slate-700 inline-flex items-center gap-1.5 cursor-pointer"
                @click="copyFullTranscript"
              >
                <Copy class="w-3.5 h-3.5" aria-hidden="true" />
                <span>复制全文</span>
              </button>
              <a
                :href="buildMinutesExportUrl(selectedDetail.meetingId, 'md')"
                class="pm-btn-gradient px-3.5 py-1.5 rounded-xl text-xs inline-flex items-center gap-1.5"
              >
                <Download class="w-3.5 h-3.5" aria-hidden="true" />
                <span>导出 MD</span>
              </a>
              <a
                :href="buildMinutesExportUrl(selectedDetail.meetingId, 'txt')"
                class="px-3.5 py-1.5 rounded-xl text-xs font-semibold bg-white/80 hover:bg-white border border-white/90 text-slate-700 inline-flex items-center gap-1.5"
              >
                <Download class="w-3.5 h-3.5" aria-hidden="true" />
                <span>导出 TXT</span>
              </a>
            </div>
          </div>

          <!-- 内嵌 HTML5 Range 视频播放器（与下方时间戳段落实时联动） -->
          <div v-if="selectedDetail.hasVideo" class="space-y-2">
            <div class="rounded-2xl overflow-hidden bg-slate-900 aspect-video shadow-md">
              <video
                ref="videoRef"
                :key="selectedVideoUrl"
                :src="selectedVideoUrl"
                controls
                preload="metadata"
                class="w-full h-full object-contain"
                @timeupdate="handleVideoTimeUpdate"
              />
            </div>
            <div class="flex items-center justify-between text-xs text-slate-500 tabular-nums px-1">
              <span>提示：点击下方任意蓝色时间戳段落，视频将自动跳转至对应秒数播放</span>
              <span>{{ formatSec(currentVideoTime) }} / {{ formatSec(videoDuration || selectedDetail.actualDurationSec) }}</span>
            </div>
          </div>

          <!-- SSE 实时进度卡片（未完成或重转时可视化实时进度） -->
          <TranscribeProgressCard
            :meeting-id="selectedDetail.meetingId"
            @completed="handleTranscribeDone"
            @failed="handleTranscribeDone"
          />

          <!-- 本地双重持久化文件指示 -->
          <div
            v-if="selectedDetail.filePath"
            class="flex items-center gap-2 text-xs text-teal-800 bg-teal-50/70 border border-teal-200/70 rounded-xl px-3.5 py-2"
          >
            <FolderArchive class="w-4 h-4 shrink-0 text-teal-600" aria-hidden="true" />
            <span class="truncate">双重持久化归档路径：<span class="font-mono">{{ selectedDetail.filePath }}</span></span>
          </div>

          <!-- 在线编辑模式 -->
          <div v-if="isEditing" class="pm-glass-tile pm-glass-static p-5 space-y-4">
            <div class="flex items-center justify-between">
              <h3 class="text-sm font-bold text-slate-900">在线编辑会议纪要（保存时同步刷新 MySQL 与本地归档文件）</h3>
              <button
                type="button"
                class="text-xs text-slate-500 hover:text-slate-800 cursor-pointer"
                @click="isEditing = false"
              >
                取消编辑
              </button>
            </div>

            <div class="space-y-1.5">
              <label class="text-xs font-semibold text-slate-700">会议标题</label>
              <el-input v-model="editForm.title" maxlength="120" />
            </div>

            <div class="space-y-1.5">
              <label class="text-xs font-semibold text-slate-700">AI 结构化摘要（Markdown）</label>
              <el-input v-model="editForm.summaryMd" type="textarea" :rows="6" placeholder="## 会议摘要..." />
            </div>

            <div class="space-y-1.5">
              <label class="text-xs font-semibold text-slate-700">完整逐字稿文本（纳入 ngram 全文检索）</label>
              <el-input v-model="editForm.content" type="textarea" :rows="7" placeholder="请输入或修订会议逐字稿..." />
            </div>

            <div class="flex justify-end gap-2.5">
              <el-button @click="isEditing = false">取消</el-button>
              <button
                type="button"
                class="pm-btn-gradient px-5 py-2 rounded-xl text-sm inline-flex items-center gap-1.5 cursor-pointer disabled:opacity-60"
                :disabled="savingEdit"
                @click="saveEdits"
              >
                <Save class="w-4 h-4" aria-hidden="true" />
                <span>{{ savingEdit ? '正在保存...' : '保存并同步归档' }}</span>
              </button>
            </div>
          </div>

          <!-- 阅读、高亮与时间戳联动模式 -->
          <template v-else>
            <!-- AI 结构化摘要卡 -->
            <div class="pm-glass-tile pm-glass-static p-5 space-y-2.5 !bg-emerald-50/45 !border-emerald-200/60">
              <div class="flex items-center gap-1.5 text-sm font-bold text-emerald-900">
                <Sparkles class="w-4 h-4 text-emerald-600" aria-hidden="true" />
                <span>AI 核心摘要与待办事项</span>
              </div>
              <div class="whitespace-pre-wrap text-sm text-slate-700 leading-relaxed">
                <HighlightText
                  :text="selectedDetail.summaryMd || '暂未生成结构化摘要，可等待 Whisper 转录完成或点击上方「编辑纪要」手动补充。'"
                  :keyword="keyword"
                />
              </div>
            </div>

            <!-- 完整转录纪要（点击时间戳联动视频跳转 + 关键字高亮） -->
            <div class="space-y-3">
              <div class="flex items-center justify-between">
                <h3 class="text-sm font-bold text-slate-900">完整转录纪要（点击时间戳联动视频定位）</h3>
                <span v-if="displaySegments.length" class="text-xs text-slate-500 tabular-nums">
                  共 {{ displaySegments.length }} 个时间戳分段
                </span>
              </div>

              <div
                v-if="displaySegments.length > 0"
                class="space-y-2 max-h-96 overflow-y-auto pr-1"
              >
                <button
                  v-for="seg in displaySegments"
                  :key="seg.id"
                  type="button"
                  class="w-full text-left pm-glass-tile px-4 py-3 flex items-start gap-3 text-sm cursor-pointer transition-all"
                  :class="
                    activeSegmentId === seg.id
                      ? '!border-sky-400 !bg-sky-50/80 ring-1 ring-sky-200'
                      : ''
                  "
                  @click="jumpToSegment(seg)"
                >
                  <span
                    class="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-lg font-mono text-xs font-semibold shrink-0 tabular-nums mt-0.5"
                    :class="
                      activeSegmentId === seg.id
                        ? 'bg-sky-600 text-white'
                        : 'bg-sky-100/85 text-sky-800'
                    "
                  >
                    <Play class="w-3 h-3 fill-current" aria-hidden="true" />
                    {{ formatSec(seg.startSec) }}
                  </span>
                  <span class="text-slate-700 leading-relaxed flex-1">
                    <HighlightText :text="seg.text" :keyword="keyword" />
                  </span>
                  <Check
                    v-if="activeSegmentId === seg.id"
                    class="w-4 h-4 text-sky-600 shrink-0 mt-1"
                    aria-hidden="true"
                  />
                </button>
              </div>

              <div
                v-else-if="selectedDetail.content"
                class="pm-glass-tile pm-glass-static p-4 text-sm text-slate-700 whitespace-pre-wrap leading-relaxed"
              >
                <HighlightText :text="selectedDetail.content" :keyword="keyword" />
              </div>

              <div v-else class="pm-glass-tile pm-glass-static py-8 text-center text-xs text-slate-500">
                暂无逐字稿内容；可点击上方「重新转录」或「编辑纪要」录入演示文本。
              </div>
            </div>
          </template>
        </template>
      </section>
    </div>
  </div>
</template>
