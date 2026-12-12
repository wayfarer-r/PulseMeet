<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  AudioLines,
  Calendar,
  Clock,
  Download,
  Film,
  Play,
  RefreshCw,
  Trash2,
  Video
} from 'lucide-vue-next'
import {
  buildAudioDownloadUrl,
  buildVideoStreamUrl,
  deleteMeetingApi,
  listMeetingsApi,
  type MeetingItem
} from '@/api/meeting'
import TranscribeProgressCard from '@/components/TranscribeProgressCard.vue'

const router = useRouter()

const loading = ref(false)
const meetings = ref<MeetingItem[]>([])
const selectedMeeting = ref<MeetingItem | null>(null)
const videoPlayerRef = ref<HTMLVideoElement | null>(null)
const playbackRate = ref<number>(1)

const selectedVideoUrl = computed(() => {
  if (!selectedMeeting.value || !selectedMeeting.value.hasVideo) return ''
  return buildVideoStreamUrl(selectedMeeting.value.id)
})

const selectedAudioUrl = computed(() => {
  if (!selectedMeeting.value || !selectedMeeting.value.hasAudio) return ''
  return buildAudioDownloadUrl(selectedMeeting.value.id)
})

function formatDuration(sec?: number | null): string {
  if (!sec || sec <= 0) return '00:00'
  const m = Math.floor(sec / 60)
  const s = sec % 60
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
}

function formatFileSize(bytes?: number | null): string {
  if (!bytes || bytes <= 0) return '-'
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`
}

function statusBadgeClass(status: number): string {
  switch (status) {
    case 2:
      return 'bg-emerald-100/80 text-emerald-800'
    case 1:
      return 'bg-sky-100/80 text-sky-800'
    case 0:
      return 'bg-amber-100/80 text-amber-800'
    default:
      return 'bg-rose-100/80 text-rose-800'
  }
}

async function loadMeetings() {
  loading.value = true
  try {
    const list = await listMeetingsApi()
    meetings.value = list
    if (list.length > 0) {
      const currentId = selectedMeeting.value?.id
      const matched = list.find((item) => item.id === currentId)
      selectedMeeting.value = matched || list.find((item) => item.hasVideo) || list[0]
    } else {
      selectedMeeting.value = null
    }
  } finally {
    loading.value = false
  }
}

function selectMeeting(item: MeetingItem) {
  selectedMeeting.value = item
  playbackRate.value = 1
}

function setRate(rate: number) {
  playbackRate.value = rate
  if (videoPlayerRef.value) {
    videoPlayerRef.value.playbackRate = rate
  }
}

async function handleDelete(item: MeetingItem) {
  try {
    await ElMessageBox.confirm(
      `确定删除会议《${item.title}》吗？对应的本地 MP4 视频与 WAV 音频文件也将同步清理。`,
      '删除录制归档',
      {
        type: 'warning',
        confirmButtonText: '确认删除',
        cancelButtonText: '取消'
      }
    )
  } catch {
    return
  }

  await deleteMeetingApi(item.id)
  ElMessage.success('会议记录及本地媒体文件已删除')
  if (selectedMeeting.value?.id === item.id) {
    selectedMeeting.value = null
  }
  await loadMeetings()
}

onMounted(loadMeetings)
</script>

<template>
  <div class="max-w-6xl mx-auto space-y-6" v-loading="loading">
    <!-- 头部操作栏 -->
    <div class="flex flex-wrap items-center justify-between gap-4">
      <div>
        <h1 class="text-2xl font-bold text-slate-900">FFmpeg 录制归档库</h1>
        <p class="text-sm text-slate-600 mt-1">
          支持 HTTP 206 Range 分片在线拖动回放标准 MP4 视频，并可随时下载抽离出的 16kHz 单声道 WAV 音频。
        </p>
      </div>

      <div class="flex items-center gap-3">
        <button
          type="button"
          class="px-4 py-2 rounded-xl text-sm font-semibold bg-white/70 hover:bg-white border border-white/90 text-slate-700 flex items-center gap-2 cursor-pointer"
          @click="loadMeetings"
        >
          <RefreshCw class="w-4 h-4" :class="{ 'animate-spin': loading }" aria-hidden="true" />
          <span>刷新列表</span>
        </button>
        <button
          type="button"
          class="pm-btn-gradient px-4 py-2 rounded-xl text-sm flex items-center gap-2 cursor-pointer"
          @click="router.push('/meeting-room')"
        >
          <Video class="w-4 h-4" aria-hidden="true" />
          <span>发起新录制</span>
        </button>
      </div>
    </div>

    <!-- 空状态 -->
    <section
      v-if="!loading && meetings.length === 0"
      class="pm-glass-card pm-glass-static p-12 text-center space-y-4"
    >
      <div class="w-14 h-14 rounded-2xl bg-sky-100/80 text-sky-600 flex items-center justify-center mx-auto">
        <Film class="w-7 h-7" aria-hidden="true" />
      </div>
      <h2 class="text-lg font-bold text-slate-900">暂无会议录制归档</h2>
      <p class="text-sm text-slate-600 max-w-md mx-auto">
        前往「实时会议室」完成一场屏幕共享或摄像头录制后，Java FFmpeg 将自动封装 MP4 与 WAV 归档在此。
      </p>
      <button
        type="button"
        class="pm-btn-gradient px-6 py-2.5 rounded-xl text-sm inline-flex items-center gap-2 cursor-pointer"
        @click="router.push('/meeting-room')"
      >
        <Play class="w-4 h-4" aria-hidden="true" />
        <span>立即发起第一场会议</span>
      </button>
    </section>

    <!-- 左列表 + 右 Range 视频播放器 -->
    <div v-else class="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
      <!-- 左侧会议归档列表 -->
      <section class="lg:col-span-5 space-y-3">
        <article
          v-for="item in meetings"
          :key="item.id"
          class="pm-glass-card p-4 cursor-pointer"
          :class="selectedMeeting?.id === item.id ? '!border-sky-400/90 ring-1 ring-sky-200/80' : ''"
          @click="selectMeeting(item)"
        >
          <div class="flex items-start justify-between gap-3">
            <h3 class="text-sm font-bold text-slate-900 line-clamp-1">{{ item.title }}</h3>
            <span
              class="px-2.5 py-0.5 rounded-full text-[11px] font-semibold shrink-0"
              :class="statusBadgeClass(item.meetingStatus)"
            >
              {{ item.meetingStatusLabel }}
            </span>
          </div>

          <div class="mt-2.5 flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-slate-500 tabular-nums">
            <span class="inline-flex items-center gap-1">
              <Calendar class="w-3.5 h-3.5" aria-hidden="true" />
              {{ item.startTime?.slice(0, 16) }}
            </span>
            <span class="inline-flex items-center gap-1">
              <Clock class="w-3.5 h-3.5" aria-hidden="true" />
              {{ formatDuration(item.actualDurationSec) }}
            </span>
            <span v-if="item.videoFileSize">{{ formatFileSize(item.videoFileSize) }}</span>
          </div>

          <div class="mt-3 pt-2.5 border-t border-white/70 flex items-center justify-between text-xs">
            <div class="flex items-center gap-2">
              <span
                class="px-2 py-0.5 rounded-md font-medium"
                :class="item.hasVideo ? 'bg-sky-100/80 text-sky-800' : 'bg-slate-100 text-slate-400'"
              >
                MP4 {{ item.hasVideo ? '就绪' : '无' }}
              </span>
              <span
                class="px-2 py-0.5 rounded-md font-medium"
                :class="item.hasAudio ? 'bg-teal-100/80 text-teal-800' : 'bg-slate-100 text-slate-400'"
              >
                16kHz WAV {{ item.hasAudio ? '就绪' : '无' }}
              </span>
            </div>

            <button
              type="button"
              class="p-1.5 rounded-lg text-slate-400 hover:text-rose-600 hover:bg-rose-50/80 transition-colors cursor-pointer"
              title="删除该录制归档"
              aria-label="删除该录制归档"
              @click.stop="handleDelete(item)"
            >
              <Trash2 class="w-4 h-4" />
            </button>
          </div>
        </article>
      </section>

      <!-- 右侧视频播放器与归档元数据 -->
      <section class="lg:col-span-7 pm-glass-card pm-glass-static p-5 md:p-6 space-y-5">
        <template v-if="selectedMeeting">
          <div class="flex flex-wrap items-start justify-between gap-3">
            <div>
              <h2 class="text-lg font-bold text-slate-900">{{ selectedMeeting.title }}</h2>
              <p class="text-xs text-slate-500 mt-1 tabular-nums">
                会议 ID #{{ selectedMeeting.id }} · 开始时间 {{ selectedMeeting.startTime }} · 实际录制 {{ formatDuration(selectedMeeting.actualDurationSec) }}
              </p>
            </div>
            <span class="px-3 py-1 rounded-full text-xs font-semibold bg-sky-100/80 text-sky-800">
              {{ selectedMeeting.transcribeStatusLabel }}
            </span>
          </div>

          <!-- HTML5 Range 视频播放器 -->
          <div v-if="selectedMeeting.hasVideo" class="space-y-3">
            <div class="rounded-2xl overflow-hidden bg-slate-900 aspect-video shadow-md">
              <video
                ref="videoPlayerRef"
                :key="selectedVideoUrl"
                :src="selectedVideoUrl"
                controls
                preload="metadata"
                class="w-full h-full object-contain"
              />
            </div>

            <div class="flex flex-wrap items-center justify-between gap-3">
              <div class="flex items-center gap-1.5 text-xs">
                <span class="text-slate-500 mr-1">播放倍速：</span>
                <button
                  v-for="rate in [1, 1.25, 1.5, 2]"
                  :key="rate"
                  type="button"
                  class="px-2.5 py-1 rounded-lg font-semibold transition-colors cursor-pointer"
                  :class="
                    playbackRate === rate
                      ? 'bg-sky-600 text-white'
                      : 'bg-white/70 hover:bg-white text-slate-700 border border-white/80'
                  "
                  @click="setRate(rate)"
                >
                  {{ rate }}x
                </button>
              </div>

              <div class="flex items-center gap-2">
                <a
                  v-if="selectedAudioUrl"
                  :href="selectedAudioUrl"
                  class="inline-flex items-center gap-1.5 px-3.5 py-1.5 rounded-xl text-xs font-semibold bg-teal-50/90 hover:bg-teal-100/90 text-teal-800 border border-teal-200/70 transition-colors"
                >
                  <AudioLines class="w-3.5 h-3.5" aria-hidden="true" />
                  <span>下载 16kHz WAV</span>
                </a>
                <a
                  :href="selectedVideoUrl"
                  :download="`meeting_${selectedMeeting.id}.mp4`"
                  class="inline-flex items-center gap-1.5 px-3.5 py-1.5 rounded-xl text-xs font-semibold bg-white/80 hover:bg-white text-slate-800 border border-white/90 transition-colors"
                >
                  <Download class="w-3.5 h-3.5" aria-hidden="true" />
                  <span>下载 MP4</span>
                </a>
              </div>
            </div>
          </div>

          <div
            v-else
            class="pm-glass-tile pm-glass-static py-14 text-center text-sm text-slate-500"
          >
            该会议未生成有效 MP4 视频文件（可能处于进行中或已取消）。
          </div>

          <!-- 关联 Whisper AI 转录 SSE 进度与重转 -->
          <div v-if="selectedMeeting.hasAudio" class="space-y-2.5">
            <TranscribeProgressCard
              :meeting-id="selectedMeeting.id"
              @completed="loadMeetings"
              @failed="loadMeetings"
            />
            <div class="flex justify-end">
              <button
                type="button"
                class="text-xs font-semibold text-sky-700 hover:text-sky-900 underline underline-offset-4 cursor-pointer"
                @click="router.push({ path: '/minutes', query: { meetingId: String(selectedMeeting.id) } })"
              >
                在 AI 纪要中心查看结构化摘要与逐字稿 →
              </button>
            </div>
          </div>

          <!-- 本地落盘路径详情 -->
          <div class="grid grid-cols-1 sm:grid-cols-2 gap-3 text-xs">
            <div class="pm-glass-tile pm-glass-static p-3.5">
              <div class="text-slate-500">MP4 归档路径（faststart）</div>
              <div class="font-mono text-slate-800 mt-1 break-all">{{ selectedMeeting.videoPath || '-' }}</div>
            </div>
            <div class="pm-glass-tile pm-glass-static p-3.5">
              <div class="text-slate-500">WAV 音频路径（16kHz 单声道）</div>
              <div class="font-mono text-slate-800 mt-1 break-all">{{ selectedMeeting.audioPath || '-' }}</div>
            </div>
          </div>
        </template>
      </section>
    </div>
  </div>
</template>
