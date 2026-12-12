<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  Calendar,
  Clock,
  Download,
  FileText,
  FolderArchive,
  RefreshCw,
  Sparkles,
  Video
} from 'lucide-vue-next'
import TranscribeProgressCard from '@/components/TranscribeProgressCard.vue'
import {
  buildMinutesExportUrl,
  getMinutesDetailApi,
  listMinutesApi,
  type MinutesDetail,
  type MinutesListItem
} from '@/api/minutes'

const route = useRoute()
const router = useRouter()

const loadingList = ref(false)
const loadingDetail = ref(false)
const items = ref<MinutesListItem[]>([])
const selectedDetail = ref<MinutesDetail | null>(null)
const selectedMeetingId = ref<number | null>(null)

function formatSec(sec?: number | null): string {
  const safe = Math.max(0, Math.floor(sec ?? 0))
  const m = Math.floor(safe / 60)
  const s = safe % 60
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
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

async function loadList(keepSelection = true) {
  loadingList.value = true
  try {
    items.value = await listMinutesApi()
    const queryMeetingId = Number(route.query.meetingId || 0)
    if (queryMeetingId && items.value.some((i) => i.meetingId === queryMeetingId)) {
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
  loadingDetail.value = true
  try {
    selectedDetail.value = await getMinutesDetailApi(meetingId)
  } finally {
    loadingDetail.value = false
  }
}

async function handleTranscribeFinished() {
  if (selectedMeetingId.value) {
    await selectMeeting(selectedMeetingId.value)
  }
  const latest = await listMinutesApi()
  items.value = latest
}

onMounted(() => loadList(false))
</script>

<template>
  <div class="max-w-6xl mx-auto space-y-6">
    <!-- 顶部栏 -->
    <div class="flex flex-wrap items-center justify-between gap-4">
      <div>
        <h1 class="text-2xl font-bold text-slate-900">AI 纪要中心</h1>
        <p class="text-sm text-slate-600 mt-1">
          Whisper 双策略异步转写、SSE 实时进度推送与 MySQL + 本地归档双重持久化。
        </p>
      </div>

      <div class="flex items-center gap-3">
        <button
          type="button"
          class="px-4 py-2 rounded-xl text-sm font-semibold bg-white/70 hover:bg-white border border-white/90 text-slate-700 flex items-center gap-2 cursor-pointer"
          @click="loadList(true)"
        >
          <RefreshCw class="w-4 h-4" :class="{ 'animate-spin': loadingList }" aria-hidden="true" />
          <span>刷新纪要</span>
        </button>
        <button
          type="button"
          class="pm-btn-gradient px-4 py-2 rounded-xl text-sm flex items-center gap-2 cursor-pointer"
          @click="router.push('/meeting-room')"
        >
          <Video class="w-4 h-4" aria-hidden="true" />
          <span>发起新会议</span>
        </button>
      </div>
    </div>

    <!-- 空态 -->
    <section
      v-if="!loadingList && items.length === 0"
      class="pm-glass-card pm-glass-static p-12 text-center space-y-4"
    >
      <div class="w-14 h-14 rounded-2xl bg-sky-100/80 text-sky-600 flex items-center justify-center mx-auto">
        <FileText class="w-7 h-7" aria-hidden="true" />
      </div>
      <h2 class="text-lg font-bold text-slate-900">暂无会议纪要记录</h2>
      <p class="text-sm text-slate-600 max-w-md mx-auto">
        完成任意一场会议录制后，系统会自动通过事件驱动流水线调用 Whisper 生成带时间戳的会议纪要。
      </p>
      <button
        type="button"
        class="pm-btn-gradient px-6 py-2.5 rounded-xl text-sm inline-flex items-center gap-2 cursor-pointer"
        @click="router.push('/meeting-room')"
      >
        <Video class="w-4 h-4" aria-hidden="true" />
        <span>前往实时会议室</span>
      </button>
    </section>

    <!-- 左列表 + 右纪要详情 -->
    <div v-else class="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
      <!-- 左侧纪要列表 -->
      <section class="lg:col-span-4 space-y-3" v-loading="loadingList">
        <article
          v-for="item in items"
          :key="item.meetingId"
          class="pm-glass-card p-4 cursor-pointer space-y-2"
          :class="selectedMeetingId === item.meetingId ? '!border-sky-400/90 ring-1 ring-sky-200/80' : ''"
          @click="selectMeeting(item.meetingId)"
        >
          <div class="flex items-start justify-between gap-2">
            <h3 class="text-sm font-bold text-slate-900 line-clamp-1">{{ item.title }}</h3>
            <span
              class="px-2 py-0.5 rounded-full text-[11px] font-semibold shrink-0"
              :class="statusPillClass(item.transcribeStatus)"
            >
              {{ item.transcribeStatusLabel }}
            </span>
          </div>

          <div class="flex items-center gap-3 text-xs text-slate-500 tabular-nums">
            <span class="inline-flex items-center gap-1">
              <Calendar class="w-3.5 h-3.5" aria-hidden="true" />
              {{ item.meetingStartTime?.slice(0, 16) }}
            </span>
            <span class="inline-flex items-center gap-1">
              <Clock class="w-3.5 h-3.5" aria-hidden="true" />
              {{ formatSec(item.actualDurationSec) }}
            </span>
          </div>

          <p class="text-xs text-slate-600 line-clamp-2 leading-relaxed">
            {{ item.snippet || item.errorMsg || '等待 Whisper 转录完成...' }}
          </p>
        </article>
      </section>

      <!-- 右侧纪要详情与 SSE 实时进度 -->
      <section class="lg:col-span-8 pm-glass-card pm-glass-static p-6 space-y-5" v-loading="loadingDetail">
        <template v-if="selectedDetail">
          <div class="flex flex-wrap items-start justify-between gap-3">
            <div>
              <h2 class="text-xl font-bold text-slate-900">{{ selectedDetail.title }}</h2>
              <p class="text-xs text-slate-500 mt-1 tabular-nums">
                会议 #{{ selectedDetail.meetingId }} · {{ selectedDetail.meetingStartTime }} · 时长 {{ formatSec(selectedDetail.actualDurationSec) }}
              </p>
            </div>

            <div class="flex items-center gap-2">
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

          <!-- SSE 实时进度与重试组件 -->
          <TranscribeProgressCard
            :meeting-id="selectedDetail.meetingId"
            @completed="handleTranscribeFinished"
            @failed="handleTranscribeFinished"
          />

          <!-- 本地双重持久化路径 -->
          <div
            v-if="selectedDetail.filePath"
            class="flex items-center gap-2 text-xs text-teal-800 bg-teal-50/70 border border-teal-200/70 rounded-xl px-3.5 py-2"
          >
            <FolderArchive class="w-4 h-4 shrink-0 text-teal-600" aria-hidden="true" />
            <span class="truncate">本地归档文件已双重持久化：<span class="font-mono">{{ selectedDetail.filePath }}</span></span>
          </div>

          <!-- 结构化摘要 -->
          <div class="pm-glass-tile pm-glass-static p-5 space-y-2.5 !bg-emerald-50/45 !border-emerald-200/60">
            <div class="flex items-center gap-1.5 text-sm font-bold text-emerald-900">
              <Sparkles class="w-4 h-4 text-emerald-600" aria-hidden="true" />
              <span>AI 结构化摘要</span>
            </div>
            <pre class="whitespace-pre-wrap font-sans text-sm text-slate-700 leading-relaxed m-0">{{
              selectedDetail.summaryMd || '暂未生成结构化摘要（等待 Whisper 转录完成）。'
            }}</pre>
          </div>

          <!-- 带时间戳逐字稿分段 -->
          <div class="space-y-3">
            <h3 class="text-sm font-bold text-slate-900">完整转录逐字稿（带时间戳）</h3>

            <div
              v-if="selectedDetail.segments && selectedDetail.segments.length > 0"
              class="space-y-2 max-h-96 overflow-y-auto pr-1"
            >
              <div
                v-for="seg in selectedDetail.segments"
                :key="seg.id"
                class="pm-glass-tile pm-glass-static px-4 py-3 flex items-start gap-3 text-sm"
              >
                <span class="px-2 py-0.5 rounded-md bg-sky-100/85 text-sky-800 font-mono text-xs font-semibold shrink-0 tabular-nums mt-0.5">
                  {{ formatSec(seg.startSec) }}
                </span>
                <p class="text-slate-700 leading-relaxed m-0">{{ seg.text }}</p>
              </div>
            </div>

            <div
              v-else-if="selectedDetail.content"
              class="pm-glass-tile pm-glass-static p-4 text-sm text-slate-700 whitespace-pre-wrap leading-relaxed"
            >
              {{ selectedDetail.content }}
            </div>

            <div v-else class="pm-glass-tile pm-glass-static py-8 text-center text-xs text-slate-500">
              暂无逐字稿内容；请确认已配置 Whisper API Key 或本地 whisper.cpp 后点击上方「重新转录」。
            </div>
          </div>
        </template>
      </section>
    </div>
  </div>
</template>
