<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { onBeforeRouteLeave, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  AlertTriangle,
  Camera,
  CameraOff,
  CheckCircle2,
  Clock,
  Crown,
  Film,
  Mic,
  MicOff,
  Monitor,
  MonitorOff,
  Play,
  Radio,
  Square,
  UploadCloud
} from 'lucide-vue-next'
import { useAuthStore } from '@/stores/auth'
import {
  cancelMeetingApi,
  startMeetingApi,
  uploadMeetingRecordingApi,
  type MeetingItem
} from '@/api/meeting'
import { MeetingMediaController } from '@/utils/meetingRecorder'
import TranscribeProgressCard from '@/components/TranscribeProgressCard.vue'

const router = useRouter()
const authStore = useAuthStore()

// 会议室状态：setup（会前配置）| recording（会中录制）| processing（上传与 FFmpeg 转码）| done（归档完成）
const phase = ref<'setup' | 'recording' | 'processing' | 'done'>('setup')

const maxDurationSec = computed(() => authStore.user?.maxMeetingDurationSec ?? 180)
const maxDurationMin = computed(() => Math.round(maxDurationSec.value / 60))

const setupForm = reactive({
  title: `智能会议记录 ${new Date().toLocaleDateString('zh-CN')}`,
  durationSec: 180,
  enableScreen: true,
  enableCamera: true,
  enableMic: true
})

const quickPresets = computed(() => {
  const base = [
    { label: '1 分钟（快速演示）', sec: 60 },
    { label: '3 分钟（标准上限）', sec: 180 }
  ]
  if (maxDurationSec.value >= 900) {
    base.push({ label: '15 分钟（会员）', sec: 900 })
  }
  if (maxDurationSec.value >= 1800) {
    base.push({ label: '30 分钟（会员）', sec: 1800 })
  }
  if (maxDurationSec.value >= 3600) {
    base.push({ label: '60 分钟（会员最长）', sec: 3600 })
  }
  return base
})

// 会中实时状态
const activeMeeting = ref<MeetingItem | null>(null)
const savedMeeting = ref<MeetingItem | null>(null)
const previewVideoRef = ref<HTMLVideoElement | null>(null)
const mediaController = ref<MeetingMediaController | null>(null)

const remainingSec = ref(0)
const elapsedSec = ref(0)
const screenActive = ref(false)
const cameraActive = ref(false)
const micActive = ref(false)
const audioLevel = ref(0)
const warningMessages = ref<string[]>([])
const meetingNotes = ref('')

const starting = ref(false)
const uploadPercent = ref(0)
const processingHint = ref('正在封装录制流...')
let countdownTimer: number | null = null
let finishingLock = false
let recordingStartedAtMs = 0
let recordingDeadlineMs = 0
let warning30Triggered = false

const isCountdownWarning = computed(() => phase.value === 'recording' && remainingSec.value > 0 && remainingSec.value <= 30)

function formatSeconds(total: number): string {
  const safe = Math.max(0, Math.floor(total))
  const h = Math.floor(safe / 3600)
  const m = Math.floor((safe % 3600) / 60)
  const s = safe % 60
  const pad = (n: number) => String(n).padStart(2, '0')
  return h > 0 ? `${pad(h)}:${pad(m)}:${pad(s)}` : `${pad(m)}:${pad(s)}`
}

async function handleStartMeeting() {
  const trimmedTitle = setupForm.title.trim()
  if (trimmedTitle.length < 2) {
    ElMessage.warning('请输入至少 2 个字的会议标题')
    return
  }
  if (setupForm.durationSec < 10) {
    ElMessage.warning('单次会议时长至少为 10 秒')
    return
  }
  if (setupForm.durationSec > maxDurationSec.value) {
    ElMessage.warning(`当前账号单次会议最长 ${maxDurationMin.value} 分钟，请调短时长或前往会员中心升级`)
    return
  }

  starting.value = true
  warningMessages.value = []
  let createdMeeting: MeetingItem | null = null
  const controller = new MeetingMediaController(1280, 720)

  try {
    createdMeeting = await startMeetingApi({
      title: trimmedTitle,
      plannedDurationSec: setupForm.durationSec
    })

    const result = await controller.start({
      enableScreen: setupForm.enableScreen,
      enableCamera: setupForm.enableCamera,
      enableMic: setupForm.enableMic,
      onScreenEnded: () => {
        screenActive.value = false
        ElMessage.info('屏幕共享已停止，会议仍在继续录制')
      },
      onAudioLevel: (lvl) => {
        audioLevel.value = lvl
      }
    })

    mediaController.value = controller
    activeMeeting.value = createdMeeting
    screenActive.value = result.screenActive
    cameraActive.value = result.cameraActive
    micActive.value = result.micActive
    warningMessages.value = result.warnings

    if (result.warnings.length > 0) {
      ElMessage.warning(result.warnings[0])
    }

    const nowMs = Date.now()
    recordingStartedAtMs = nowMs
    recordingDeadlineMs = nowMs + setupForm.durationSec * 1000
    warning30Triggered = setupForm.durationSec <= 30
    remainingSec.value = setupForm.durationSec
    elapsedSec.value = 0
    phase.value = 'recording'
    authStore.setRecordingState(true)

    await nextTick()
    if (previewVideoRef.value) {
      previewVideoRef.value.srcObject = result.previewStream
      await previewVideoRef.value.play().catch(() => {})
    }

    startCountdownLoop()
    ElMessage.success('会议已开始，自动录制进行中')
  } catch (err: any) {
    controller.dispose()
    if (createdMeeting) {
      await cancelMeetingApi(createdMeeting.id).catch(() => {})
    }
    ElMessage.error(err?.message || '启动会议录制失败，请检查浏览器媒体设备权限')
  } finally {
    starting.value = false
  }
}

function syncCountdownClock() {
  if (phase.value !== 'recording' || recordingDeadlineMs <= 0) return
  const nowMs = Date.now()
  const elapsed = Math.max(0, Math.floor((nowMs - recordingStartedAtMs) / 1000))
  const remaining = Math.max(0, Math.ceil((recordingDeadlineMs - nowMs) / 1000))
  elapsedSec.value = elapsed
  remainingSec.value = remaining
  if (!warning30Triggered && remaining > 0 && remaining <= 30) {
    warning30Triggered = true
    ElMessage.warning('会议倒计时剩余 30 秒，归零后将自动结束并保存视频')
  }
  if (remaining <= 0) {
    stopCountdownLoop()
    ElMessage.info('会议倒计时归零，正在自动结束并保存录制...')
    void finishAndSaveMeeting()
  }
}

function startCountdownLoop() {
  stopCountdownLoop()
  countdownTimer = window.setInterval(syncCountdownClock, 1000)
}

function stopCountdownLoop() {
  if (countdownTimer !== null) {
    clearInterval(countdownTimer)
    countdownTimer = null
  }
}

async function handleToggleMic() {
  if (!mediaController.value) return
  try {
    micActive.value = await mediaController.value.toggleMic()
    ElMessage.info(micActive.value ? '麦克风已开启' : '麦克风已静音')
  } catch {
    ElMessage.warning('无法访问麦克风设备，请检查浏览器权限')
  }
}

async function handleToggleCamera() {
  if (!mediaController.value) return
  try {
    cameraActive.value = await mediaController.value.toggleCamera()
    ElMessage.info(cameraActive.value ? '摄像头画中画已开启' : '摄像头已关闭')
  } catch {
    ElMessage.warning('未检测到可用摄像头，已保持当前画面模式')
  }
}

async function handleToggleScreen() {
  if (!mediaController.value) return
  try {
    screenActive.value = await mediaController.value.toggleScreenShare()
    ElMessage.info(screenActive.value ? '屏幕共享已开启' : '屏幕共享已停止')
  } catch {
    ElMessage.info('已取消切换屏幕共享')
  }
}

async function confirmManualFinish() {
  try {
    await ElMessageBox.confirm(
      '结束会议后将停止录制、上传音视频流并由 Java FFmpeg 自动封装 MP4 与抽离 WAV 音频，确定结束吗？',
      '结束并保存会议',
      {
        type: 'info',
        confirmButtonText: '确认结束并保存',
        cancelButtonText: '继续开会'
      }
    )
  } catch {
    return
  }
  await finishAndSaveMeeting()
}

async function finishAndSaveMeeting() {
  if (finishingLock || !activeMeeting.value || !mediaController.value) return
  finishingLock = true
  stopCountdownLoop()

  const meetingId = activeMeeting.value.id
  const actualElapsed =
    recordingStartedAtMs > 0
      ? Math.max(1, Math.round((Date.now() - recordingStartedAtMs) / 1000))
      : Math.max(1, elapsedSec.value)
  elapsedSec.value = actualElapsed
  const recordedSeconds = actualElapsed
  phase.value = 'processing'
  uploadPercent.value = 0
  processingHint.value = '正在封装本地录制流...'

  try {
    const blob = await mediaController.value.stopAndBuildBlob()
    mediaController.value = null
    if (previewVideoRef.value) {
      previewVideoRef.value.srcObject = null
    }

    processingHint.value = '正在上传录制文件至 Java 后端...'
    const result = await uploadMeetingRecordingApi(meetingId, blob, recordedSeconds, (pct) => {
      uploadPercent.value = pct
      if (pct >= 100) {
        processingHint.value = '上传完成，FFmpeg 正在封装标准 MP4 并抽离 16kHz WAV 音频...'
      }
    })

    savedMeeting.value = result
    authStore.setRecordingState(false)
    phase.value = 'done'
    ElMessage.success('会议视频与音频已由 FFmpeg 成功归档！')
  } catch (err: any) {
    authStore.setRecordingState(false)
    phase.value = 'setup'
    ElMessage.error(err?.message || '上传或 FFmpeg 转码失败，请重试')
  } finally {
    finishingLock = false
  }
}

function resetToNewMeeting() {
  activeMeeting.value = null
  savedMeeting.value = null
  meetingNotes.value = ''
  warningMessages.value = []
  setupForm.title = `智能会议记录 ${new Date().toLocaleTimeString('zh-CN', { hour12: false })}`
  setupForm.durationSec = Math.min(setupForm.durationSec, maxDurationSec.value)
  phase.value = 'setup'
}

function handleBeforeUnload(e: BeforeUnloadEvent) {
  if (phase.value === 'recording' || phase.value === 'processing') {
    e.preventDefault()
    e.returnValue = ''
  }
}

onBeforeRouteLeave(async () => {
  if (phase.value === 'recording') {
    await ElMessageBox.alert(
      '当前正在进行会议录制，请先点击底部“结束并保存视频”按钮，避免音视频数据丢失。',
      '会议录制进行中',
      { type: 'warning', confirmButtonText: '留在会议室' }
    )
    return false
  }
  if (phase.value === 'processing') {
    ElMessage.warning('正在上传并转码保存会议视频，请稍候完成...')
    return false
  }
  return true
})

function handleVisibilityChange() {
  if (typeof document !== 'undefined' && !document.hidden) {
    syncCountdownClock()
  }
}

onMounted(() => {
  setupForm.durationSec = Math.min(180, maxDurationSec.value)
  window.addEventListener('beforeunload', handleBeforeUnload)
  if (typeof document !== 'undefined') {
    document.addEventListener('visibilitychange', handleVisibilityChange)
  }
})

onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', handleBeforeUnload)
  if (typeof document !== 'undefined') {
    document.removeEventListener('visibilitychange', handleVisibilityChange)
  }
  stopCountdownLoop()
  mediaController.value?.dispose()
  authStore.setRecordingState(false)
})
</script>

<template>
  <div class="max-w-6xl mx-auto space-y-6">
    <!-- 状态 1：会前配置界面 -->
    <template v-if="phase === 'setup'">
      <section class="pm-glass-card pm-glass-static p-7 md:p-8 space-y-6">
        <div class="flex flex-wrap items-start justify-between gap-4">
          <div>
            <h1 class="text-2xl font-bold text-slate-900">发起智能录制会议</h1>
            <p class="text-sm text-slate-600 mt-1">
              开启后将自动合成屏幕共享与摄像头画中画并实时录制，会后由 Java FFmpeg 自动封装标准 MP4 与 16kHz WAV。
            </p>
          </div>
          <div class="pm-glass-tile pm-glass-static px-4 py-2.5 flex items-center gap-2 text-xs font-medium text-slate-700">
            <Crown class="w-4 h-4 text-sky-600" aria-hidden="true" />
            <span>当前单次最长倒计时：<strong class="text-slate-900 tabular-nums">{{ maxDurationMin }} 分钟</strong></span>
            <button
              v-if="!authStore.isMember"
              type="button"
              class="ml-1 text-sky-700 font-semibold hover:underline cursor-pointer"
              @click="router.push('/membership')"
            >
              升级会员
            </button>
          </div>
        </div>

        <div class="grid grid-cols-1 lg:grid-cols-12 gap-6">
          <!-- 左侧表单配置 -->
          <div class="lg:col-span-7 space-y-5">
            <div class="space-y-2">
              <label for="meeting-title-input" class="block text-sm font-semibold text-slate-800">会议主题</label>
              <el-input
                id="meeting-title-input"
                v-model="setupForm.title"
                size="large"
                maxlength="120"
                show-word-limit
                placeholder="例如：Q4 产品架构评审与需求同步"
              />
            </div>

            <div class="space-y-2.5">
              <div class="flex items-center justify-between">
                <label class="text-sm font-semibold text-slate-800">会议倒计时时长</label>
                <span class="text-xs text-slate-500 tabular-nums">
                  已选 {{ formatSeconds(setupForm.durationSec) }}（上限 {{ maxDurationMin }} 分钟）
                </span>
              </div>

              <div class="flex flex-wrap gap-2">
                <button
                  v-for="preset in quickPresets"
                  :key="preset.sec"
                  type="button"
                  class="px-3.5 py-2 rounded-xl text-xs font-semibold transition-all duration-200 cursor-pointer border"
                  :class="
                    setupForm.durationSec === preset.sec
                      ? 'bg-sky-600 text-white border-sky-600 shadow-sm'
                      : 'bg-white/60 hover:bg-white/85 text-slate-700 border-white/80'
                  "
                  @click="setupForm.durationSec = preset.sec"
                >
                  {{ preset.label }}
                </button>
              </div>

              <div class="flex items-center gap-3 pt-1">
                <el-slider
                  v-model="setupForm.durationSec"
                  :min="15"
                  :max="maxDurationSec"
                  :step="15"
                  class="flex-1"
                />
                <el-input-number
                  v-model="setupForm.durationSec"
                  :min="10"
                  :max="maxDurationSec"
                  :step="15"
                  size="small"
                  class="w-32"
                />
                <span class="text-xs text-slate-500 shrink-0">秒</span>
              </div>
              <p class="text-xs text-slate-500">
                提示：答辩演示时可拉到 30–60 秒，直观展示剩余 ≤30 秒红色警示与归零自动保存闭环。
              </p>
            </div>
          </div>

          <!-- 右侧采集源选择小方格 -->
          <div class="lg:col-span-5 space-y-3">
            <div class="text-sm font-semibold text-slate-800">音视频采集源配置</div>

            <button
              type="button"
              class="w-full pm-glass-tile p-4 flex items-center justify-between text-left cursor-pointer"
              :class="setupForm.enableScreen ? '!border-sky-300 !bg-sky-50/60' : ''"
              @click="setupForm.enableScreen = !setupForm.enableScreen"
            >
              <div class="flex items-center gap-3">
                <span class="w-9 h-9 rounded-xl bg-sky-100/80 text-sky-700 flex items-center justify-center">
                  <Monitor class="w-4 h-4" aria-hidden="true" />
                </span>
                <div>
                  <div class="text-sm font-semibold text-slate-900">屏幕共享主画面</div>
                  <div class="text-xs text-slate-500">采集桌面、窗口或浏览器标签页</div>
                </div>
              </div>
              <el-switch :model-value="setupForm.enableScreen" />
            </button>

            <button
              type="button"
              class="w-full pm-glass-tile p-4 flex items-center justify-between text-left cursor-pointer"
              :class="setupForm.enableCamera ? '!border-teal-300 !bg-teal-50/55' : ''"
              @click="setupForm.enableCamera = !setupForm.enableCamera"
            >
              <div class="flex items-center gap-3">
                <span class="w-9 h-9 rounded-xl bg-teal-100/80 text-teal-700 flex items-center justify-center">
                  <Camera class="w-4 h-4" aria-hidden="true" />
                </span>
                <div>
                  <div class="text-sm font-semibold text-slate-900">摄像头画中画</div>
                  <div class="text-xs text-slate-500">无摄像头设备时自动优雅降级</div>
                </div>
              </div>
              <el-switch :model-value="setupForm.enableCamera" />
            </button>

            <button
              type="button"
              class="w-full pm-glass-tile p-4 flex items-center justify-between text-left cursor-pointer"
              :class="setupForm.enableMic ? '!border-sky-300 !bg-sky-50/60' : ''"
              @click="setupForm.enableMic = !setupForm.enableMic"
            >
              <div class="flex items-center gap-3">
                <span class="w-9 h-9 rounded-xl bg-sky-100/80 text-sky-700 flex items-center justify-center">
                  <Mic class="w-4 h-4" aria-hidden="true" />
                </span>
                <div>
                  <div class="text-sm font-semibold text-slate-900">麦克风语音采集</div>
                  <div class="text-xs text-slate-500">开启回声消除与降噪，供 Whisper 转写</div>
                </div>
              </div>
              <el-switch :model-value="setupForm.enableMic" />
            </button>
          </div>
        </div>

        <div class="pt-3 border-t border-white/70 flex flex-wrap items-center justify-between gap-4">
          <div class="text-xs text-slate-500">
            浏览器弹窗请求屏幕共享权限时，可勾选“同时分享标签页音频”以录制系统声。
          </div>
          <button
            type="button"
            class="pm-btn-gradient px-7 py-3 rounded-xl text-sm flex items-center gap-2 cursor-pointer disabled:opacity-60"
            :disabled="starting"
            @click="handleStartMeeting"
          >
            <Play class="w-4 h-4" aria-hidden="true" />
            <span>{{ starting ? '正在初始化音视频设备...' : '进入会议室并开始录制' }}</span>
          </button>
        </div>
      </section>
    </template>

    <!-- 状态 2：会中沉浸式录制界面（参考 light_03_meeting_room.png） -->
    <template v-else-if="phase === 'recording'">
      <!-- 顶部会议状态条 -->
      <section class="pm-glass-card pm-glass-static px-5 py-3.5 flex flex-wrap items-center justify-between gap-3">
        <div class="flex flex-wrap items-center gap-3 min-w-0">
          <h1 class="text-lg font-bold text-slate-900 truncate max-w-md">{{ activeMeeting?.title }}</h1>
          <span class="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-semibold bg-rose-100/90 text-rose-700">
            <span class="w-2 h-2 rounded-full bg-rose-500 animate-pulse" />
            REC {{ formatSeconds(elapsedSec) }} · 录制中
          </span>
          <span
            v-if="screenActive"
            class="inline-flex items-center gap-1 px-2.5 py-1 rounded-full text-xs font-medium bg-sky-100/85 text-sky-800"
          >
            <Monitor class="w-3.5 h-3.5" aria-hidden="true" />
            屏幕共享中
          </span>
        </div>

        <!-- 动态倒计时警示胶囊（≤30秒变红闪烁） -->
        <div
          class="inline-flex items-center gap-2 px-4 py-1.5 rounded-full text-sm font-bold tabular-nums border transition-colors"
          :class="
            isCountdownWarning
              ? 'bg-rose-600 text-white border-rose-500 animate-pulse shadow-md'
              : 'bg-white/75 text-slate-900 border-white/90'
          "
        >
          <AlertTriangle v-if="isCountdownWarning" class="w-4 h-4" aria-hidden="true" />
          <Clock v-else class="w-4 h-4 text-sky-600" aria-hidden="true" />
          <span>倒计时 {{ formatSeconds(remainingSec) }}</span>
        </div>
      </section>

      <!-- 设备降级提示条 -->
      <div
        v-for="(warn, idx) in warningMessages"
        :key="idx"
        class="pm-glass-tile pm-glass-static px-4 py-2.5 !bg-amber-50/75 !border-amber-200/80 text-amber-900 text-xs flex items-center gap-2"
      >
        <AlertTriangle class="w-4 h-4 text-amber-600 shrink-0" aria-hidden="true" />
        <span>{{ warn }}</span>
      </div>

      <!-- 主画面 + 右侧实时状态栏 -->
      <div class="grid grid-cols-1 lg:grid-cols-12 gap-5 items-stretch">
        <!-- 左侧主画布预览 -->
        <div class="lg:col-span-8 pm-glass-card pm-glass-static p-3.5 flex flex-col gap-3">
          <div class="relative rounded-2xl overflow-hidden bg-slate-900 aspect-video shadow-inner">
            <video
              ref="previewVideoRef"
              autoplay
              muted
              playsinline
              class="w-full h-full object-contain"
            />
            <span class="absolute top-3 left-3 px-2.5 py-1 rounded-lg bg-slate-900/65 text-white/90 text-xs backdrop-blur-md">
              Canvas 1280×720 · 24fps 实时合成画中画
            </span>
          </div>

          <!-- 底部居中悬浮毛玻璃控制坞 -->
          <div class="flex justify-center pt-1">
            <div class="pm-glass-tile pm-glass-static px-4 py-2.5 !rounded-full flex flex-wrap items-center justify-center gap-2.5 shadow-md">
              <button
                type="button"
                class="w-11 h-11 rounded-full flex items-center justify-center transition-colors cursor-pointer"
                :class="micActive ? 'bg-white text-slate-800 hover:bg-sky-50' : 'bg-rose-100 text-rose-700 hover:bg-rose-200'"
                :title="micActive ? '静音麦克风' : '取消静音'"
                :aria-label="micActive ? '静音麦克风' : '取消静音'"
                @click="handleToggleMic"
              >
                <Mic v-if="micActive" class="w-5 h-5" />
                <MicOff v-else class="w-5 h-5" />
              </button>

              <button
                type="button"
                class="w-11 h-11 rounded-full flex items-center justify-center transition-colors cursor-pointer"
                :class="cameraActive ? 'bg-white text-slate-800 hover:bg-sky-50' : 'bg-slate-200/80 text-slate-500 hover:bg-slate-300/80'"
                :title="cameraActive ? '关闭摄像头画中画' : '开启摄像头画中画'"
                :aria-label="cameraActive ? '关闭摄像头画中画' : '开启摄像头画中画'"
                @click="handleToggleCamera"
              >
                <Camera v-if="cameraActive" class="w-5 h-5" />
                <CameraOff v-else class="w-5 h-5" />
              </button>

              <button
                type="button"
                class="w-11 h-11 rounded-full flex items-center justify-center transition-colors cursor-pointer"
                :class="screenActive ? 'bg-sky-500 text-white hover:bg-sky-600 shadow-sm' : 'bg-white text-slate-700 hover:bg-sky-50'"
                :title="screenActive ? '停止屏幕共享' : '开启屏幕共享'"
                :aria-label="screenActive ? '停止屏幕共享' : '开启屏幕共享'"
                @click="handleToggleScreen"
              >
                <Monitor v-if="screenActive" class="w-5 h-5" />
                <MonitorOff v-else class="w-5 h-5" />
              </button>

              <div class="w-px h-6 bg-slate-300/70 mx-1" aria-hidden="true" />

              <button
                type="button"
                class="px-5 py-2.5 rounded-full bg-rose-600 hover:bg-rose-700 text-white text-sm font-semibold flex items-center gap-2 shadow-sm transition-colors cursor-pointer"
                @click="confirmManualFinish"
              >
                <Square class="w-4 h-4 fill-current" aria-hidden="true" />
                <span>结束并保存视频</span>
              </button>
            </div>
          </div>
        </div>

        <!-- 右侧会议动态与备忘栏 -->
        <aside class="lg:col-span-4 pm-glass-card pm-glass-static p-5 flex flex-col justify-between gap-5">
          <div class="space-y-4">
            <h2 class="text-sm font-bold text-slate-900 flex items-center gap-2">
              <Radio class="w-4 h-4 text-sky-600" aria-hidden="true" />
              <span>实时采集与 FFmpeg 管道状态</span>
            </h2>

            <!-- 实时音量条 -->
            <div class="pm-glass-tile pm-glass-static p-3.5 space-y-2">
              <div class="flex items-center justify-between text-xs">
                <span class="text-slate-600 font-medium">麦克风电平监测</span>
                <span class="font-semibold" :class="micActive ? 'text-emerald-700' : 'text-rose-600'">
                  {{ micActive ? '拾音中' : '已静音' }}
                </span>
              </div>
              <div class="h-2 rounded-full bg-slate-200/80 overflow-hidden">
                <div
                  class="h-full rounded-full transition-all duration-100"
                  style="background: linear-gradient(90deg, #0ea5e9, #10b981)"
                  :style="{ width: `${audioLevel}%` }"
                />
              </div>
            </div>

            <div class="space-y-2 text-xs text-slate-600">
              <div class="flex justify-between py-1.5 border-b border-white/60">
                <span>屏幕共享轨</span>
                <span class="font-semibold text-slate-800">{{ screenActive ? '已接入' : '未开启' }}</span>
              </div>
              <div class="flex justify-between py-1.5 border-b border-white/60">
                <span>摄像头画中画</span>
                <span class="font-semibold text-slate-800">{{ cameraActive ? '右下角叠加' : '已降级/关闭' }}</span>
              </div>
              <div class="flex justify-between py-1.5 border-b border-white/60">
                <span>会后自动流水线</span>
                <span class="font-semibold text-teal-700">MP4 + 16kHz WAV</span>
              </div>
            </div>

            <div class="space-y-1.5">
              <label for="live-notes" class="block text-xs font-semibold text-slate-700">会中临时速记（本地草稿）</label>
              <el-input
                id="live-notes"
                v-model="meetingNotes"
                type="textarea"
                :rows="5"
                placeholder="记录会议要点或待办，结束后系统将自动生成完整 AI 纪要..."
              />
            </div>
          </div>

          <div class="text-xs text-slate-500 bg-white/50 rounded-xl p-3 border border-white/70">
            录制过程中已自动启用防误退出保护；点击结束按钮或倒计时归零后，视频将自动上传转码并安全入库。
          </div>
        </aside>
      </div>
    </template>

    <!-- 状态 3：上传与 FFmpeg 转码处理中 -->
    <template v-else-if="phase === 'processing'">
      <section class="pm-glass-card pm-glass-static p-10 max-w-xl mx-auto text-center space-y-5">
        <div class="w-16 h-16 rounded-2xl bg-sky-100/80 text-sky-600 flex items-center justify-center mx-auto">
          <UploadCloud class="w-8 h-8 animate-bounce" aria-hidden="true" />
        </div>
        <h2 class="text-xl font-bold text-slate-900">正在处理并归档会议音视频</h2>
        <p class="text-sm text-slate-600">{{ processingHint }}</p>
        <el-progress :percentage="uploadPercent" :stroke-width="10" striped striped-flow />
        <p class="text-xs text-slate-500">请勿关闭或刷新浏览器页面，FFmpeg 封装标准 MP4 与 16kHz WAV 通常仅需数秒。</p>
      </section>
    </template>

    <!-- 状态 4：归档完成 -->
    <template v-else>
      <section class="pm-glass-card pm-glass-static p-8 md:p-10 max-w-2xl mx-auto text-center space-y-5">
        <div class="w-16 h-16 rounded-2xl bg-emerald-100/85 text-emerald-600 flex items-center justify-center mx-auto">
          <CheckCircle2 class="w-9 h-9" aria-hidden="true" />
        </div>
        <div class="space-y-1.5">
          <h2 class="text-2xl font-bold text-slate-900">会议录制与 FFmpeg 归档完成</h2>
          <p class="text-sm text-slate-600">
            《{{ savedMeeting?.title }}》已生成标准 MP4 视频与 16kHz 单声道 WAV 音频，并已自动写入数据库与本地归档目录。
          </p>
        </div>

        <div class="grid grid-cols-2 gap-3 text-left text-xs">
          <div class="pm-glass-tile pm-glass-static p-3.5">
            <div class="text-slate-500">MP4 视频归档路径</div>
            <div class="font-mono text-slate-800 mt-1 break-all">{{ savedMeeting?.videoPath }}</div>
          </div>
          <div class="pm-glass-tile pm-glass-static p-3.5">
            <div class="text-slate-500">16kHz WAV 音频路径</div>
            <div class="font-mono text-slate-800 mt-1 break-all">{{ savedMeeting?.audioPath }}</div>
          </div>
        </div>

        <!-- 实时 SSE Whisper 转录进度 -->
        <TranscribeProgressCard v-if="savedMeeting" :meeting-id="savedMeeting.id" />

        <div class="flex flex-wrap items-center justify-center gap-3 pt-2">
          <button
            type="button"
            class="pm-btn-gradient px-6 py-2.5 rounded-xl text-sm flex items-center gap-2 cursor-pointer"
            @click="router.push({ path: '/minutes', query: { meetingId: String(savedMeeting?.id || '') } })"
          >
            <CheckCircle2 class="w-4 h-4" aria-hidden="true" />
            <span>前往 AI 纪要中心查看</span>
          </button>
          <button
            type="button"
            class="px-5 py-2.5 rounded-xl text-sm font-semibold bg-white/80 hover:bg-white border border-white/90 text-slate-700 flex items-center gap-2 cursor-pointer"
            @click="router.push('/recordings')"
          >
            <Film class="w-4 h-4" aria-hidden="true" />
            <span>前往录制库回放</span>
          </button>
          <button
            type="button"
            class="px-5 py-2.5 rounded-xl text-sm font-semibold bg-white/60 hover:bg-white border border-white/80 text-slate-600 cursor-pointer"
            @click="resetToNewMeeting"
          >
            发起下一场会议
          </button>
        </div>
      </section>
    </template>
  </div>
</template>
