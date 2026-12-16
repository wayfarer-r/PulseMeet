<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { onBeforeRouteLeave, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  AlertTriangle,
  ArrowRight,
  Camera,
  CameraOff,
  Check,
  CheckCircle2,
  Clock,
  Crown,
  FileText,
  Film,
  FolderCheck,
  Mic,
  MicOff,
  Monitor,
  MonitorOff,
  NotebookPen,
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
import {
  MicTester,
  describeMicError,
  listAudioInputDevices,
  type AudioInputDevice
} from '@/utils/micTester'
import TranscribeProgressCard from '@/components/TranscribeProgressCard.vue'

const router = useRouter()
const authStore = useAuthStore()

// 会议室四阶段：setup（会前准备）| recording（会中录制）| processing（上传归档）| done（完成分流）
const phase = ref<'setup' | 'recording' | 'processing' | 'done'>('setup')

const maxDurationSec = computed(() => authStore.user?.maxMeetingDurationSec ?? 180)
const maxDurationMin = computed(() => Math.round(maxDurationSec.value / 60))

const setupForm = reactive({
  title: `项目周例会 ${new Date().toLocaleDateString('zh-CN')}`,
  durationSec: 180,
  enableScreen: true,
  enableCamera: true,
  enableMic: true
})

const quickPresets = computed(() => {
  const base = [
    { label: '1 分钟', sec: 60, vip: false },
    { label: '3 分钟', sec: 180, vip: false }
  ]
  if (maxDurationSec.value >= 900) {
    base.push({ label: '15 分钟', sec: 900, vip: true })
  }
  if (maxDurationSec.value >= 1800) {
    base.push({ label: '30 分钟', sec: 1800, vip: true })
  }
  if (maxDurationSec.value >= 3600) {
    base.push({ label: '60 分钟', sec: 3600, vip: true })
  }
  return base
})

const lobbyWaveBars = [28, 52, 74, 42, 86, 60, 92, 48, 70, 36, 64, 30]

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
const micDeviceLabel = ref('')

// 会前麦克风检测与输入设备选择
const micTester = ref<MicTester | null>(null)
const micTesting = ref(false)
const micTestLevel = ref(0)
const micTestError = ref('')
const micTestDeviceLabel = ref('')
const micDevices = ref<AudioInputDevice[]>([])
const selectedMicDeviceId = ref('')

const starting = ref(false)
const uploadPercent = ref(0)
const processingHint = ref('正在整理本地音视频录制流...')
let countdownTimer: number | null = null
let finishingLock = false
let recordingStartedAtMs = 0
let recordingDeadlineMs = 0
let warning30Triggered = false

const isCountdownWarning = computed(
  () => phase.value === 'recording' && remainingSec.value > 0 && remainingSec.value <= 30
)

function formatSeconds(total: number): string {
  const safe = Math.max(0, Math.floor(total))
  const h = Math.floor(safe / 3600)
  const m = Math.floor((safe % 3600) / 60)
  const s = safe % 60
  const pad = (n: number) => String(n).padStart(2, '0')
  return h > 0 ? `${pad(h)}:${pad(m)}:${pad(s)}` : `${pad(m)}:${pad(s)}`
}

async function refreshMicDevices() {
  const devices = await listAudioInputDevices()
  micDevices.value = devices
  if (selectedMicDeviceId.value && !devices.some((d) => d.deviceId === selectedMicDeviceId.value)) {
    selectedMicDeviceId.value = ''
  }
}

function stopMicTest() {
  micTester.value?.stop()
  micTester.value = null
  micTesting.value = false
  micTestLevel.value = 0
}

async function toggleMicTest() {
  if (micTesting.value) {
    stopMicTest()
    return
  }
  micTestError.value = ''
  micTestLevel.value = 0
  micTestDeviceLabel.value = ''
  micTesting.value = true
  const tester = new MicTester()
  micTester.value = tester
  try {
    const info = await tester.start(selectedMicDeviceId.value || undefined, (lvl) => {
      if (micTester.value === tester) {
        micTestLevel.value = lvl
      }
    })
    if (micTester.value !== tester) {
      tester.stop()
      return
    }
    micTestDeviceLabel.value = info.deviceLabel
    setupForm.enableMic = true
    await refreshMicDevices()
    ElMessage.success(`麦克风可用：${info.deviceLabel}，请对着麦克风说话观察电平`)
  } catch (err: any) {
    stopMicTest()
    micTestError.value = err?.message || describeMicError(err)
    ElMessage.error(micTestError.value)
  }
}

async function handleMicDeviceChange() {
  stopMicTest()
  micTestError.value = ''
  await toggleMicTest()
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
    ElMessage.warning(`当前账号单次会议最长 ${maxDurationMin.value} 分钟，请调短时长或升级会员权益`)
    return
  }

  starting.value = true
  warningMessages.value = []
  stopMicTest()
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
      micDeviceId: selectedMicDeviceId.value || undefined,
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
    micDeviceLabel.value = result.micDeviceLabel || ''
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
    ElMessage.success('会议录制已开启')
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
  } catch (err: any) {
    ElMessage.warning(err?.message || '无法访问麦克风设备，请检查浏览器权限')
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
      '确认结束当前会议录制吗？结束后将自动保存高清视频并启动智能纪要生成。',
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

    processingHint.value = '正在上传会议录制文件...'
    const result = await uploadMeetingRecordingApi(meetingId, blob, recordedSeconds, (pct) => {
      uploadPercent.value = pct
      if (pct >= 100) {
        processingHint.value = '上传完成，正在生成高清 MP4 视频与标准音频归档...'
      }
    })

    savedMeeting.value = result
    authStore.setRecordingState(false)
    phase.value = 'done'
    ElMessage.success('会议音视频已成功归档')
  } catch (err: any) {
    authStore.setRecordingState(false)
    phase.value = 'setup'
    ElMessage.error(err?.message || '上传或音视频归档失败，请重试')
  } finally {
    finishingLock = false
  }
}

function resetToNewMeeting() {
  activeMeeting.value = null
  savedMeeting.value = null
  meetingNotes.value = ''
  warningMessages.value = []
  micDeviceLabel.value = ''
  setupForm.title = `项目周例会 ${new Date().toLocaleTimeString('zh-CN', { hour12: false })}`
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
      '当前正在进行会议录制，请先点击底部“结束并保存”按钮完成归档，避免音视频数据丢失。',
      '录制防丢流保护',
      { type: 'warning', confirmButtonText: '我知道了，返回会议室' }
    )
    return false
  }
  if (phase.value === 'processing') {
    ElMessage.warning('正在上传并归档会议视频，请稍候完成...')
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
  void refreshMicDevices()
})

onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', handleBeforeUnload)
  if (typeof document !== 'undefined') {
    document.removeEventListener('visibilitychange', handleVisibilityChange)
  }
  stopCountdownLoop()
  stopMicTest()
  mediaController.value?.dispose()
  authStore.setRecordingState(false)
})
</script>

<template>
  <div class="max-w-6xl mx-auto space-y-5">
    <!-- ==================== 状态 1：会前准备与设备预览大厅（对应图 02） ==================== -->
    <template v-if="phase === 'setup'">
      <!-- 头部说明与配额胶囊 -->
      <div class="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 class="text-2xl font-bold tracking-tight text-slate-900">实时会议室</h1>
          <p class="text-sm text-slate-500 mt-1">
            自由组合屏幕共享、人像画中画与麦克风拾音，会后自动完成高清视频归档与智能纪要生成。
          </p>
        </div>

        <div class="inline-flex items-center gap-2 px-3.5 py-2 rounded-xl bg-white border border-slate-200/85 text-xs font-medium text-slate-600 shadow-2xs">
          <Crown class="w-4 h-4 text-sky-600" aria-hidden="true" />
          <span>单场时长配额：<strong class="text-slate-900 tabular-nums">{{ maxDurationMin }} 分钟</strong></span>
          <button
            v-if="!authStore.isMember"
            type="button"
            class="ml-1 text-sky-700 font-semibold hover:underline cursor-pointer"
            @click="router.push('/membership')"
          >
            升级会员 →
          </button>
        </div>
      </div>

      <!-- 左右双栏会前候场布局 -->
      <section class="grid grid-cols-1 lg:grid-cols-12 gap-6 items-stretch">
        <!-- 左栏：16:9 画面布局预览舞台 + 采集源开关组 -->
        <div class="lg:col-span-7 pm-glass-card pm-glass-static p-5 flex flex-col justify-between gap-4">
          <div
            class="relative aspect-video w-full rounded-2xl overflow-hidden border border-slate-800/80 flex flex-col justify-between p-4 select-none"
            style="background: radial-gradient(circle at 25% 20%, #1e3a5f 0%, #0f172a 70%)"
          >
            <!-- 顶部已选采集通道状态胶囊 -->
            <div class="flex flex-wrap items-center justify-between gap-2 z-10">
              <div class="flex flex-wrap items-center gap-1.5">
                <span
                  class="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[11px] font-semibold backdrop-blur-md"
                  :class="setupForm.enableScreen ? 'bg-sky-500/25 text-sky-200 border border-sky-400/30' : 'bg-slate-800/80 text-slate-400'"
                >
                  <Monitor class="w-3 h-3" aria-hidden="true" />
                  {{ setupForm.enableScreen ? '屏幕共享已开启' : '屏幕共享关闭' }}
                </span>
                <span
                  class="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[11px] font-semibold backdrop-blur-md"
                  :class="setupForm.enableMic ? 'bg-emerald-500/25 text-emerald-200 border border-emerald-400/30' : 'bg-slate-800/80 text-slate-400'"
                >
                  <Mic class="w-3 h-3" aria-hidden="true" />
                  {{ setupForm.enableMic ? '麦克风就绪' : '静音入场' }}
                </span>
              </div>

              <span class="px-2.5 py-1 rounded-full text-[11px] font-mono font-semibold bg-slate-900/70 text-slate-200 border border-white/10 tabular-nums">
                预计时长 {{ formatSeconds(setupForm.durationSec) }}
              </span>
            </div>

            <!-- 中央视觉示意舞台 -->
            <div class="my-auto flex flex-col items-center justify-center text-center space-y-2.5 z-10 px-4">
              <div class="w-12 h-12 rounded-2xl bg-white/10 border border-white/15 backdrop-blur-md text-sky-300 flex items-center justify-center">
                <Monitor v-if="setupForm.enableScreen" class="w-6 h-6" aria-hidden="true" />
                <Camera v-else-if="setupForm.enableCamera" class="w-6 h-6" aria-hidden="true" />
                <Mic v-else class="w-6 h-6" aria-hidden="true" />
              </div>
              <div class="text-sm font-semibold text-white">
                {{
                  setupForm.enableScreen
                    ? '主画面将采集您选择的桌面、应用窗口或标签页'
                    : '仅人像或语音会议录制模式'
                }}
              </div>
              <p class="text-xs text-slate-300/80 max-w-sm">
                点击右侧「开始录制会议」后，在浏览器授权弹窗选择需要共享的画面即可开始录制
              </p>
            </div>

            <!-- 底部音浪指示 & 右下角摄像头画中画示意窗 -->
            <div class="flex items-end justify-between gap-3 z-10">
              <div class="flex items-center gap-1 h-7 px-3 py-1 rounded-full bg-slate-900/65 border border-white/10">
                <span
                  v-for="(bar, idx) in lobbyWaveBars"
                  :key="idx"
                  class="w-1 rounded-full transition-all"
                  :class="setupForm.enableMic ? 'bg-emerald-400/90' : 'bg-slate-600'"
                  :style="{ height: setupForm.enableMic ? `${Math.round(bar * 0.18)}px` : '4px' }"
                />
              </div>

              <div
                v-if="setupForm.enableCamera"
                class="w-28 sm:w-32 aspect-video rounded-xl bg-slate-800/90 border border-sky-400/40 shadow-lg flex flex-col items-center justify-center gap-1 text-[11px] text-sky-200"
              >
                <Camera class="w-4 h-4 text-sky-300" aria-hidden="true" />
                <span>人像画中画</span>
              </div>
            </div>
          </div>

          <!-- 底部三项硬件采集源卡片开关 -->
          <div class="grid grid-cols-1 sm:grid-cols-3 gap-3">
            <button
              type="button"
              class="pm-glass-tile p-3.5 flex items-center justify-between gap-2 text-left cursor-pointer"
              :class="setupForm.enableScreen ? '!border-sky-300 !bg-sky-50/70' : ''"
              @click="setupForm.enableScreen = !setupForm.enableScreen"
            >
              <div class="flex items-center gap-2.5 min-w-0">
                <span
                  class="w-8 h-8 rounded-xl flex items-center justify-center shrink-0"
                  :class="setupForm.enableScreen ? 'bg-sky-600 text-white' : 'bg-slate-100 text-slate-500'"
                >
                  <Monitor class="w-4 h-4" aria-hidden="true" />
                </span>
                <div class="min-w-0">
                  <div class="text-xs font-bold text-slate-900 truncate">屏幕共享</div>
                  <div class="text-[11px] text-slate-500 truncate">{{ setupForm.enableScreen ? '已开启' : '已关闭' }}</div>
                </div>
              </div>
              <el-switch :model-value="setupForm.enableScreen" size="small" />
            </button>

            <button
              type="button"
              class="pm-glass-tile p-3.5 flex items-center justify-between gap-2 text-left cursor-pointer"
              :class="setupForm.enableCamera ? '!border-teal-300 !bg-teal-50/70' : ''"
              @click="setupForm.enableCamera = !setupForm.enableCamera"
            >
              <div class="flex items-center gap-2.5 min-w-0">
                <span
                  class="w-8 h-8 rounded-xl flex items-center justify-center shrink-0"
                  :class="setupForm.enableCamera ? 'bg-teal-600 text-white' : 'bg-slate-100 text-slate-500'"
                >
                  <Camera class="w-4 h-4" aria-hidden="true" />
                </span>
                <div class="min-w-0">
                  <div class="text-xs font-bold text-slate-900 truncate">人像画中画</div>
                  <div class="text-[11px] text-slate-500 truncate">{{ setupForm.enableCamera ? '自动叠加' : '已关闭' }}</div>
                </div>
              </div>
              <el-switch :model-value="setupForm.enableCamera" size="small" />
            </button>

            <button
              type="button"
              class="pm-glass-tile p-3.5 flex items-center justify-between gap-2 text-left cursor-pointer"
              :class="setupForm.enableMic ? '!border-emerald-300 !bg-emerald-50/70' : ''"
              @click="setupForm.enableMic = !setupForm.enableMic"
            >
              <div class="flex items-center gap-2.5 min-w-0">
                <span
                  class="w-8 h-8 rounded-xl flex items-center justify-center shrink-0"
                  :class="setupForm.enableMic ? 'bg-emerald-600 text-white' : 'bg-slate-100 text-slate-500'"
                >
                  <Mic class="w-4 h-4" aria-hidden="true" />
                </span>
                <div class="min-w-0">
                  <div class="text-xs font-bold text-slate-900 truncate">麦克风拾音</div>
                  <div class="text-[11px] text-slate-500 truncate">{{ setupForm.enableMic ? '智能降噪' : '静音' }}</div>
                </div>
              </div>
              <el-switch :model-value="setupForm.enableMic" size="small" />
            </button>
          </div>

          <!-- 会前麦克风检测：独立试音 + 输入设备选择，提前确认说话有声音 -->
          <div class="pm-glass-tile pm-glass-static p-3.5 space-y-3">
            <div class="flex flex-wrap items-center justify-between gap-2">
              <div class="flex items-center gap-2.5 min-w-0">
                <span
                  class="w-8 h-8 rounded-xl flex items-center justify-center shrink-0"
                  :class="micTesting ? 'bg-emerald-600 text-white' : 'bg-slate-100 text-slate-500'"
                >
                  <Mic class="w-4 h-4" aria-hidden="true" />
                </span>
                <div class="min-w-0">
                  <div class="text-xs font-bold text-slate-900">麦克风检测</div>
                  <div class="text-[11px] text-slate-500 truncate">
                    {{
                      micTesting
                        ? `正在拾音：${micTestDeviceLabel || '请对着麦克风说话'}`
                        : '会前先试音，确认说话时电平条会跳动'
                    }}
                  </div>
                </div>
              </div>
              <button
                type="button"
                class="px-3 py-1.5 rounded-xl text-xs font-semibold border cursor-pointer transition-colors"
                :class="
                  micTesting
                    ? 'bg-rose-50 text-rose-700 border-rose-200 hover:bg-rose-100'
                    : 'bg-sky-600 text-white border-sky-600 hover:bg-sky-700'
                "
                @click="toggleMicTest"
              >
                {{ micTesting ? '停止测试' : '测试麦克风' }}
              </button>
            </div>

            <div class="flex flex-col sm:flex-row sm:items-center gap-2.5">
              <select
                v-model="selectedMicDeviceId"
                class="text-xs rounded-xl border border-slate-200 bg-white px-2.5 py-2 text-slate-700 outline-none focus:border-sky-400 sm:max-w-[220px] w-full"
                aria-label="选择麦克风输入设备"
                @change="handleMicDeviceChange"
              >
                <option value="">系统默认麦克风</option>
                <option v-for="device in micDevices" :key="device.deviceId" :value="device.deviceId">
                  {{ device.label }}
                </option>
              </select>
              <div class="flex-1 h-2 rounded-full bg-slate-200/80 overflow-hidden">
                <div
                  class="h-full rounded-full transition-all duration-100"
                  style="background: linear-gradient(90deg, #0284c7, #10b981)"
                  :style="{ width: `${micTesting ? micTestLevel : 0}%` }"
                />
              </div>
              <span class="text-[11px] font-semibold tabular-nums shrink-0" :class="micTesting ? 'text-emerald-700' : 'text-slate-400'">
                {{ micTesting ? `${micTestLevel}%` : '未测试' }}
              </span>
            </div>

            <div v-if="micTestError" class="text-[11px] text-rose-600 leading-relaxed">
              {{ micTestError }}
            </div>
          </div>
        </div>

        <!-- 右栏：会议参数配置与一键开启卡 -->
        <div class="lg:col-span-5 pm-glass-card pm-glass-static p-6 flex flex-col justify-between gap-6">
          <div class="space-y-5">
            <div>
              <h2 class="text-base font-bold text-slate-900">会议信息与时长设置</h2>
              <p class="text-xs text-slate-500 mt-0.5">倒计时结束前 30 秒将自动发出提醒，归零后自动保存归档</p>
            </div>

            <!-- 会议主题 -->
            <div class="space-y-2">
              <label for="meeting-title-input" class="block text-xs font-semibold text-slate-700">
                会议主题
              </label>
              <el-input
                id="meeting-title-input"
                v-model="setupForm.title"
                size="large"
                maxlength="120"
                show-word-limit
                placeholder="请输入会议主题，如：Q4 产品迭代评审会"
              />
            </div>

            <!-- 倒计时时长快捷胶囊与滑块 -->
            <div class="space-y-3">
              <div class="flex items-center justify-between">
                <label class="text-xs font-semibold text-slate-700">计划录制时长</label>
                <span class="text-xs font-semibold text-sky-700 tabular-nums">
                  {{ formatSeconds(setupForm.durationSec) }} / 上限 {{ maxDurationMin }} 分钟
                </span>
              </div>

              <div class="flex flex-wrap gap-2">
                <button
                  v-for="preset in quickPresets"
                  :key="preset.sec"
                  type="button"
                  class="px-3 py-1.5 rounded-xl text-xs font-semibold transition-all duration-150 cursor-pointer border inline-flex items-center gap-1"
                  :class="
                    setupForm.durationSec === preset.sec
                      ? 'bg-sky-600 text-white border-sky-600 shadow-xs'
                      : 'bg-slate-50 hover:bg-white text-slate-700 border-slate-200/90'
                  "
                  @click="setupForm.durationSec = preset.sec"
                >
                  <Crown v-if="preset.vip" class="w-3 h-3" :class="setupForm.durationSec === preset.sec ? 'text-amber-200' : 'text-amber-500'" aria-hidden="true" />
                  <span>{{ preset.label }}</span>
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
                <div class="flex items-center gap-1.5 shrink-0">
                  <el-input-number
                    v-model="setupForm.durationSec"
                    :min="10"
                    :max="maxDurationSec"
                    :step="15"
                    size="small"
                    class="!w-28"
                  />
                  <span class="text-xs text-slate-500">秒</span>
                </div>
              </div>
            </div>
          </div>

          <div class="space-y-3 pt-4 border-t border-slate-100">
            <button
              type="button"
              class="w-full pm-btn-gradient py-3 px-6 rounded-xl text-sm flex items-center justify-center gap-2 cursor-pointer disabled:opacity-60"
              :disabled="starting"
              @click="handleStartMeeting"
            >
              <Play class="w-4 h-4 fill-current" aria-hidden="true" />
              <span>{{ starting ? '正在初始化音视频设备...' : '开始录制会议' }}</span>
            </button>
            <p class="text-[11px] text-slate-400 text-center">
              如需同时录制网页或演示视频声音，请在系统共享窗口勾选“同时共享音频”
            </p>
          </div>
        </div>
      </section>
    </template>

    <!-- ==================== 状态 2：会中沉浸式录制舞台（对应图 03 & 图 04 弹窗） ==================== -->
    <template v-else-if="phase === 'recording'">
      <!-- 顶部精炼会议计时与倒计时警示栏 -->
      <section class="pm-glass-card pm-glass-static px-5 py-3.5 flex flex-wrap items-center justify-between gap-3">
        <div class="flex flex-wrap items-center gap-2.5 min-w-0">
          <span class="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-bold bg-rose-50 text-rose-700 border border-rose-200/80 tabular-nums">
            <span class="w-2 h-2 rounded-full bg-rose-500 animate-pulse" />
            REC {{ formatSeconds(elapsedSec) }} · 录制中
          </span>

          <h1 class="text-base sm:text-lg font-bold text-slate-900 truncate max-w-md">
            {{ activeMeeting?.title }}
          </h1>

          <span
            v-if="screenActive"
            class="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-xs font-semibold bg-sky-50 text-sky-700 border border-sky-200/80"
          >
            <Monitor class="w-3.5 h-3.5" aria-hidden="true" />
            屏幕共享中
          </span>
        </div>

        <!-- 动态倒计时胶囊（≤30s 自动切换红底脉冲警示态） -->
        <div
          class="inline-flex items-center gap-2 px-4 py-1.5 rounded-full text-sm font-bold tabular-nums border transition-colors"
          :class="
            isCountdownWarning
              ? 'bg-rose-600 text-white border-rose-500 animate-pulse shadow-md'
              : 'bg-slate-50 text-slate-900 border-slate-200/90'
          "
        >
          <AlertTriangle v-if="isCountdownWarning" class="w-4 h-4" aria-hidden="true" />
          <Clock v-else class="w-4 h-4 text-sky-600" aria-hidden="true" />
          <span>倒计时 {{ formatSeconds(remainingSec) }}</span>
        </div>
      </section>

      <!-- 硬件降级温和提醒条 -->
      <div
        v-for="(warn, idx) in warningMessages"
        :key="idx"
        class="pm-glass-tile pm-glass-static px-4 py-2.5 !bg-amber-50/90 !border-amber-200 text-amber-900 text-xs flex items-center gap-2"
      >
        <AlertTriangle class="w-4 h-4 text-amber-600 shrink-0" aria-hidden="true" />
        <span>{{ warn }}</span>
      </div>

      <!-- 主录制画布 + 右侧纯净监测与速记栏 -->
      <div class="grid grid-cols-1 lg:grid-cols-12 gap-5 items-stretch">
        <!-- 左侧 16:9 纯净画布与底部悬浮控制坞 -->
        <div class="lg:col-span-8 pm-glass-card pm-glass-static p-4 flex flex-col justify-between gap-3.5">
          <div class="relative rounded-2xl overflow-hidden bg-slate-950 aspect-video shadow-inner">
            <video
              ref="previewVideoRef"
              autoplay
              muted
              playsinline
              class="w-full h-full object-contain"
            />
          </div>

          <!-- 底部居中悬浮控制坞 -->
          <div class="flex justify-center">
            <div class="inline-flex flex-wrap items-center justify-center gap-2.5 px-4 py-2 rounded-full bg-slate-900/95 text-white shadow-lg border border-slate-800">
              <button
                type="button"
                class="w-10 h-10 rounded-full flex items-center justify-center transition-colors cursor-pointer"
                :class="micActive ? 'bg-white/12 text-white hover:bg-white/20' : 'bg-rose-500/25 text-rose-300 hover:bg-rose-500/35'"
                :title="micActive ? '静音麦克风' : '取消静音'"
                :aria-label="micActive ? '静音麦克风' : '取消静音'"
                @click="handleToggleMic"
              >
                <Mic v-if="micActive" class="w-4 h-4" />
                <MicOff v-else class="w-4 h-4" />
              </button>

              <button
                type="button"
                class="w-10 h-10 rounded-full flex items-center justify-center transition-colors cursor-pointer"
                :class="cameraActive ? 'bg-white/12 text-white hover:bg-white/20' : 'bg-white/5 text-slate-400 hover:bg-white/12'"
                :title="cameraActive ? '关闭摄像头画中画' : '开启摄像头画中画'"
                :aria-label="cameraActive ? '关闭摄像头画中画' : '开启摄像头画中画'"
                @click="handleToggleCamera"
              >
                <Camera v-if="cameraActive" class="w-4 h-4" />
                <CameraOff v-else class="w-4 h-4" />
              </button>

              <button
                type="button"
                class="w-10 h-10 rounded-full flex items-center justify-center transition-colors cursor-pointer"
                :class="screenActive ? 'bg-sky-500 text-white hover:bg-sky-600' : 'bg-white/10 text-slate-300 hover:bg-white/20'"
                :title="screenActive ? '停止屏幕共享' : '开启屏幕共享'"
                :aria-label="screenActive ? '停止屏幕共享' : '开启屏幕共享'"
                @click="handleToggleScreen"
              >
                <Monitor v-if="screenActive" class="w-4 h-4" />
                <MonitorOff v-else class="w-4 h-4" />
              </button>

              <div class="w-px h-5 bg-slate-700 mx-1" aria-hidden="true" />

              <button
                type="button"
                aria-label="结束并保存"
                class="px-5 py-2 rounded-full bg-rose-600 hover:bg-rose-500 text-white text-xs sm:text-sm font-semibold flex items-center gap-2 shadow-xs transition-colors cursor-pointer"
                @click="confirmManualFinish"
              >
                <Square class="w-3.5 h-3.5 fill-current" aria-hidden="true" />
                <span>结束并保存</span>
              </button>
            </div>
          </div>
        </div>

        <!-- 右侧实时声纹电平与会中速记便签 -->
        <aside class="lg:col-span-4 pm-glass-card pm-glass-static p-5 flex flex-col justify-between gap-5">
          <div class="space-y-4">
            <h2 class="text-sm font-bold text-slate-900 flex items-center gap-2">
              <Radio class="w-4 h-4 text-sky-600" aria-hidden="true" />
              <span>实时音视频监测</span>
            </h2>

            <!-- 实时音频电平条 -->
            <div class="pm-glass-tile pm-glass-static p-3.5 space-y-2">
              <div class="flex items-center justify-between text-xs">
                <span class="text-slate-600 font-medium">麦克风输入电平</span>
                <span class="font-semibold" :class="micActive ? 'text-emerald-700' : 'text-rose-600'">
                  {{ micActive ? '拾音中' : '已静音' }}
                </span>
              </div>
              <div class="h-2 rounded-full bg-slate-200/80 overflow-hidden">
                <div
                  class="h-full rounded-full transition-all duration-100"
                  style="background: linear-gradient(90deg, #0284c7, #10b981)"
                  :style="{ width: `${audioLevel}%` }"
                />
              </div>
              <div class="text-[11px] text-slate-400 truncate">
                {{ micDeviceLabel ? `输入设备：${micDeviceLabel}` : (micActive ? '输入设备：系统默认麦克风' : '未获取到麦克风输入设备') }}
              </div>
            </div>

            <!-- 简洁通道状态表 -->
            <div class="grid grid-cols-2 gap-2.5 text-xs">
              <div class="pm-glass-tile pm-glass-static px-3 py-2.5">
                <div class="text-slate-400">屏幕画面</div>
                <div class="font-semibold text-slate-800 mt-0.5">{{ screenActive ? '共享中' : '未开启' }}</div>
              </div>
              <div class="pm-glass-tile pm-glass-static px-3 py-2.5">
                <div class="text-slate-400">人像画中画</div>
                <div class="font-semibold text-slate-800 mt-0.5">{{ cameraActive ? '右下角叠加' : '已降级/关闭' }}</div>
              </div>
            </div>

            <!-- 会中速记便签 -->
            <div class="space-y-2 pt-1">
              <label for="live-notes" class="flex items-center gap-1.5 text-xs font-bold text-slate-800">
                <NotebookPen class="w-3.5 h-3.5 text-sky-600" aria-hidden="true" />
                <span>会中速记便签</span>
              </label>
              <el-input
                id="live-notes"
                v-model="meetingNotes"
                type="textarea"
                :rows="7"
                placeholder="随时记录关键讨论结论或行动项，会后系统将自动生成完整结构化纪要..."
              />
            </div>
          </div>
        </aside>
      </div>
    </template>

    <!-- ==================== 状态 3：上传与媒体标准化归档处理中 ==================== -->
    <template v-else-if="phase === 'processing'">
      <section class="pm-glass-card pm-glass-static p-8 md:p-10 max-w-xl mx-auto text-center space-y-5">
        <div class="w-14 h-14 rounded-2xl bg-sky-50 text-sky-600 flex items-center justify-center mx-auto">
          <UploadCloud class="w-7 h-7 animate-bounce" aria-hidden="true" />
        </div>
        <div class="space-y-1">
          <h2 class="text-xl font-bold text-slate-900">正在处理并归档会议音视频</h2>
          <p class="text-sm text-slate-500">{{ processingHint }}</p>
        </div>
        <el-progress :percentage="uploadPercent" :stroke-width="9" striped striped-flow />
        <p class="text-xs text-slate-400">正在保存高清视频文件，请勿关闭当前页面</p>
      </section>
    </template>

    <!-- ==================== 状态 4：会后归档完成与三向分流（对应图 05） ==================== -->
    <template v-else>
      <section class="pm-glass-card pm-glass-static p-7 md:p-9 max-w-2xl mx-auto space-y-6">
        <!-- 顶部完成标题与三步水平流水线 -->
        <div class="text-center space-y-3">
          <div class="w-14 h-14 rounded-2xl bg-emerald-50 text-emerald-600 border border-emerald-200/70 flex items-center justify-center mx-auto">
            <CheckCircle2 class="w-8 h-8" aria-hidden="true" />
          </div>
          <div class="space-y-1">
            <h2 class="text-2xl font-bold text-slate-900">会议录制已完成归档</h2>
            <p class="text-sm text-slate-500">
              《{{ savedMeeting?.title }}》高清回放视频与标准音频已安全保存，智能纪要正在后台同步生成。
            </p>
          </div>
        </div>

        <!-- 三步水平完成状态指示条 -->
        <div class="grid grid-cols-3 gap-2.5 text-xs">
          <div class="pm-glass-tile pm-glass-static px-3 py-2.5 flex items-center gap-2 !bg-emerald-50/70 !border-emerald-200/80">
            <span class="w-5 h-5 rounded-full bg-emerald-600 text-white flex items-center justify-center shrink-0">
              <Check class="w-3 h-3 stroke-[3]" aria-hidden="true" />
            </span>
            <span class="font-semibold text-emerald-900 truncate">1. 录制流采集完成</span>
          </div>
          <div class="pm-glass-tile pm-glass-static px-3 py-2.5 flex items-center gap-2 !bg-emerald-50/70 !border-emerald-200/80">
            <span class="w-5 h-5 rounded-full bg-emerald-600 text-white flex items-center justify-center shrink-0">
              <Check class="w-3 h-3 stroke-[3]" aria-hidden="true" />
            </span>
            <span class="font-semibold text-emerald-900 truncate">2. 音视频标准归档</span>
          </div>
          <div class="pm-glass-tile pm-glass-static px-3 py-2.5 flex items-center gap-2 !bg-sky-50/80 !border-sky-200/80">
            <span class="w-5 h-5 rounded-full bg-sky-600 text-white flex items-center justify-center text-[11px] font-bold shrink-0">
              3
            </span>
            <span class="font-semibold text-sky-900 truncate">3. 智能纪要生成</span>
          </div>
        </div>

        <!-- 实时 AI 纪要转写进度卡片 -->
        <TranscribeProgressCard v-if="savedMeeting" :meeting-id="savedMeeting.id" />

        <!-- 折叠式归档文件详情（默认收纳，不抢占主视觉） -->
        <details class="pm-glass-tile pm-glass-static px-4 py-2.5 text-xs text-slate-600 group">
          <summary class="flex items-center justify-between cursor-pointer font-medium text-slate-600 select-none">
            <span class="inline-flex items-center gap-1.5">
              <FolderCheck class="w-3.5 h-3.5 text-teal-600" aria-hidden="true" />
              <span>查看归档文件详情</span>
            </span>
            <span class="text-[11px] text-slate-400 group-open:rotate-90 transition-transform">▸</span>
          </summary>
          <div class="mt-2.5 pt-2.5 border-t border-slate-200/70 grid grid-cols-1 sm:grid-cols-2 gap-2 font-mono text-[11px] text-slate-700">
            <div class="truncate" :title="savedMeeting?.videoPath || ''">视频：{{ savedMeeting?.videoPath || '-' }}</div>
            <div class="truncate" :title="savedMeeting?.audioPath || ''">音频：{{ savedMeeting?.audioPath || '-' }}</div>
          </div>
        </details>

        <!-- 三向分流操作按键 -->
        <div class="flex flex-wrap items-center justify-center gap-3 pt-1">
          <button
            type="button"
            class="pm-btn-gradient px-6 py-2.5 rounded-xl text-sm flex items-center gap-2 cursor-pointer"
            @click="router.push({ path: '/minutes', query: { meetingId: String(savedMeeting?.id || '') } })"
          >
            <FileText class="w-4 h-4" aria-hidden="true" />
            <span>前往查看 AI 纪要</span>
            <ArrowRight class="w-4 h-4" aria-hidden="true" />
          </button>

          <button
            type="button"
            class="px-5 py-2.5 rounded-xl text-sm font-semibold bg-white hover:bg-slate-50 border border-slate-200 text-slate-700 flex items-center gap-2 cursor-pointer"
            @click="router.push('/recordings')"
          >
            <Film class="w-4 h-4 text-sky-600" aria-hidden="true" />
            <span>在录像库中回放</span>
          </button>

          <button
            type="button"
            class="px-5 py-2.5 rounded-xl text-sm font-semibold bg-slate-100 hover:bg-slate-200/70 text-slate-700 cursor-pointer"
            @click="resetToNewMeeting"
          >
            发起下一场会议
          </button>
        </div>
      </section>
    </template>
  </div>
</template>
