<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  ArrowRight,
  CheckCircle2,
  Cpu,
  Crown,
  Database,
  FileSearch,
  Film,
  FolderCheck,
  RefreshCw,
  Search,
  Server,
  Video,
  XCircle
} from 'lucide-vue-next'
import { fetchSystemHealth, type SystemHealthInfo } from '@/api/system'
import { listMeetingsApi, type MeetingItem } from '@/api/meeting'
import { useAuthStore } from '@/stores/auth'

const router = useRouter()
const authStore = useAuthStore()

const loading = ref(false)
const health = ref<SystemHealthInfo | null>(null)
const recentMeetings = ref<MeetingItem[]>([])
const quickSearch = ref('')
const errorText = ref('')

const greetingName = computed(() => authStore.user?.memberName || '用户')
const archivedCount = computed(() => recentMeetings.value.filter((m) => m.hasVideo).length)
const parsedMinutesCount = computed(() => recentMeetings.value.filter((m) => m.transcribeStatus === 2).length)

async function loadDashboard() {
  loading.value = true
  errorText.value = ''
  try {
    const [healthData, meetingList] = await Promise.all([
      fetchSystemHealth(),
      listMeetingsApi().catch(() => [] as MeetingItem[])
    ])
    health.value = healthData
    recentMeetings.value = meetingList
  } catch (err: any) {
    const status = err?.response?.status
    if (status === 500 || !err?.response) {
      errorText.value = '暂未连接到后端服务（8080 端口），请先运行 backend/start-backend.ps1 启动后端后再点击刷新。'
    } else {
      errorText.value = err?.message || '无法连接后端服务，请检查后端运行状态'
    }
  } finally {
    loading.value = false
  }
}

function goQuickSearch() {
  const q = quickSearch.value.trim()
  router.push({ path: '/minutes', query: q ? { keyword: q } : {} })
}

onMounted(loadDashboard)
</script>

<template>
  <div class="max-w-6xl mx-auto space-y-6">
    <!-- 顶部欢迎、全局检索与快捷操作区（参考 light_02_dashboard.png） -->
    <section class="pm-glass-card pm-glass-static p-6 md:p-8 space-y-5">
      <div class="flex flex-col lg:flex-row lg:items-center lg:justify-between gap-5">
        <div class="space-y-2 max-w-2xl">
          <h1 class="text-2xl md:text-3xl font-bold tracking-tight text-slate-900">
            欢迎回来，{{ greetingName }}
          </h1>
          <p class="text-sm md:text-base text-slate-600 leading-relaxed">
            当前身份：
            <span class="font-semibold text-sky-700">{{
              authStore.isMember ? `尊享会员（剩余 ${authStore.user?.remainingDays} 天）` : '普通用户'
            }}</span>
            · 单次会议倒计时上限
            <span class="font-semibold text-slate-800 tabular-nums">
              {{ Math.round((authStore.user?.maxMeetingDurationSec ?? 180) / 60) }} 分钟
            </span>
            · 已归档 <strong class="text-slate-900 tabular-nums">{{ archivedCount }}</strong> 场视频，已解析
            <strong class="text-teal-700 tabular-nums">{{ parsedMinutesCount }}</strong> 份 AI 纪要。
          </p>
        </div>

        <div class="flex flex-wrap items-center gap-3 shrink-0">
          <button
            type="button"
            class="pm-btn-gradient px-5 py-2.5 rounded-xl text-sm flex items-center gap-2 cursor-pointer"
            @click="router.push('/meeting-room')"
          >
            <Video class="w-4 h-4" aria-hidden="true" />
            <span>一键进入会议室</span>
          </button>
          <button
            type="button"
            class="px-4 py-2.5 rounded-xl text-sm font-semibold bg-white/70 hover:bg-white border border-white/85 text-slate-800 flex items-center gap-2 transition-colors cursor-pointer"
            @click="router.push('/membership')"
          >
            <Crown class="w-4 h-4 text-sky-600" aria-hidden="true" />
            <span>会员中心</span>
          </button>
          <button
            type="button"
            class="px-3.5 py-2.5 rounded-xl text-sm font-semibold bg-white/60 hover:bg-white border border-white/85 text-slate-700 flex items-center gap-1.5 transition-colors cursor-pointer"
            :disabled="loading"
            @click="loadDashboard"
          >
            <RefreshCw class="w-4 h-4" :class="{ 'animate-spin': loading }" aria-hidden="true" />
            <span>刷新</span>
          </button>
        </div>
      </div>

      <!-- 快捷全文检索入口 -->
      <div class="flex flex-col sm:flex-row items-stretch sm:items-center gap-3 pt-1">
        <div class="flex-1 flex items-center gap-2.5 bg-white/75 border border-white rounded-2xl px-4 py-2 shadow-sm">
          <Search class="w-4 h-4 text-sky-600 shrink-0" aria-hidden="true" />
          <input
            v-model="quickSearch"
            type="text"
            class="flex-1 bg-transparent border-none outline-none text-sm text-slate-900 placeholder:text-slate-400"
            placeholder="快速搜索会议记录、Whisper 纪要关键字（按回车直达高亮结果）..."
            @keyup.enter="goQuickSearch"
          />
        </div>
        <button
          type="button"
          class="px-5 py-2.5 rounded-2xl text-sm font-semibold bg-sky-600 hover:bg-sky-700 text-white flex items-center justify-center gap-1.5 transition-colors cursor-pointer shrink-0"
          @click="goQuickSearch"
        >
          <FileSearch class="w-4 h-4" aria-hidden="true" />
          <span>搜索纪要</span>
        </button>
      </div>
    </section>

    <!-- 后端联通错误提示 -->
    <div
      v-if="errorText"
      role="alert"
      class="pm-glass-tile pm-glass-static p-4 !border-rose-200/80 !bg-rose-50/55 text-rose-800 text-sm flex items-center gap-2.5"
    >
      <XCircle class="w-5 h-5 shrink-0 text-rose-600" aria-hidden="true" />
      <span>{{ errorText }}</span>
    </div>

    <!-- 四大核心运行探针指标 -->
    <section class="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-5">
      <article class="group pm-glass-card p-5 space-y-3 cursor-default">
        <div class="flex items-center justify-between">
          <span class="text-sm font-medium text-slate-600">后端服务</span>
          <span class="w-8 h-8 rounded-xl bg-sky-100/60 flex items-center justify-center transition-transform duration-300 ease-out group-hover:scale-110">
            <Server class="w-4 h-4 text-sky-600" aria-hidden="true" />
          </span>
        </div>
        <div class="flex items-center gap-2">
          <CheckCircle2 v-if="health?.status === 'UP'" class="w-5 h-5 text-emerald-600" aria-hidden="true" />
          <XCircle v-else class="w-5 h-5 text-slate-400" aria-hidden="true" />
          <span class="text-xl font-bold tabular-nums">{{ health?.status || '待检测' }}</span>
        </div>
        <p class="text-xs text-slate-500 truncate">{{ health?.service || 'Spring Boot 3.3.5 + JDK 17' }}</p>
      </article>

      <article class="group pm-glass-card p-5 space-y-3 cursor-default">
        <div class="flex items-center justify-between">
          <span class="text-sm font-medium text-slate-600">MySQL 8.0 数据层</span>
          <span class="w-8 h-8 rounded-xl bg-teal-100/60 flex items-center justify-center transition-transform duration-300 ease-out group-hover:scale-110">
            <Database class="w-4 h-4 text-teal-600" aria-hidden="true" />
          </span>
        </div>
        <div class="flex items-center gap-2">
          <CheckCircle2 v-if="health?.databaseConnected" class="w-5 h-5 text-emerald-600" aria-hidden="true" />
          <XCircle v-else class="w-5 h-5 text-slate-400" aria-hidden="true" />
          <span class="text-xl font-bold">{{ health?.databaseConnected ? '已连通' : '未连通' }}</span>
        </div>
        <p class="text-xs text-slate-500 tabular-nums">
          pulse_meet · 已注册用户 {{ health?.registeredUsers ?? '-' }} 人
        </p>
      </article>

      <article class="group pm-glass-card p-5 space-y-3 cursor-default">
        <div class="flex items-center justify-between">
          <span class="text-sm font-medium text-slate-600">FFmpeg 转码引擎</span>
          <span class="w-8 h-8 rounded-xl bg-sky-100/60 flex items-center justify-center transition-transform duration-300 ease-out group-hover:scale-110">
            <Cpu class="w-4 h-4 text-sky-600" aria-hidden="true" />
          </span>
        </div>
        <div class="flex items-center gap-2">
          <CheckCircle2 v-if="health?.ffmpegAvailable" class="w-5 h-5 text-emerald-600" aria-hidden="true" />
          <XCircle v-else class="w-5 h-5 text-slate-400" aria-hidden="true" />
          <span class="text-xl font-bold">{{ health?.ffmpegAvailable ? '就绪' : '未就绪' }}</span>
        </div>
        <p class="text-xs text-slate-500 truncate" :title="health?.ffmpegVersion">
          {{ health?.ffmpegVersion || '等待后端探针响应' }}
        </p>
      </article>

      <article class="group pm-glass-card p-5 space-y-3 cursor-default">
        <div class="flex items-center justify-between">
          <span class="text-sm font-medium text-slate-600">归档目录 & Whisper</span>
          <span class="w-8 h-8 rounded-xl bg-teal-100/60 flex items-center justify-center transition-transform duration-300 ease-out group-hover:scale-110">
            <FolderCheck class="w-4 h-4 text-teal-600" aria-hidden="true" />
          </span>
        </div>
        <div class="flex items-center gap-2">
          <CheckCircle2 v-if="health?.storageReady" class="w-5 h-5 text-emerald-600" aria-hidden="true" />
          <XCircle v-else class="w-5 h-5 text-slate-400" aria-hidden="true" />
          <span class="text-xl font-bold uppercase">{{ health?.whisperMode || 'API' }}</span>
        </div>
        <p class="text-xs text-slate-500 truncate" :title="health?.storageRoot">
          {{ health?.storageRoot || 'D:/pulsemeet-storage' }}
        </p>
      </article>
    </section>

    <!-- 最近会议录制档案速览 -->
    <section v-if="recentMeetings.length > 0" class="pm-glass-card pm-glass-static p-6 space-y-4">
      <div class="flex items-center justify-between">
        <h2 class="text-lg font-semibold text-slate-900 flex items-center gap-2">
          <Film class="w-5 h-5 text-sky-600" aria-hidden="true" />
          <span>最近 FFmpeg 录制档案与纪要</span>
        </h2>
        <button
          type="button"
          class="text-sm font-medium text-sky-700 hover:text-sky-900 inline-flex items-center gap-1 cursor-pointer"
          @click="router.push('/recordings')"
        >
          <span>查看全部录制库</span>
          <ArrowRight class="w-4 h-4" aria-hidden="true" />
        </button>
      </div>

      <div class="grid grid-cols-1 md:grid-cols-3 gap-4">
        <article
          v-for="m in recentMeetings.slice(0, 3)"
          :key="m.id"
          class="pm-glass-tile p-4 space-y-2 cursor-pointer"
          @click="router.push({ path: '/minutes', query: { meetingId: String(m.id) } })"
        >
          <div class="flex items-center justify-between gap-2">
            <h3 class="text-sm font-bold text-slate-900 truncate">{{ m.title }}</h3>
            <span class="px-2 py-0.5 rounded-full text-[11px] font-semibold bg-sky-100/80 text-sky-800 shrink-0">
              {{ m.transcribeStatusLabel }}
            </span>
          </div>
          <div class="text-xs text-slate-500 tabular-nums">
            {{ m.startTime?.slice(0, 16) }} · 时长 {{ Math.floor((m.actualDurationSec || 0) / 60) }}分{{ (m.actualDurationSec || 0) % 60 }}秒
          </div>
          <div class="text-xs text-sky-700 font-medium pt-1">点击查看 AI 纪要与视频回放 →</div>
        </article>
      </div>
    </section>

    <!-- 五阶段实训交付全景 -->
    <section class="pm-glass-card pm-glass-static p-6 space-y-4">
      <div class="flex items-center justify-between">
        <h2 class="text-lg font-semibold text-slate-900">五阶段实训交付全景（全部达成）</h2>
        <a
          href="http://localhost:8080/doc.html"
          target="_blank"
          rel="noopener noreferrer"
          class="text-sm font-medium text-sky-700 hover:text-sky-900 underline underline-offset-4"
        >
          打开 Knife4j 接口文档
        </a>
      </div>

      <div class="grid grid-cols-1 md:grid-cols-5 gap-3 text-sm">
        <div class="pm-glass-tile p-3.5 !bg-emerald-100/40 !border-emerald-300/60">
          <div class="font-semibold text-emerald-900">阶段 1 · 基建与数据层</div>
          <div class="text-xs text-emerald-800 mt-1">Spring Boot 3 + MySQL 8</div>
        </div>
        <div class="pm-glass-tile p-3.5 !bg-emerald-100/40 !border-emerald-300/60 cursor-pointer" @click="router.push('/membership')">
          <div class="font-semibold text-emerald-900">阶段 2 · 用户与会员</div>
          <div class="text-xs text-emerald-800 mt-1">30/90/120天策略与模拟付</div>
        </div>
        <div class="pm-glass-tile p-3.5 !bg-emerald-100/40 !border-emerald-300/60 cursor-pointer" @click="router.push('/meeting-room')">
          <div class="font-semibold text-emerald-900">阶段 3 · 会议与 FFmpeg</div>
          <div class="text-xs text-emerald-800 mt-1">画中画录制、MP4/WAV</div>
        </div>
        <div class="pm-glass-tile p-3.5 !bg-emerald-100/40 !border-emerald-300/60 cursor-pointer" @click="router.push('/recordings')">
          <div class="font-semibold text-emerald-900">阶段 4 · Whisper & SSE</div>
          <div class="text-xs text-emerald-800 mt-1">双引擎转录与双重持久化</div>
        </div>
        <div class="pm-glass-tile p-3.5 !bg-emerald-100/40 !border-emerald-300/60 cursor-pointer" @click="router.push('/minutes')">
          <div class="font-semibold text-emerald-900">阶段 5 · 检索与回溯</div>
          <div class="text-xs text-emerald-800 mt-1">ngram 高亮与时间戳跳转</div>
        </div>
      </div>
    </section>
  </div>
</template>
