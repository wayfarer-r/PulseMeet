<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  AlertCircle,
  CheckCircle2,
  Loader2,
  RefreshCw,
  Sparkles
} from 'lucide-vue-next'
import {
  retranscribeMinutesApi,
  subscribeTranscribeProgress,
  type TranscribeProgressEvent
} from '@/api/minutes'

const props = withDefaults(
  defineProps<{
    meetingId: number
    autoConnect?: boolean
  }>(),
  {
    autoConnect: true
  }
)

const emit = defineEmits<{
  (e: 'completed', event: TranscribeProgressEvent): void
  (e: 'failed', event: TranscribeProgressEvent): void
  (e: 'update', event: TranscribeProgressEvent): void
}>()

const progress = ref<TranscribeProgressEvent | null>(null)
const retrying = ref(false)
let unsubscribe: (() => void) | null = null

const isRunning = computed(() => {
  const s = progress.value?.transcribeStatus
  return s === 0 || s === 1
})

const progressStatus = computed(() => {
  if (progress.value?.transcribeStatus === 2) return 'success'
  if (progress.value?.transcribeStatus === 3) return 'exception'
  return ''
})

function connect(id: number) {
  cleanup()
  if (!id) return
  unsubscribe = subscribeTranscribeProgress(id, {
    onProgress: (evt) => {
      progress.value = evt
      emit('update', evt)
      if (evt.transcribeStatus === 2) {
        emit('completed', evt)
      } else if (evt.transcribeStatus === 3) {
        emit('failed', evt)
      }
    }
  })
}

function cleanup() {
  if (unsubscribe) {
    unsubscribe()
    unsubscribe = null
  }
}

async function handleRetranscribe() {
  retrying.value = true
  try {
    const snap = await retranscribeMinutesApi(props.meetingId)
    if (snap) {
      progress.value = snap
    }
    ElMessage.success('已重新启动语音转写任务')
    connect(props.meetingId)
  } finally {
    retrying.value = false
  }
}

watch(
  () => props.meetingId,
  (id) => {
    progress.value = null
    if (props.autoConnect !== false && id) {
      connect(id)
    }
  },
  { immediate: true }
)

onBeforeUnmount(cleanup)
</script>

<template>
  <div class="pm-glass-tile pm-glass-static p-4 space-y-2.5 text-left">
    <div class="flex flex-wrap items-center justify-between gap-2">
      <div class="flex items-center gap-2">
        <Loader2
          v-if="isRunning"
          class="w-4 h-4 text-sky-600 animate-spin shrink-0"
          aria-hidden="true"
        />
        <CheckCircle2
          v-else-if="progress?.transcribeStatus === 2"
          class="w-4 h-4 text-emerald-600 shrink-0"
          aria-hidden="true"
        />
        <AlertCircle
          v-else-if="progress?.transcribeStatus === 3"
          class="w-4 h-4 text-rose-600 shrink-0"
          aria-hidden="true"
        />
        <Sparkles v-else class="w-4 h-4 text-sky-600 shrink-0" aria-hidden="true" />

        <span class="text-xs sm:text-sm font-semibold text-slate-900">
          Whisper AI 纪要引擎 · {{ progress?.stageLabel || '准备同步进度' }}
        </span>
      </div>

      <button
        type="button"
        class="inline-flex items-center gap-1.5 px-3 py-1 rounded-lg text-xs font-semibold bg-white hover:bg-slate-50 border border-slate-200 text-slate-700 transition-colors cursor-pointer disabled:opacity-50"
        :disabled="retrying || isRunning"
        @click="handleRetranscribe"
      >
        <RefreshCw class="w-3.5 h-3.5" :class="{ 'animate-spin': retrying }" aria-hidden="true" />
        <span>{{ isRunning ? '转写中' : '重新转录' }}</span>
      </button>
    </div>

    <el-progress
      :percentage="progress?.percent ?? 5"
      :status="progressStatus"
      :stroke-width="7"
      :striped="isRunning"
      :striped-flow="isRunning"
    />

    <p
      class="text-xs leading-relaxed"
      :class="progress?.transcribeStatus === 3 ? 'text-rose-700' : 'text-slate-500'"
    >
      {{ progress?.message || '正在实时同步语音转写与摘要生成进度...' }}
    </p>
  </div>
</template>
