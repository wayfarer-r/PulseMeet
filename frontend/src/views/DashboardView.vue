<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  ArrowRight,
  Clock,
  Crown,
  FileText,
  Film,
  LogIn,
  Play,
  RefreshCw,
  Search,
  Sparkles,
  Video,
  XCircle
} from 'lucide-vue-next'
import { fetchSystemHealth } from '@/api/system'
import { listMeetingsApi, type MeetingItem } from '@/api/meeting'
import { useAuthStore } from '@/stores/auth'

const router = useRouter()
const authStore = useAuthStore()

const loading = ref(false)
const recentMeetings = ref<MeetingItem[]>([])
const quickSearch = ref('')
const errorText = ref('')
const joinDialogVisible = ref(false)
const joinMeetingCode = ref('')

const greetingName = computed(() => authStore.user?.memberName || '用户')
const archivedCount = computed(() => recentMeetings.value.filter((m) => m.hasVideo).length)
const parsedMinutesCount = computed(() => recentMeetings.value.filter((m) => m.transcribeStatus === 2).length)
const maxDurationMin = computed(() => Math.round((authStore.user?.maxMeetingDurationSec ?? 180) / 60))

function formatDurationBadge(sec?: number | null): string {
  const safe = Math.max(0, Math.floor(sec ?? 0))
  const m = Math.floor(safe / 60)
  const s = safe % 60
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
}

function statusPillClass(status?: number | null): string {
  if (status === 2) return 'bg-emerald-500/90 text-white'
  if (status === 1) return 'bg-sky-500/90 text-white'
  if (status === 3) return 'bg-rose-500/90 text-white'
  return 'bg-slate-700/85 text-slate-100'
}

async function loadDashboard() {
  loading.value = true
  errorText.value = ''
  try {
    const [, meetingList] = await Promise.all([
      fetchSystemHealth(),
      listMeetingsApi().catch(() => [] as MeetingItem[])
    ])
    recentMeetings.value = meetingList
  } catch (err: any) {
    const status = err?.response?.status
    if (status === 500 || !err?.response) {
      errorText.value = '暂未连接到后端服务（8080 端口），请启动后端服务后点击刷新。'
    } else {
      errorText.value = err?.message || '服务连接异常，请稍后刷新重试'
    }
  } finally {
    loading.value = false
  }
}

function goQuickSearch() {
  const q = quickSearch.value.trim()
  router.push({ path: '/minutes', query: q ? { keyword: q } : {} })
}

function handleJoinByCode() {
  const clean = joinMeetingCode.value.replace(/\s+/g, '').trim()
  if (!clean) {
    ElMessage.warning('请输入 9 位会议号')
    return
  }
  joinDialogVisible.value = false
  router.push(`/join/${clean}`)
}

onMounted(loadDashboard)
</script>

<template>
  <div class="max-w-6xl mx-auto space-y-6">
    <!-- 异常连接提示条 -->
    <div
      v-if="errorText"
      role="alert"
      class="pm-glass-tile pm-glass-static px-4 py-3 !border-rose-200 !bg-rose-50/90 text-rose-800 text-sm flex items-center justify-between gap-3"
    >
      <div class="flex items-center gap-2.5">
        <XCircle class="w-4 h-4 shrink-0 text-rose-600" aria-hidden="true" />
        <span>{{ errorText }}</span>
      </div>
      <button
        type="button"
        class="px-3 py-1 rounded-lg text-xs font-semibold bg-white text-rose-700 border border-rose-200 hover:bg-rose-50 cursor-pointer shrink-0"
        @click="loadDashboard"
      >
        重试
      </button>
    </div>

    <!-- 首屏双栏：左欢迎行动主卡 + 右 2x2 Bento 核心指标卡（对应图 01） -->
    <section class="grid grid-cols-1 lg:grid-cols-12 gap-5 items-stretch">
      <!-- 左侧欢迎与快捷检索行动主卡 -->
      <div class="lg:col-span-7 pm-glass-card pm-glass-static p-6 md:p-7 flex flex-col justify-between gap-6">
        <div class="space-y-4">
          <div class="flex items-center justify-between gap-3">
            <span
              class="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-semibold border"
              :class="
                authStore.isMember
                  ? 'bg-sky-50 text-sky-700 border-sky-200/80'
                  : 'bg-slate-100 text-slate-600 border-slate-200/80'
              "
            >
              <Crown class="w-3.5 h-3.5" :class="authStore.isMember ? 'text-sky-600' : 'text-slate-500'" aria-hidden="true" />
              <span>
                {{
                  authStore.isMember
                    ? `尊享会员 · 剩余 ${authStore.user?.remainingDays ?? 0} 天`
                    : '普通用户 · 基础配额'
                }}
              </span>
            </span>

            <button
              type="button"
              class="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl text-xs font-medium text-slate-500 hover:text-slate-800 hover:bg-slate-100/80 transition-colors cursor-pointer"
              :disabled="loading"
              @click="loadDashboard"
            >
              <RefreshCw class="w-3.5 h-3.5" :class="{ 'animate-spin': loading }" aria-hidden="true" />
              <span>刷新数据</span>
            </button>
          </div>

          <div class="space-y-1.5">
            <h1 class="text-2xl md:text-[28px] font-bold tracking-tight text-slate-900">
              欢迎回来，{{ greetingName }}
            </h1>
            <p class="text-sm text-slate-500 leading-relaxed">
              一键开启屏幕与音视频同步录制，自动沉淀可检索、可定位回溯的结构化会议纪要。
            </p>
          </div>

          <!-- 快捷纪要全文检索栏 -->
          <div class="flex flex-col sm:flex-row items-stretch sm:items-center gap-2.5 pt-1">
            <div class="flex-1 flex items-center gap-2.5 pm-input-shell rounded-xl px-3.5 py-2.5">
              <Search class="w-4 h-4 text-sky-600 shrink-0" aria-hidden="true" />
              <input
                v-model="quickSearch"
                type="text"
                class="flex-1 bg-transparent border-none outline-none text-sm text-slate-900 placeholder:text-slate-400"
                placeholder="输入关键字快速检索会议标题或纪要内容..."
                @keyup.enter="goQuickSearch"
              />
            </div>
            <button
              type="button"
              class="px-4 py-2.5 rounded-xl text-sm font-semibold bg-slate-900 hover:bg-slate-800 text-white flex items-center justify-center gap-1.5 transition-colors cursor-pointer shrink-0"
              @click="goQuickSearch"
            >
              <Search class="w-3.5 h-3.5" aria-hidden="true" />
              <span>检索纪要</span>
            </button>
          </div>
        </div>

        <!-- 主次快捷操作区 -->
        <div class="flex flex-wrap items-center gap-3 pt-2 border-t border-slate-100">
          <button
            type="button"
            class="pm-btn-gradient px-5 py-2.5 rounded-xl text-sm flex items-center gap-2 cursor-pointer"
            @click="router.push('/meeting-room')"
          >
            <Video class="w-4 h-4" aria-hidden="true" />
            <span>立即开启会议</span>
          </button>

          <button
            type="button"
            class="px-4 py-2.5 rounded-xl text-sm font-semibold bg-sky-50 hover:bg-sky-100 border border-sky-200 text-sky-700 flex items-center gap-2 transition-colors cursor-pointer"
            @click="joinDialogVisible = true"
          >
            <LogIn class="w-4 h-4 text-sky-600" aria-hidden="true" />
            <span>加入他人会议</span>
          </button>

          <button
            type="button"
            class="px-4 py-2.5 rounded-xl text-sm font-semibold bg-white hover:bg-slate-50 border border-slate-200 text-slate-700 flex items-center gap-2 transition-colors cursor-pointer"
            @click="router.push('/recordings')"
          >
            <Film class="w-4 h-4 text-sky-600" aria-hidden="true" />
            <span>管理会议录像</span>
          </button>

          <button
            type="button"
            class="px-4 py-2.5 rounded-xl text-sm font-semibold bg-white hover:bg-slate-50 border border-slate-200 text-slate-700 flex items-center gap-2 transition-colors cursor-pointer"
            @click="router.push('/membership')"
          >
            <Crown class="w-4 h-4 text-teal-600" aria-hidden="true" />
            <span>会员与权益</span>
          </button>
        </div>
      </div>

      <!-- 输入会议号加入他人会议弹窗 -->
      <div
        v-if="joinDialogVisible"
        class="fixed inset-0 z-50 bg-slate-950/50 backdrop-blur-xs flex items-center justify-center p-4"
        @click.self="joinDialogVisible = false"
      >
        <div class="w-full max-w-sm rounded-2xl bg-white border border-slate-200 shadow-2xl p-6 space-y-4">
          <div class="flex items-center justify-between">
            <h3 class="text-base font-bold text-slate-900">输入会议号加入会议</h3>
            <button
              type="button"
              class="text-xs text-slate-400 hover:text-slate-700 cursor-pointer"
              @click="joinDialogVisible = false"
            >
              关闭
            </button>
          </div>
          <input
            v-model="joinMeetingCode"
            type="text"
            maxlength="16"
            placeholder="请输入 9 位数字会议号，如 839201475"
            class="w-full text-sm font-mono rounded-xl border border-slate-200 px-3.5 py-2.5 outline-none focus:border-sky-500"
            @keyup.enter="handleJoinByCode"
          />
          <button
            type="button"
            class="w-full pm-btn-gradient py-2.5 rounded-xl text-sm cursor-pointer"
            @click="handleJoinByCode"
          >
            进入会议室
          </button>
        </div>
      </div>

      <!-- 右侧 2x2 Bento 业务指标网格 -->
      <div class="lg:col-span-5 grid grid-cols-2 gap-4">
        <div class="pm-glass-card p-5 flex flex-col justify-between gap-3">
          <div class="flex items-center justify-between">
            <span class="text-xs font-semibold text-slate-500">单场时长上限</span>
            <span class="w-8 h-8 rounded-xl bg-sky-50 text-sky-600 flex items-center justify-center">
              <Clock class="w-4 h-4" aria-hidden="true" />
            </span>
          </div>
          <div>
            <div class="text-2xl font-bold text-slate-900 tabular-nums">
              {{ maxDurationMin }} <span class="text-sm font-medium text-slate-500">分钟</span>
            </div>
            <p class="text-xs text-slate-500 mt-1">
              {{ authStore.isMember ? '尊享长时会议配额' : '升级会员解锁 60 分钟' }}
            </p>
          </div>
        </div>

        <div
          class="pm-glass-card p-5 flex flex-col justify-between gap-3 cursor-pointer"
          @click="router.push('/recordings')"
        >
          <div class="flex items-center justify-between">
            <span class="text-xs font-semibold text-slate-500">已归档录像</span>
            <span class="w-8 h-8 rounded-xl bg-indigo-50 text-indigo-600 flex items-center justify-center">
              <Film class="w-4 h-4" aria-hidden="true" />
            </span>
          </div>
          <div>
            <div class="text-2xl font-bold text-slate-900 tabular-nums">
              {{ archivedCount }} <span class="text-sm font-medium text-slate-500">场</span>
            </div>
            <p class="text-xs text-slate-500 mt-1">支持高清倍速回放与下载</p>
          </div>
        </div>

        <div
          class="pm-glass-card p-5 flex flex-col justify-between gap-3 cursor-pointer"
          @click="router.push('/minutes')"
        >
          <div class="flex items-center justify-between">
            <span class="text-xs font-semibold text-slate-500">AI 已生成纪要</span>
            <span class="w-8 h-8 rounded-xl bg-teal-50 text-teal-600 flex items-center justify-center">
              <Sparkles class="w-4 h-4" aria-hidden="true" />
            </span>
          </div>
          <div>
            <div class="text-2xl font-bold text-slate-900 tabular-nums">
              {{ parsedMinutesCount }} <span class="text-sm font-medium text-slate-500">份</span>
            </div>
            <p class="text-xs text-slate-500 mt-1">结构化摘要与时间戳定位</p>
          </div>
        </div>

        <div
          class="pm-glass-card p-5 flex flex-col justify-between gap-3 cursor-pointer"
          @click="router.push('/membership')"
        >
          <div class="flex items-center justify-between">
            <span class="text-xs font-semibold text-slate-500">会员剩余有效期</span>
            <span class="w-8 h-8 rounded-xl bg-amber-50 text-amber-600 flex items-center justify-center">
              <Crown class="w-4 h-4" aria-hidden="true" />
            </span>
          </div>
          <div>
            <div class="text-2xl font-bold text-slate-900 tabular-nums">
              <template v-if="authStore.isMember">
                {{ authStore.user?.remainingDays ?? 0 }} <span class="text-sm font-medium text-slate-500">天</span>
              </template>
              <span v-else class="text-lg">基础版</span>
            </div>
            <p class="text-xs text-sky-700 font-medium mt-1">
              {{ authStore.isMember ? '查看订阅详情 →' : '立即升级会员权益 →' }}
            </p>
          </div>
        </div>
      </div>
    </section>

    <!-- 最近会议归档与纪要三列预览网格 -->
    <section class="pm-glass-card pm-glass-static p-6 space-y-5">
      <div class="flex items-center justify-between gap-3">
        <div>
          <h2 class="text-base md:text-lg font-bold text-slate-900">最近会议记录</h2>
          <p class="text-xs text-slate-500 mt-0.5">点击卡片直接查阅智能纪要，或跳转录像库在线回放</p>
        </div>

        <button
          type="button"
          class="text-xs sm:text-sm font-semibold text-sky-700 hover:text-sky-900 inline-flex items-center gap-1 cursor-pointer"
          @click="router.push('/recordings')"
        >
          <span>查看全部录像</span>
          <ArrowRight class="w-4 h-4" aria-hidden="true" />
        </button>
      </div>

      <!-- 空状态 -->
      <div
        v-if="!loading && recentMeetings.length === 0"
        class="pm-glass-tile pm-glass-static py-12 px-4 text-center space-y-3"
      >
        <div class="w-12 h-12 rounded-2xl bg-sky-50 text-sky-600 flex items-center justify-center mx-auto">
          <Video class="w-6 h-6" aria-hidden="true" />
        </div>
        <div class="text-sm font-semibold text-slate-800">暂无会议录制记录</div>
        <p class="text-xs text-slate-500 max-w-md mx-auto">
          发起第一场会议录制后，系统将自动完成高清视频归档并提取结构化会议纪要。
        </p>
        <button
          type="button"
          class="pm-btn-gradient px-5 py-2 rounded-xl text-xs sm:text-sm inline-flex items-center gap-1.5 cursor-pointer"
          @click="router.push('/meeting-room')"
        >
          <Play class="w-3.5 h-3.5 fill-current" aria-hidden="true" />
          <span>发起第一场会议</span>
        </button>
      </div>

      <!-- 3 列缩略图卡片 -->
      <div v-else class="grid grid-cols-1 md:grid-cols-3 gap-4">
        <article
          v-for="m in recentMeetings.slice(0, 3)"
          :key="m.id"
          class="group pm-glass-tile !p-0 flex flex-col overflow-hidden cursor-pointer"
          @click="router.push({ path: '/minutes', query: { meetingId: String(m.id) } })"
        >
          <!-- 16:9 视频封面视觉头部 -->
          <div
            class="relative aspect-video w-full flex items-center justify-center overflow-hidden"
            style="background: linear-gradient(135deg, #0f172a 0%, #1e293b 55%, #0c4a6e 100%)"
          >
            <div
              class="w-11 h-11 rounded-full bg-white/15 backdrop-blur-md border border-white/25 text-white flex items-center justify-center transition-transform duration-200 group-hover:scale-110"
            >
              <Play class="w-4 h-4 fill-current ml-0.5" aria-hidden="true" />
            </div>

            <span
              class="absolute top-3 left-3 px-2.5 py-0.5 rounded-full text-[11px] font-semibold backdrop-blur-md"
              :class="statusPillClass(m.transcribeStatus)"
            >
              {{ m.transcribeStatusLabel || '待处理' }}
            </span>

            <span
              class="absolute bottom-2.5 right-2.5 px-2 py-0.5 rounded-md text-[11px] font-mono font-semibold bg-slate-950/75 text-white tabular-nums"
            >
              {{ formatDurationBadge(m.actualDurationSec) }}
            </span>
          </div>

          <!-- 卡片信息与双动作栏 -->
          <div class="p-4 flex-1 flex flex-col justify-between gap-3 bg-white/80">
            <div>
              <h3 class="text-sm font-bold text-slate-900 truncate group-hover:text-sky-700 transition-colors">
                {{ m.title }}
              </h3>
              <div class="text-xs text-slate-500 mt-1 tabular-nums">
                {{ m.startTime?.slice(0, 16) || '-' }}
              </div>
            </div>

            <div class="pt-2.5 border-t border-slate-100 flex items-center justify-between text-xs font-semibold">
              <button
                type="button"
                class="inline-flex items-center gap-1 text-slate-600 hover:text-sky-700 cursor-pointer"
                @click.stop="router.push('/recordings')"
              >
                <Film class="w-3.5 h-3.5" aria-hidden="true" />
                <span>回放视频</span>
              </button>

              <span class="inline-flex items-center gap-1 text-sky-700 group-hover:translate-x-0.5 transition-transform">
                <FileText class="w-3.5 h-3.5" aria-hidden="true" />
                <span>查看纪要 →</span>
              </span>
            </div>
          </div>
        </article>
      </div>
    </section>
  </div>
</template>
