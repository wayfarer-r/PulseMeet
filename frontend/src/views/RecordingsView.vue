<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  ArrowRight,
  AudioLines,
  Calendar,
  Clock,
  Download,
  FileText,
  Film,
  Play,
  Plus,
  RefreshCw,
  Trash2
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
  if (!bytes || bytes <= 0) return ''
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`
}

function statusBadgeClass(status: number): string {
  switch (status) {
    case 2:
      return 'bg-emerald-50 text-emerald-700 border border-emerald-200/80'
    case 1:
      return 'bg-sky-50 text-sky-700 border border-sky-200/80'
    case 0:
      return 'bg-amber-50 text-amber-700 border border-amber-200/80'
    default:
      return 'bg-rose-50 text-rose-700 border border-rose-200/80'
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
      `确定删除会议《${item.title}》吗？删除后关联的视频录像、音频与会议纪要将一并清理且不可恢复。`,
      '删除录像归档',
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
  ElMessage.success('会议录像归档已删除')
  if (selectedMeeting.value?.id === item.id) {
    selectedMeeting.value = null
  }
  await loadMeetings()
}

onMounted(loadMeetings)
</script>

<template>
  <div class="max-w-6xl mx-auto space-y-6" v-loading="loading">
    <!-- 顶部标题与操作栏（去除底层 HTTP 206 Range 协议说明小字） -->
    <div class="flex flex-wrap items-end justify-between gap-4">
      <div>
        <div class="flex items-center gap-2.5">
          <h1 class="text-2xl font-bold tracking-tight text-slate-900">会议录像库</h1>
          <span
            v-if="meetings.length > 0"
            class="px-2.5 py-0.5 rounded-full text-xs font-semibold bg-sky-50 text-sky-700 border border-sky-200/80 tabular-nums"
          >
            共 {{ meetings.length }} 场
          </span>
        </div>
        <p class="text-sm text-slate-500 mt-1">
          集中管理已归档的会议音视频录像，支持高清倍速回放、媒体下载与关联智能纪要查阅。
        </p>
      </div>

      <div class="flex items-center gap-2.5">
        <button
          type="button"
          class="px-3.5 py-2 rounded-xl text-xs sm:text-sm font-semibold bg-white hover:bg-slate-50 border border-slate-200 text-slate-700 flex items-center gap-1.5 cursor-pointer"
          @click="loadMeetings"
        >
          <RefreshCw class="w-4 h-4" :class="{ 'animate-spin': loading }" aria-hidden="true" />
          <span>刷新</span>
        </button>
        <button
          type="button"
          class="pm-btn-gradient px-4 py-2 rounded-xl text-xs sm:text-sm flex items-center gap-1.5 cursor-pointer"
          @click="router.push('/meeting-room')"
        >
          <Plus class="w-4 h-4" aria-hidden="true" />
          <span>发起新录制</span>
        </button>
      </div>
    </div>

    <!-- 空状态 -->
    <section
      v-if="!loading && meetings.length === 0"
      class="pm-glass-card pm-glass-static p-12 text-center space-y-4"
    >
      <div class="w-14 h-14 rounded-2xl bg-sky-50 text-sky-600 flex items-center justify-center mx-auto">
        <Film class="w-7 h-7" aria-hidden="true" />
      </div>
      <h2 class="text-lg font-bold text-slate-900">暂无会议录像归档</h2>
      <p class="text-sm text-slate-500 max-w-md mx-auto">
        前往「实时会议室」完成一场会议录制后，高清视频与标准音频将自动归档至此处。
      </p>
      <button
        type="button"
        class="pm-btn-gradient px-6 py-2.5 rounded-xl text-sm inline-flex items-center gap-2 cursor-pointer"
        @click="router.push('/meeting-room')"
      >
        <Play class="w-4 h-4 fill-current" aria-hidden="true" />
        <span>立即发起第一场会议</span>
      </button>
    </section>

    <!-- 主工作区：左侧紧凑状态卡片流 + 右侧影院级播放器（对应图 06 & 图 07） -->
    <div v-else class="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
      <!-- 左侧录像归档列表 -->
      <section class="lg:col-span-4 space-y-2.5 max-h-[760px] overflow-y-auto pr-1">
        <article
          v-for="item in meetings"
          :key="item.id"
          class="pm-glass-card p-4 cursor-pointer"
          :class="
            selectedMeeting?.id === item.id
              ? '!border-sky-400 ring-1 ring-sky-300/80 !bg-white'
              : ''
          "
          @click="selectMeeting(item)"
        >
          <div class="flex items-start justify-between gap-2.5">
            <h3 class="text-sm font-bold text-slate-900 line-clamp-1">{{ item.title }}</h3>
            <span
              class="px-2 py-0.5 rounded-full text-[11px] font-semibold shrink-0"
              :class="statusBadgeClass(item.meetingStatus)"
            >
              {{ item.meetingStatusLabel }}
            </span>
          </div>

          <div class="mt-2 flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-slate-500 tabular-nums">
            <span class="inline-flex items-center gap-1">
              <Calendar class="w-3.5 h-3.5 text-slate-400" aria-hidden="true" />
              {{ item.startTime?.slice(0, 16) }}
            </span>
            <span class="inline-flex items-center gap-1">
              <Clock class="w-3.5 h-3.5 text-slate-400" aria-hidden="true" />
              {{ formatDuration(item.actualDurationSec) }}
            </span>
            <span v-if="item.videoFileSize" class="text-slate-400">
              {{ formatFileSize(item.videoFileSize) }}
            </span>
          </div>

          <div class="mt-3 pt-2.5 border-t border-slate-100 flex items-center justify-between text-xs">
            <div class="flex flex-wrap items-center gap-1.5">
              <span
                class="px-2 py-0.5 rounded-md font-medium"
                :class="item.hasVideo ? 'bg-sky-50 text-sky-700' : 'bg-slate-100 text-slate-400'"
              >
                {{ item.hasVideo ? 'MP4 视频' : '无视频' }}
              </span>
              <span
                class="px-2 py-0.5 rounded-md font-medium"
                :class="item.hasAudio ? 'bg-teal-50 text-teal-700' : 'bg-slate-100 text-slate-400'"
              >
                {{ item.hasAudio ? 'WAV 音频' : '无音频' }}
              </span>
            </div>

            <button
              type="button"
              class="p-1.5 rounded-lg text-slate-400 hover:text-rose-600 hover:bg-rose-50 transition-colors cursor-pointer"
              title="删除该录制归档"
              aria-label="删除该录制归档"
              @click.stop="handleDelete(item)"
            >
              <Trash2 class="w-4 h-4" />
            </button>
          </div>
        </article>
      </section>

      <!-- 右侧影院级播放器、倍速/下载工具条与 AI 纪要跳转 -->
      <section class="lg:col-span-8 pm-glass-card pm-glass-static p-5 md:p-6 space-y-5">
        <template v-if="selectedMeeting">
          <!-- 播放器头部信息与直达 AI 纪要按钮 -->
          <div class="flex flex-wrap items-start justify-between gap-3">
            <div class="min-w-0 flex-1">
              <div class="flex flex-wrap items-center gap-2">
                <h2 class="text-lg font-bold text-slate-900 truncate">{{ selectedMeeting.title }}</h2>
                <span class="px-2.5 py-0.5 rounded-full text-xs font-semibold bg-sky-50 text-sky-700 border border-sky-200/70 shrink-0">
                  {{ selectedMeeting.transcribeStatusLabel }}
                </span>
              </div>
              <p class="text-xs text-slate-500 mt-1 tabular-nums">
                开始时间 {{ selectedMeeting.startTime }} · 录制时长 {{ formatDuration(selectedMeeting.actualDurationSec) }}
                <template v-if="selectedMeeting.videoFileSize">
                  · 文件大小 {{ formatFileSize(selectedMeeting.videoFileSize) }}
                </template>
              </p>
            </div>

            <button
              type="button"
              class="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-xl text-xs font-semibold bg-sky-50 hover:bg-sky-100/80 text-sky-700 border border-sky-200/80 transition-colors cursor-pointer shrink-0"
              @click="router.push({ path: '/minutes', query: { meetingId: String(selectedMeeting.id) } })"
            >
              <FileText class="w-3.5 h-3.5" aria-hidden="true" />
              <span>查看关联 AI 纪要</span>
              <ArrowRight class="w-3.5 h-3.5" aria-hidden="true" />
            </button>
          </div>

          <!-- 16:9 高清视频回放器与一行式控制工具栏 -->
          <div v-if="selectedMeeting.hasVideo" class="space-y-3.5">
            <div class="rounded-2xl overflow-hidden bg-slate-950 aspect-video shadow-md">
              <video
                ref="videoPlayerRef"
                :key="selectedVideoUrl"
                :src="selectedVideoUrl"
                controls
                preload="metadata"
                class="w-full h-full object-contain"
              />
            </div>

            <!-- 倍速分段器 + 音视频下载操作条 -->
            <div class="flex flex-wrap items-center justify-between gap-3 pt-0.5">
              <div class="inline-flex items-center gap-1 p-1 rounded-xl bg-slate-100/90 border border-slate-200/70 text-xs">
                <span class="px-2 text-slate-500 font-medium">倍速</span>
                <button
                  v-for="rate in [1, 1.25, 1.5, 2]"
                  :key="rate"
                  type="button"
                  class="px-2.5 py-1 rounded-lg font-semibold transition-all cursor-pointer tabular-nums"
                  :class="
                    playbackRate === rate
                      ? 'bg-white text-sky-700 shadow-2xs'
                      : 'text-slate-600 hover:text-slate-900'
                  "
                  @click="setRate(rate)"
                >
                  {{ rate }}x
                </button>
              </div>

              <div class="flex flex-wrap items-center gap-2">
                <a
                  v-if="selectedAudioUrl"
                  :href="selectedAudioUrl"
                  class="inline-flex items-center gap-1.5 px-3.5 py-1.5 rounded-xl text-xs font-semibold bg-teal-50 hover:bg-teal-100/80 text-teal-800 border border-teal-200/80 transition-colors"
                >
                  <AudioLines class="w-3.5 h-3.5" aria-hidden="true" />
                  <span>下载音频 (WAV)</span>
                </a>
                <a
                  :href="selectedVideoUrl"
                  :download="`meeting_${selectedMeeting.id}.mp4`"
                  class="inline-flex items-center gap-1.5 px-3.5 py-1.5 rounded-xl text-xs font-semibold bg-white hover:bg-slate-50 text-slate-800 border border-slate-200 transition-colors"
                >
                  <Download class="w-3.5 h-3.5" aria-hidden="true" />
                  <span>下载视频 (MP4)</span>
                </a>
              </div>
            </div>
          </div>

          <div
            v-else
            class="pm-glass-tile pm-glass-static py-16 text-center text-sm text-slate-500"
          >
            当前会议暂未生成可回放视频文件（可能仍在录制中或已取消）。
          </div>

          <!-- 关联智能纪要实时转写状态与重转入口 -->
          <TranscribeProgressCard
            v-if="selectedMeeting.hasAudio"
            :meeting-id="selectedMeeting.id"
            @completed="loadMeetings"
            @failed="loadMeetings"
          />
        </template>
      </section>
    </div>
  </div>
</template>
