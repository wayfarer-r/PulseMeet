<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { DisconnectReason } from 'livekit-client'
import {
  Activity,
  ArrowLeft,
  Check,
  Copy,
  Hand,
  Lock,
  MessageSquare,
  Mic,
  MicOff,
  Monitor,
  PhoneOff,
  Send,
  ShieldCheck,
  Users,
  Video,
  VideoOff,
  Volume2
} from 'lucide-vue-next'
import { useAuthStore } from '@/stores/auth'
import {
  getPublicMeetingRoomInfoApi,
  joinPublicMeetingRoomApi,
  type MeetingRoomSession,
  type PublicMeetingRoomInfo
} from '@/api/meetingRoom'
import {
  LiveMeetingClient,
  type ChatMessageItem,
  type RemoteCameraTile,
  type RoomParticipantItem
} from '@/utils/liveMeetingClient'

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()

const stage = ref<'loading' | 'lobby' | 'in-meeting' | 'ended'>('loading')
const roomInfo = ref<PublicMeetingRoomInfo | null>(null)
const session = ref<MeetingRoomSession | null>(null)
const errorTitle = ref('会议连接已结束')
const errorSubtitle = ref('')

const joinForm = reactive({
  nickname: authStore.user?.memberName || '',
  password: '',
  enableMicOnJoin: false,
  enableCameraOnJoin: false
})
const joining = ref(false)
const quickSwitchCode = ref('')

const liveClient = ref<LiveMeetingClient | null>(null)
const participants = ref<RoomParticipantItem[]>([])
const chatMessages = ref<ChatMessageItem[]>([])
const chatDraft = ref('')

const rightPanelOpen = ref(true)
const activeSideTab = ref<'participants' | 'chat'>('participants')
const unreadChatCount = ref(0)

const micEnabled = ref(false)
const cameraEnabled = ref(false)
const canPublishMic = ref(true)
const canPublishCamera = ref(true)
const handRaised = ref(false)
const audioBlocked = ref(false)
const copiedLink = ref(false)

const mainVideoHostRef = ref<HTMLElement | null>(null)
const mainVideoEl = ref<HTMLVideoElement | null>(null)
const localCameraEl = ref<HTMLVideoElement | null>(null)
const remoteCameraTiles = ref<RemoteCameraTile[]>([])
const chatScrollRef = ref<HTMLDivElement | null>(null)

const rawCode = computed(() => String(route.params.code || '').replace(/\s+/g, '').trim())
const formattedCode = computed(() => {
  const code = session.value?.meetingCode || roomInfo.value?.meetingCode || rawCode.value
  return code.replace(/(\d{3})(?=\d)/g, '$1 ').trim()
})

const onlineCount = computed(() => participants.value.length)
const raisedHandCount = computed(() => participants.value.filter((p) => p.handRaised).length)
const hostParticipant = computed(() => participants.value.find((p) => p.isHost) || null)

function bindMainVideo(container: HTMLElement | null) {
  mainVideoHostRef.value = container
  if (!container) return
  if (!mainVideoEl.value) {
    container.innerHTML = ''
    return
  }
  if (mainVideoEl.value.parentElement !== container) {
    container.innerHTML = ''
    container.appendChild(mainVideoEl.value)
  }
  void mainVideoEl.value.play().catch(() => {})
}

watch([mainVideoEl, stage], async () => {
  await nextTick()
  bindMainVideo(mainVideoHostRef.value)
})

watch(
  () => chatMessages.value.length,
  async () => {
    await nextTick()
    if (chatScrollRef.value) {
      chatScrollRef.value.scrollTop = chatScrollRef.value.scrollHeight
    }
  }
)

function bindTileVideo(container: HTMLElement | null, el: HTMLVideoElement | null) {
  if (!container || !el) return
  if (el.parentElement !== container) {
    container.innerHTML = ''
    container.appendChild(el)
  }
  void el.play().catch(() => {})
}

async function copyTextSafe(text: string): Promise<boolean> {
  if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
    try {
      await navigator.clipboard.writeText(text)
      return true
    } catch {
      // fallback below
    }
  }
  try {
    const textarea = document.createElement('textarea')
    textarea.value = text
    textarea.style.position = 'fixed'
    textarea.style.opacity = '0'
    document.body.appendChild(textarea)
    textarea.select()
    const ok = document.execCommand('copy')
    document.body.removeChild(textarea)
    return ok
  } catch {
    return false
  }
}

async function handleCopyInvite() {
  const link = session.value?.inviteUrl || window.location.href
  const ok = await copyTextSafe(link)
  if (ok) {
    copiedLink.value = true
    ElMessage.success('参会链接已复制到剪贴板')
    setTimeout(() => {
      copiedLink.value = false
    }, 2200)
  } else {
    ElMessage.info(`请手动复制会议号：${formattedCode.value}`)
  }
}

async function loadRoomInfo() {
  if (!rawCode.value) {
    stage.value = 'ended'
    errorTitle.value = '无效的会议号'
    errorSubtitle.value = '链接中缺少有效的 9 位会议号，请核对后重新打开。'
    return
  }

  stage.value = 'loading'
  try {
    const info = await getPublicMeetingRoomInfoApi(rawCode.value)
    roomInfo.value = info
    if (info.status === 'ENDED') {
      stage.value = 'ended'
      errorTitle.value = '本场会议已结束'
      errorSubtitle.value = `《${info.title}》（主持人：${info.hostName}）已散会。`
      return
    }
    if (info.status === 'EXPIRED') {
      stage.value = 'ended'
      errorTitle.value = '会议链接已过期'
      errorSubtitle.value = `《${info.title}》已超过预定会议时长并自动关闭。`
      return
    }
    if (!joinForm.nickname && authStore.user?.memberName) {
      joinForm.nickname = authStore.user.memberName
    }
    stage.value = 'lobby'
  } catch (err: any) {
    stage.value = 'ended'
    errorTitle.value = '无法进入该会议'
    errorSubtitle.value = err?.message || '会议号不存在或当前服务器未响应。'
  }
}

async function handleJoinMeeting() {
  const nickname = joinForm.nickname.trim()
  if (!nickname) {
    ElMessage.warning('请输入您的参会昵称')
    return
  }
  if (roomInfo.value?.requiresPassword && !joinForm.password.trim()) {
    ElMessage.warning('该会议设置了入会密码，请先输入密码')
    return
  }

  joining.value = true
  try {
    const joined = await joinPublicMeetingRoomApi(rawCode.value, {
      nickname,
      password: joinForm.password.trim() || undefined
    })
    session.value = joined
    canPublishMic.value = joined.allowParticipantMic
    canPublishCamera.value = joined.allowParticipantCamera

    const client = new LiveMeetingClient({
      onParticipantsChanged: (list) => {
        participants.value = list
        const me = list.find((p) => p.isLocal)
        if (me) {
          micEnabled.value = me.micEnabled
          cameraEnabled.value = me.cameraEnabled
          handRaised.value = me.handRaised
        }
      },
      onMainVideoTrackChanged: (el) => {
        mainVideoEl.value = el
      },
      onRemoteCameraTrackAdded: (tile) => {
        remoteCameraTiles.value = [
          ...remoteCameraTiles.value.filter((t) => t.trackSid !== tile.trackSid),
          tile
        ]
      },
      onRemoteCameraTrackRemoved: (sid) => {
        remoteCameraTiles.value = remoteCameraTiles.value.filter((t) => t.trackSid !== sid)
      },
      onLocalCameraChanged: (el) => {
        localCameraEl.value = el
      },
      onChatMessage: (msg) => {
        chatMessages.value.push(msg)
        if (!rightPanelOpen.value || activeSideTab.value !== 'chat') {
          unreadChatCount.value += 1
        }
      },
      onPermissionsChanged: (micPerm, camPerm) => {
        canPublishMic.value = micPerm
        canPublishCamera.value = camPerm
      },
      onAudioPlaybackBlocked: (blocked) => {
        audioBlocked.value = blocked
      },
      onDisconnected: (reason) => {
        if (stage.value !== 'in-meeting') return
        stage.value = 'ended'
        if (reason === DisconnectReason.ROOM_DELETED) {
          errorTitle.value = '主持人已结束本场会议'
          errorSubtitle.value = '感谢参会，主持人正在保存本次会议录像与 AI 会议纪要。'
        } else if (reason === DisconnectReason.PARTICIPANT_REMOVED) {
          errorTitle.value = '您已被主持人移出会议室'
          errorSubtitle.value = '如有疑问请联系会议发起人重新邀请。'
        } else {
          errorTitle.value = '已离开在线会议'
          errorSubtitle.value = '网络连接已断开，若会议仍在进行可重新刷新链接加入。'
        }
        cleanupMediaRefs()
      }
    })

    await client.connect(joined.serverUrl, joined.token)
    liveClient.value = client
    stage.value = 'in-meeting'

    // 点击按钮的手势上下文内尝试解锁声音播放并开启用户勾选的设备
    await client.unlockAudioPlayback().catch(() => {})
    if (joinForm.enableMicOnJoin && joined.allowParticipantMic) {
      try {
        micEnabled.value = await client.setMicrophoneEnabled(true)
      } catch {
        ElMessage.warning('未能开启麦克风（可能是浏览器权限或非 HTTPS 限制），您仍可观看会议与聊天')
      }
    }
    if (joinForm.enableCameraOnJoin && joined.allowParticipantCamera) {
      try {
        cameraEnabled.value = await client.setCameraEnabled(true)
      } catch {
        ElMessage.warning('未能开启摄像头，已保持静音视频关闭状态入会')
      }
    }
  } catch (err: any) {
    ElMessage.error(err?.message || '加入会议失败，请检查网络或 LiveKit 服务状态')
  } finally {
    joining.value = false
  }
}

async function toggleMic() {
  if (!liveClient.value) return
  if (!canPublishMic.value && !micEnabled.value) {
    ElMessage.warning('主持人已开启全员禁麦，可先点击底部「举手」申请发言')
    return
  }
  try {
    micEnabled.value = await liveClient.value.setMicrophoneEnabled(!micEnabled.value)
  } catch {
    ElMessage.error('无法调用麦克风：请确认已授权浏览器权限（局域网跨设备开麦需启用 HTTPS 或浏览器例外）')
  }
}

async function toggleCamera() {
  if (!liveClient.value) return
  if (!canPublishCamera.value && !cameraEnabled.value) {
    ElMessage.warning('主持人暂未开放参会者摄像头权限')
    return
  }
  try {
    cameraEnabled.value = await liveClient.value.setCameraEnabled(!cameraEnabled.value)
  } catch {
    ElMessage.error('无法调用摄像头，请检查设备占用或浏览器安全上下文限制')
  }
}

async function toggleRaiseHand() {
  if (!liveClient.value) return
  const next = !handRaised.value
  await liveClient.value.setHandRaised(next)
  handRaised.value = next
  ElMessage.info(next ? '已举手示意，主持人将看到您的举手提示' : '已放下手')
}

function toggleSidePanel(tab: 'participants' | 'chat') {
  if (rightPanelOpen.value && activeSideTab.value === tab) {
    rightPanelOpen.value = false
    return
  }
  rightPanelOpen.value = true
  activeSideTab.value = tab
  if (tab === 'chat') {
    unreadChatCount.value = 0
  }
}

async function handleSendChat() {
  if (!liveClient.value || !chatDraft.value.trim()) return
  const sent = await liveClient.value.sendChat(chatDraft.value)
  if (sent) {
    chatMessages.value.push(sent)
    chatDraft.value = ''
  }
}

async function handleLeaveMeeting() {
  stage.value = 'ended'
  errorTitle.value = '您已离开会议'
  errorSubtitle.value = '若会议仍在进行中，随时可点击下方按钮重新回到会议室。'
  await liveClient.value?.disconnect()
  liveClient.value = null
  cleanupMediaRefs()
}

function cleanupMediaRefs() {
  mainVideoEl.value = null
  localCameraEl.value = null
  remoteCameraTiles.value = []
  session.value = null
}

function handleQuickJoinAnother() {
  const clean = quickSwitchCode.value.replace(/\s+/g, '').trim()
  if (!clean) {
    ElMessage.warning('请输入 9 位会议号')
    return
  }
  router.push(`/join/${clean}`)
}

function formatChatTime(ts: number): string {
  return new Date(ts).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
}

watch(
  () => route.params.code,
  async () => {
    await liveClient.value?.disconnect()
    liveClient.value = null
    cleanupMediaRefs()
    chatMessages.value = []
    participants.value = []
    await loadRoomInfo()
  }
)

onMounted(() => {
  void loadRoomInfo()
})

onBeforeUnmount(() => {
  void liveClient.value?.disconnect()
  cleanupMediaRefs()
})
</script>

<template>
  <!-- ==================== 加载状态 ==================== -->
  <div
    v-if="stage === 'loading'"
    class="min-h-screen w-full bg-[#0f131b] text-white flex flex-col items-center justify-center gap-4 p-6"
  >
    <div class="w-12 h-12 rounded-2xl bg-sky-500/20 border border-sky-400/30 flex items-center justify-center animate-pulse">
      <Activity class="w-6 h-6 text-sky-400" />
    </div>
    <p class="text-sm text-slate-300">正在连接 PulseMeet 会议室（会议号 {{ formattedCode }}）...</p>
  </div>

  <!-- ==================== 阶段 1：腾讯会议风入会候场大厅 ==================== -->
  <div
    v-else-if="stage === 'lobby'"
    class="min-h-screen w-full bg-[#f3f6fb] flex flex-col justify-between p-4 sm:p-8"
  >
    <header class="max-w-3xl w-full mx-auto flex items-center justify-between">
      <div class="flex items-center gap-2.5">
        <span
          class="w-9 h-9 rounded-xl flex items-center justify-center text-white shadow-sm"
          style="background: linear-gradient(135deg, #006eff 0%, #0ea5e9 100%)"
        >
          <Activity class="w-5 h-5" />
        </span>
        <div>
          <div class="font-bold text-slate-900 leading-none">PulseMeet 会议</div>
          <div class="text-[11px] text-slate-500 mt-0.5">免登录实时在线会议室</div>
        </div>
      </div>

      <button
        type="button"
        class="text-xs font-medium text-slate-500 hover:text-slate-900 flex items-center gap-1 cursor-pointer"
        @click="router.push(authStore.isAuthenticated ? '/dashboard' : '/auth')"
      >
        <ArrowLeft class="w-3.5 h-3.5" />
        <span>{{ authStore.isAuthenticated ? '返回工作台' : '账号登录' }}</span>
      </button>
    </header>

    <main class="max-w-md w-full mx-auto my-auto py-8">
      <div class="bg-white rounded-3xl border border-slate-200/90 shadow-xl p-6 sm:p-8 space-y-6">
        <!-- 会议号与加密状态胶囊 -->
        <div class="flex items-center justify-between gap-2">
          <span class="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-semibold bg-emerald-50 text-emerald-700 border border-emerald-200">
            <span class="w-2 h-2 rounded-full bg-emerald-500 animate-pulse" />
            会议进行中
          </span>
          <span class="inline-flex items-center gap-1 text-xs font-mono font-semibold text-slate-500 tabular-nums">
            <ShieldCheck class="w-4 h-4 text-emerald-600" />
            会议号 {{ formattedCode }}
          </span>
        </div>

        <div class="space-y-1">
          <h1 class="text-xl sm:text-2xl font-bold text-slate-900 leading-snug">
            {{ roomInfo?.title }}
          </h1>
          <p class="text-xs text-slate-500">
            主持人：<strong class="text-slate-700">{{ roomInfo?.hostName }}</strong> · 实时音视频与屏幕协作
          </p>
        </div>

        <div class="space-y-4">
          <div class="space-y-1.5">
            <label for="join-nickname" class="block text-xs font-semibold text-slate-700">您的名称（将在会议中显示）</label>
            <el-input
              id="join-nickname"
              v-model="joinForm.nickname"
              size="large"
              maxlength="24"
              placeholder="请输入您的姓名或昵称，如：李华"
              @keyup.enter="handleJoinMeeting"
            />
          </div>

          <div v-if="roomInfo?.requiresPassword" class="space-y-1.5">
            <label for="join-password" class="block text-xs font-semibold text-slate-700">入会密码</label>
            <el-input
              id="join-password"
              v-model="joinForm.password"
              type="password"
              show-password
              size="large"
              placeholder="请输入主持人设置的入会密码"
              @keyup.enter="handleJoinMeeting"
            >
              <template #prefix>
                <Lock class="w-4 h-4 text-slate-400" />
              </template>
            </el-input>
          </div>

          <!-- 腾讯会议同款：入会前音视频状态开关 -->
          <div class="rounded-2xl bg-slate-50 border border-slate-200/80 divide-y divide-slate-200/70">
            <div class="px-4 py-3 flex items-center justify-between">
              <div class="flex items-center gap-2.5 text-sm text-slate-700">
                <Mic class="w-4 h-4 text-sky-600" />
                <span>入会时开启麦克风</span>
              </div>
              <el-switch
                v-model="joinForm.enableMicOnJoin"
                :disabled="!roomInfo?.allowParticipantMic"
              />
            </div>
            <div class="px-4 py-3 flex items-center justify-between">
              <div class="flex items-center gap-2.5 text-sm text-slate-700">
                <Video class="w-4 h-4 text-sky-600" />
                <span>入会时开启摄像头</span>
              </div>
              <el-switch
                v-model="joinForm.enableCameraOnJoin"
                :disabled="!roomInfo?.allowParticipantCamera"
              />
            </div>
          </div>
        </div>

        <button
          type="button"
          class="w-full py-3.5 px-6 rounded-2xl text-sm font-bold text-white shadow-lg transition-all cursor-pointer disabled:opacity-60"
          style="background: linear-gradient(135deg, #006eff 0%, #0284c7 100%)"
          :disabled="joining"
          @click="handleJoinMeeting"
        >
          {{ joining ? '正在进入会议室...' : '加入会议' }}
        </button>

        <p class="text-[11px] text-center text-slate-400">
          提示：默认静音入会，进会后可在底部控制栏随时举手或开麦交流
        </p>
      </div>
    </main>

    <footer class="text-center text-xs text-slate-400 py-2">
      PulseMeet AI · 实时协作体验
    </footer>
  </div>

  <!-- ==================== 阶段 2：腾讯会议风沉浸式会中舞台 ==================== -->
  <div
    v-else-if="stage === 'in-meeting'"
    class="h-screen w-screen overflow-hidden bg-[#0e1218] text-slate-100 flex flex-col select-none"
  >
    <!-- 顶部信息栏 -->
    <header class="h-14 px-4 bg-[#171c26] border-b border-white/10 flex items-center justify-between gap-3 shrink-0">
      <div class="flex items-center gap-3 min-w-0">
        <span class="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-lg bg-emerald-500/15 text-emerald-300 text-xs font-medium border border-emerald-500/25 shrink-0">
          <ShieldCheck class="w-3.5 h-3.5" />
          安全会议中
        </span>
        <h1 class="text-sm sm:text-base font-semibold text-white truncate">
          {{ session?.title }}
        </h1>
        <button
          type="button"
          class="hidden sm:inline-flex items-center gap-1.5 px-2.5 py-1 rounded-lg bg-white/8 hover:bg-white/14 text-xs text-slate-300 font-mono cursor-pointer transition-colors shrink-0"
          title="点击复制参会链接"
          @click="handleCopyInvite"
        >
          <span>{{ formattedCode }}</span>
          <Check v-if="copiedLink" class="w-3.5 h-3.5 text-emerald-400" />
          <Copy v-else class="w-3.5 h-3.5 text-slate-400" />
        </button>
      </div>

      <div class="flex items-center gap-2.5 shrink-0">
        <button
          v-if="audioBlocked"
          type="button"
          class="px-3 py-1.5 rounded-lg bg-sky-600 hover:bg-sky-500 text-white text-xs font-semibold flex items-center gap-1.5 animate-pulse cursor-pointer"
          @click="liveClient?.unlockAudioPlayback()"
        >
          <Volume2 class="w-3.5 h-3.5" />
          <span>点击开启会议声音</span>
        </button>

        <span class="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-lg bg-white/8 text-xs text-slate-300">
          <Users class="w-3.5 h-3.5 text-sky-400" />
          <span class="tabular-nums">{{ onlineCount }} 人</span>
        </span>
      </div>
    </header>

    <!-- 中间主体区域：左侧主画布+视频横条 + 右侧可收起成员/聊天面板 -->
    <div class="flex-1 flex min-h-0 overflow-hidden">
      <div class="flex-1 flex flex-col min-w-0 p-3 gap-3">
        <!-- 主共享画面区 -->
        <div class="relative flex-1 rounded-2xl overflow-hidden bg-[#07090e] border border-white/10 flex items-center justify-center">
          <div :ref="(el) => bindMainVideo(el as HTMLElement | null)" class="w-full h-full flex items-center justify-center" v-show="Boolean(mainVideoEl)" />

          <!-- 未推视频时的腾讯会议式头像等待台 -->
          <div v-if="!mainVideoEl" class="flex flex-col items-center justify-center text-center gap-3 px-6">
            <div class="w-20 h-20 rounded-full bg-gradient-to-br from-sky-500 to-teal-500 flex items-center justify-center text-2xl font-bold text-white shadow-xl">
              {{ (session?.hostName || '主').slice(0, 1) }}
            </div>
            <div class="space-y-1">
              <div class="text-base font-semibold text-white">
                {{ session?.hostName }}（主持人）
              </div>
              <p class="text-xs text-slate-400">
                {{ hostParticipant?.micEnabled ? '正在语音讲解中 · 等待开启屏幕共享画面' : '等待主持人开启屏幕共享或语音' }}
              </p>
            </div>
          </div>

          <!-- 左上角主讲状态角标 -->
          <div class="absolute top-3 left-3 inline-flex items-center gap-1.5 px-2.5 py-1 rounded-lg bg-black/55 backdrop-blur-md text-[11px] text-slate-200 border border-white/10">
            <Monitor class="w-3.5 h-3.5 text-sky-400" />
            <span>{{ mainVideoEl ? `${session?.hostName} 的共享画面` : '音频会议模式' }}</span>
          </div>
        </div>

        <!-- 底部参会者摄像头小窗条（有成员开摄像头时自动显示） -->
        <div
          v-if="localCameraEl || remoteCameraTiles.length > 0"
          class="h-28 shrink-0 flex items-center gap-2.5 overflow-x-auto pb-0.5"
        >
          <!-- 本地摄像头自拍小窗 -->
          <div
            v-if="localCameraEl"
            class="relative w-44 h-full rounded-xl overflow-hidden bg-slate-900 border-2 shrink-0"
            :class="micEnabled ? 'border-emerald-500' : 'border-white/15'"
          >
            <div :ref="(el) => bindTileVideo(el as HTMLElement, localCameraEl)" class="w-full h-full" />
            <div class="absolute bottom-1.5 left-1.5 right-1.5 flex items-center justify-between px-2 py-0.5 rounded bg-black/60 text-[11px] text-white">
              <span class="truncate">{{ session?.displayName }} (我)</span>
              <Mic v-if="micEnabled" class="w-3 h-3 text-emerald-400 shrink-0" />
              <MicOff v-else class="w-3 h-3 text-rose-400 shrink-0" />
            </div>
          </div>

          <!-- 远端参会者摄像头小窗 -->
          <div
            v-for="tile in remoteCameraTiles"
            :key="tile.trackSid"
            class="relative w-44 h-full rounded-xl overflow-hidden bg-slate-900 border border-white/15 shrink-0"
          >
            <div :ref="(el) => bindTileVideo(el as HTMLElement, tile.element)" class="w-full h-full" />
            <div class="absolute bottom-1.5 left-1.5 right-1.5 flex items-center justify-between px-2 py-0.5 rounded bg-black/60 text-[11px] text-white">
              <span class="truncate">{{ tile.name }}</span>
            </div>
          </div>
        </div>
      </div>

      <!-- 右侧可收起「成员 / 聊天」抽屉（腾讯会议深灰面板） -->
      <aside
        v-if="rightPanelOpen"
        class="w-80 bg-[#171c26] border-l border-white/10 flex flex-col shrink-0"
      >
        <div class="grid grid-cols-2 p-1.5 m-2.5 rounded-xl bg-[#0e1218] border border-white/5 text-xs font-semibold">
          <button
            type="button"
            class="py-2 rounded-lg transition-colors cursor-pointer flex items-center justify-center gap-1.5"
            :class="activeSideTab === 'participants' ? 'bg-[#262e3d] text-white' : 'text-slate-400 hover:text-slate-200'"
            @click="activeSideTab = 'participants'"
          >
            <span>参会成员 ({{ onlineCount }})</span>
          </button>
          <button
            type="button"
            class="py-2 rounded-lg transition-colors cursor-pointer flex items-center justify-center gap-1.5"
            :class="activeSideTab === 'chat' ? 'bg-[#262e3d] text-white' : 'text-slate-400 hover:text-slate-200'"
            @click="activeSideTab = 'chat'; unreadChatCount = 0"
          >
            <span>聊天</span>
            <span
              v-if="unreadChatCount > 0"
              class="px-1.5 py-0.2 rounded-full text-[10px] bg-rose-500 text-white"
            >
              {{ unreadChatCount }}
            </span>
          </button>
        </div>

        <!-- 成员列表 -->
        <div v-if="activeSideTab === 'participants'" class="flex-1 overflow-y-auto px-3 pb-3 space-y-1.5">
          <div
            v-for="p in participants"
            :key="p.identity"
            class="px-3 py-2.5 rounded-xl bg-white/5 border transition-colors flex items-center justify-between gap-2"
            :class="p.isSpeaking ? 'border-emerald-500/60 bg-emerald-500/10' : 'border-transparent'"
          >
            <div class="flex items-center gap-2.5 min-w-0">
              <div
                class="w-8 h-8 rounded-full flex items-center justify-center text-xs font-bold text-white shrink-0"
                :class="p.isHost ? 'bg-sky-600' : 'bg-slate-600'"
              >
                {{ p.name.slice(0, 1) }}
              </div>
              <div class="min-w-0">
                <div class="flex items-center gap-1.5">
                  <span class="text-xs font-semibold text-white truncate">{{ p.name }}</span>
                  <span v-if="p.isLocal" class="text-[10px] text-slate-400">(我)</span>
                  <span
                    v-if="p.isHost"
                    class="px-1.5 py-0.2 rounded text-[10px] bg-sky-500/20 text-sky-300 border border-sky-400/25 shrink-0"
                  >
                    主持人
                  </span>
                </div>
                <div v-if="p.isSpeaking" class="text-[10px] text-emerald-400 mt-0.5">正在发言...</div>
              </div>
            </div>

            <div class="flex items-center gap-2 shrink-0">
              <Hand v-if="p.handRaised" class="w-4 h-4 text-amber-400 animate-bounce" title="正在举手" />
              <Mic v-if="p.micEnabled" class="w-4 h-4 text-emerald-400" />
              <MicOff v-else class="w-4 h-4 text-slate-500" />
            </div>
          </div>
        </div>

        <!-- 实时文字聊天（纯文本防 XSS） -->
        <div v-else class="flex-1 flex flex-col min-h-0">
          <div ref="chatScrollRef" class="flex-1 overflow-y-auto px-3 py-2 space-y-3">
            <div v-if="chatMessages.length === 0" class="text-center text-xs text-slate-500 py-10">
              暂无消息，发送第一条文字与大家互动吧
            </div>

            <div
              v-for="msg in chatMessages"
              :key="msg.id"
              class="flex flex-col gap-1"
              :class="msg.senderIdentity === session?.identity ? 'items-end' : 'items-start'"
            >
              <div class="flex items-center gap-1.5 text-[11px] text-slate-400">
                <span>{{ msg.senderName }}</span>
                <span v-if="msg.isHost" class="px-1 rounded bg-sky-500/20 text-sky-300 text-[10px]">主持人</span>
                <span>{{ formatChatTime(msg.timestamp) }}</span>
              </div>
              <div
                class="max-w-[85%] px-3 py-2 rounded-2xl text-xs leading-relaxed break-words whitespace-pre-wrap"
                :class="
                  msg.senderIdentity === session?.identity
                    ? 'bg-sky-600 text-white rounded-tr-sm'
                    : 'bg-[#262e3d] text-slate-100 rounded-tl-sm'
                "
              >
                {{ msg.text }}
              </div>
            </div>
          </div>

          <div class="p-3 border-t border-white/10 flex items-center gap-2">
            <input
              v-model="chatDraft"
              type="text"
              maxlength="500"
              placeholder="输入消息，按 Enter 发送..."
              class="flex-1 bg-[#0e1218] border border-white/15 rounded-xl px-3 py-2 text-xs text-white placeholder:text-slate-500 focus:border-sky-500 outline-none"
              @keyup.enter="handleSendChat"
            />
            <button
              type="button"
              class="w-9 h-9 rounded-xl bg-sky-600 hover:bg-sky-500 text-white flex items-center justify-center cursor-pointer shrink-0 disabled:opacity-50"
              :disabled="!chatDraft.trim()"
              @click="handleSendChat"
            >
              <Send class="w-4 h-4" />
            </button>
          </div>
        </div>
      </aside>
    </div>

    <!-- 底部腾讯会议风格控制坞（图标上方 + 中文短标签下方） -->
    <footer class="h-[72px] px-4 bg-[#171c26] border-t border-white/10 flex items-center justify-between gap-2 shrink-0">
      <div class="hidden md:flex items-center gap-2 text-xs text-slate-400">
        <span>已以</span>
        <strong class="text-slate-200">{{ session?.displayName }}</strong>
        <span>身份参会</span>
      </div>

      <div class="flex items-center justify-center gap-1 sm:gap-2 mx-auto md:mx-0">
        <button
          type="button"
          class="px-3 py-1.5 rounded-xl hover:bg-white/10 flex flex-col items-center gap-1 cursor-pointer transition-colors min-w-[60px]"
          :class="!canPublishMic ? 'opacity-50' : ''"
          @click="toggleMic"
        >
          <Mic v-if="micEnabled" class="w-5 h-5 text-emerald-400" />
          <MicOff v-else class="w-5 h-5 text-rose-400" />
          <span class="text-[11px] text-slate-200">{{ micEnabled ? '静音' : '解除静音' }}</span>
        </button>

        <button
          type="button"
          class="px-3 py-1.5 rounded-xl hover:bg-white/10 flex flex-col items-center gap-1 cursor-pointer transition-colors min-w-[60px]"
          :class="!canPublishCamera ? 'opacity-50' : ''"
          @click="toggleCamera"
        >
          <Video v-if="cameraEnabled" class="w-5 h-5 text-sky-400" />
          <VideoOff v-else class="w-5 h-5 text-slate-300" />
          <span class="text-[11px] text-slate-200">{{ cameraEnabled ? '关闭视频' : '开启视频' }}</span>
        </button>

        <button
          type="button"
          class="px-3 py-1.5 rounded-xl hover:bg-white/10 flex flex-col items-center gap-1 cursor-pointer transition-colors min-w-[60px]"
          :class="handRaised ? 'bg-amber-500/20 text-amber-300' : ''"
          @click="toggleRaiseHand"
        >
          <Hand class="w-5 h-5" :class="handRaised ? 'text-amber-400' : 'text-slate-300'" />
          <span class="text-[11px]" :class="handRaised ? 'text-amber-300 font-semibold' : 'text-slate-200'">
            {{ handRaised ? '放下手' : '举手' }}
          </span>
        </button>

        <button
          type="button"
          class="relative px-3 py-1.5 rounded-xl hover:bg-white/10 flex flex-col items-center gap-1 cursor-pointer transition-colors min-w-[60px]"
          :class="rightPanelOpen && activeSideTab === 'participants' ? 'bg-white/12' : ''"
          @click="toggleSidePanel('participants')"
        >
          <Users class="w-5 h-5 text-slate-200" />
          <span class="text-[11px] text-slate-200">成员({{ onlineCount }})</span>
          <span
            v-if="raisedHandCount > 0"
            class="absolute top-1 right-2 w-2 h-2 rounded-full bg-amber-400"
          />
        </button>

        <button
          type="button"
          class="relative px-3 py-1.5 rounded-xl hover:bg-white/10 flex flex-col items-center gap-1 cursor-pointer transition-colors min-w-[60px]"
          :class="rightPanelOpen && activeSideTab === 'chat' ? 'bg-white/12' : ''"
          @click="toggleSidePanel('chat')"
        >
          <MessageSquare class="w-5 h-5 text-slate-200" />
          <span class="text-[11px] text-slate-200">聊天</span>
          <span
            v-if="unreadChatCount > 0"
            class="absolute top-1 right-2 px-1 rounded-full text-[10px] bg-rose-500 text-white"
          >
            {{ unreadChatCount }}
          </span>
        </button>

        <button
          type="button"
          class="hidden sm:flex px-3 py-1.5 rounded-xl hover:bg-white/10 flex-col items-center gap-1 cursor-pointer transition-colors min-w-[60px]"
          @click="handleCopyInvite"
        >
          <Copy class="w-5 h-5 text-slate-200" />
          <span class="text-[11px] text-slate-200">邀请</span>
        </button>
      </div>

      <button
        type="button"
        class="px-4 py-2 rounded-xl bg-rose-600 hover:bg-rose-500 text-white text-xs sm:text-sm font-semibold flex items-center gap-1.5 cursor-pointer transition-colors shrink-0"
        @click="handleLeaveMeeting"
      >
        <PhoneOff class="w-4 h-4" />
        <span>离开会议</span>
      </button>
    </footer>
  </div>

  <!-- ==================== 阶段 3：散会 / 结束状态 ==================== -->
  <div
    v-else
    class="min-h-screen w-full bg-[#f3f6fb] flex items-center justify-center p-4"
  >
    <div class="max-w-md w-full bg-white rounded-3xl border border-slate-200/90 shadow-xl p-8 text-center space-y-6">
      <div class="w-14 h-14 rounded-2xl bg-slate-100 text-slate-700 flex items-center justify-center mx-auto">
        <PhoneOff class="w-7 h-7" />
      </div>

      <div class="space-y-2">
        <h1 class="text-xl font-bold text-slate-900">{{ errorTitle }}</h1>
        <p class="text-sm text-slate-500 leading-relaxed">{{ errorSubtitle }}</p>
      </div>

      <div class="pt-2 border-t border-slate-100 space-y-3">
        <div class="flex items-center gap-2">
          <el-input
            v-model="quickSwitchCode"
            placeholder="输入其他 9 位会议号加入"
            maxlength="16"
            @keyup.enter="handleQuickJoinAnother"
          />
          <button
            type="button"
            class="px-4 py-2 rounded-xl bg-sky-600 hover:bg-sky-700 text-white text-xs font-semibold cursor-pointer shrink-0"
            @click="handleQuickJoinAnother"
          >
            加入
          </button>
        </div>

        <div class="flex items-center justify-center gap-3 pt-1">
          <button
            type="button"
            class="px-4 py-2 rounded-xl bg-slate-100 hover:bg-slate-200 text-slate-700 text-xs font-semibold cursor-pointer"
            @click="loadRoomInfo"
          >
            重新检测当前会议
          </button>
          <button
            type="button"
            class="px-4 py-2 rounded-xl border border-slate-200 hover:bg-slate-50 text-slate-700 text-xs font-semibold cursor-pointer"
            @click="router.push(authStore.isAuthenticated ? '/dashboard' : '/auth')"
          >
            {{ authStore.isAuthenticated ? '返回工作台' : '登录 PulseMeet' }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
