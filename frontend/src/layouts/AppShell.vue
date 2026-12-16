<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Activity,
  Crown,
  FileText,
  Film,
  LayoutDashboard,
  LogOut,
  Plus,
  Search,
  Video
} from 'lucide-vue-next'
import { useAuthStore } from '@/stores/auth'
import { fetchSystemHealth, type SystemHealthInfo } from '@/api/system'

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()

const globalSearch = ref('')
const healthInfo = ref<SystemHealthInfo | null>(null)
const healthChecked = ref(false)

const navItems = [
  { name: 'dashboard', label: '工作台', path: '/dashboard', icon: LayoutDashboard },
  { name: 'meeting-room', label: '实时会议室', path: '/meeting-room', icon: Video },
  { name: 'recordings', label: '会议录像库', path: '/recordings', icon: Film },
  { name: 'minutes', label: '智能纪要', path: '/minutes', icon: FileText },
  { name: 'membership', label: '会员与权益', path: '/membership', icon: Crown }
]

const currentTitle = computed(() => {
  const matched = navItems.find((item) => route.path.startsWith(item.path))
  return (route.meta.title as string) || matched?.label || '工作台'
})

const isEngineHealthy = computed(() => {
  if (!healthInfo.value) return false
  return healthInfo.value.status === 'UP'
})

const engineSummaryTooltip = computed(() => {
  if (!healthChecked.value) return '正在检测服务连接状态'
  if (!healthInfo.value) return '后端服务暂未响应，请确认 8080 端口服务已启动'
  const parts = [
    `服务状态：${healthInfo.value.status || 'UP'}`,
    `数据服务：${healthInfo.value.databaseConnected !== false ? '正常' : '未连接'}`,
    `媒体处理：${healthInfo.value.ffmpegAvailable !== false ? '就绪' : '待检测'}`
  ]
  if (healthInfo.value.whisperMode) {
    parts.push(`转写通道：${healthInfo.value.whisperMode.toUpperCase()}`)
  }
  return parts.join(' · ')
})

async function probeHealth() {
  try {
    healthInfo.value = await fetchSystemHealth()
  } catch {
    healthInfo.value = null
  } finally {
    healthChecked.value = true
  }
}

function navigate(path: string) {
  if (route.path !== path) {
    router.push(path)
  }
}

function handleGlobalSearch() {
  const q = globalSearch.value.trim()
  router.push({ path: '/minutes', query: q ? { keyword: q } : {} })
}

async function handleSafeLogout() {
  if (authStore.isRecordingMeeting) {
    await ElMessageBox.alert(
      '当前有正在进行的会议录制。为防止音视频文件丢失，请先在实时会议室点击“结束并保存”完成归档后再退出。',
      '无法直接退出登录',
      {
        type: 'warning',
        confirmButtonText: '我知道了，返回会议室'
      }
    )
    return
  }

  try {
    await ElMessageBox.confirm(
      '确定退出当前账号吗？退出后将清除本次登录会话凭证。',
      '安全退出确认',
      {
        type: 'info',
        confirmButtonText: '确认退出',
        cancelButtonText: '取消'
      }
    )
  } catch {
    return
  }

  await authStore.logout()
  ElMessage.success('已安全退出登录')
  router.replace('/auth')
}

onMounted(() => {
  void probeHealth()
})
</script>

<template>
  <div class="pm-ambient-canvas min-h-screen w-full flex text-slate-900">
    <!-- 左侧商业级固定导航栏 -->
    <aside class="pm-glass-sidebar w-60 shrink-0 hidden md:flex flex-col justify-between px-4 py-5 select-none">
      <div>
        <!-- Brand Header -->
        <button
          type="button"
          class="flex items-center gap-3 px-2.5 py-1.5 mb-6 w-full text-left rounded-xl cursor-pointer transition-opacity hover:opacity-90"
          @click="navigate('/dashboard')"
        >
          <span
            class="w-9 h-9 rounded-xl flex items-center justify-center text-white shadow-sm shrink-0"
            style="background: linear-gradient(135deg, #0284c7 0%, #0d9488 100%)"
          >
            <Activity class="w-5 h-5" aria-hidden="true" />
          </span>
          <div class="min-w-0">
            <div class="font-bold text-[15px] tracking-tight text-slate-900 leading-tight">PulseMeet</div>
            <div class="text-[11px] text-slate-500 mt-0.5 truncate">智能会议工作空间</div>
          </div>
        </button>

        <!-- Primary Navigation -->
        <div class="px-2.5 mb-2 text-[11px] font-semibold uppercase tracking-wider text-slate-400">
          核心工作区
        </div>
        <nav aria-label="主导航" class="space-y-1">
          <button
            v-for="item in navItems"
            :key="item.name"
            type="button"
            class="w-full flex items-center justify-between gap-2.5 px-3 py-2.5 rounded-xl text-sm font-medium transition-all duration-150 cursor-pointer"
            :class="
              route.path.startsWith(item.path)
                ? 'bg-sky-50 text-sky-700 font-semibold border border-sky-200/80 shadow-xs'
                : 'text-slate-600 hover:bg-slate-100/80 hover:text-slate-900 border border-transparent'
            "
            @click="navigate(item.path)"
          >
            <span class="flex items-center gap-3 min-w-0">
              <component
                :is="item.icon"
                class="w-4 h-4 shrink-0"
                :class="route.path.startsWith(item.path) ? 'text-sky-600' : 'text-slate-400'"
                aria-hidden="true"
              />
              <span class="truncate">{{ item.label }}</span>
            </span>

            <span
              v-if="item.name === 'meeting-room' && authStore.isRecordingMeeting"
              class="inline-flex items-center gap-1 px-1.5 py-0.5 rounded-full text-[10px] font-semibold bg-rose-100 text-rose-700 shrink-0"
            >
              <span class="w-1.5 h-1.5 rounded-full bg-rose-500 animate-pulse" />
              录制中
            </span>
          </button>
        </nav>
      </div>

      <!-- 底部用户身份卡片与安全退出 -->
      <div class="border-t border-slate-200/80 pt-3.5 space-y-2.5">
        <div
          class="flex items-center gap-2.5 p-2 rounded-xl hover:bg-slate-100/80 transition-colors cursor-pointer"
          title="查看会员与个人权益"
          @click="navigate('/membership')"
        >
          <div
            class="w-9 h-9 rounded-full flex items-center justify-center text-sm font-bold text-white shrink-0 shadow-xs"
            style="background: linear-gradient(135deg, #0284c7, #0d9488)"
          >
            {{ authStore.user?.memberName?.slice(0, 1) || '会' }}
          </div>
          <div class="min-w-0 flex-1">
            <div class="flex items-center gap-1.5">
              <span class="text-sm font-semibold text-slate-900 truncate">
                {{ authStore.user?.memberName || '已登录用户' }}
              </span>
              <span
                v-if="authStore.isMember"
                class="px-1.5 py-0.2 rounded text-[10px] font-bold bg-amber-100 text-amber-800 shrink-0"
              >
                VIP
              </span>
            </div>
            <div
              class="text-[11px] flex items-center gap-1.5 mt-0.5"
              :class="authStore.isMember ? 'text-emerald-700' : 'text-slate-500'"
            >
              <span
                class="w-1.5 h-1.5 rounded-full inline-block shrink-0"
                :class="authStore.isMember ? 'bg-emerald-500' : 'bg-slate-400'"
              />
              <span class="truncate tabular-nums">
                {{ authStore.isMember ? `剩余 ${authStore.user?.remainingDays} 天` : '普通用户 · 升级权益' }}
              </span>
            </div>
          </div>
        </div>

        <button
          type="button"
          aria-label="安全退出登录"
          class="w-full py-2 px-3 rounded-xl text-xs font-medium text-slate-600 hover:text-rose-700 hover:bg-rose-50 border border-slate-200/80 hover:border-rose-200 transition-colors flex items-center justify-center gap-1.5 cursor-pointer"
          @click="handleSafeLogout"
        >
          <LogOut class="w-3.5 h-3.5" aria-hidden="true" />
          <span>安全退出登录</span>
        </button>
      </div>
    </aside>

    <!-- 右侧主内容区 -->
    <div class="flex-1 flex flex-col min-w-0">
      <!-- 顶部导航状态栏 -->
      <header class="h-16 px-5 md:px-8 flex items-center justify-between gap-4 border-b border-slate-200/80 bg-white/85 backdrop-blur-xl shrink-0">
        <!-- 左侧面包屑 -->
        <div class="flex items-center gap-2 text-sm min-w-0">
          <span class="text-slate-400 font-medium hidden sm:inline">PulseMeet</span>
          <span class="text-slate-300 hidden sm:inline">/</span>
          <span class="font-bold text-slate-900 truncate">{{ currentTitle }}</span>
        </div>

        <!-- 右侧全局快捷检索、服务状态绿灯与唯一主行动点 -->
        <div class="flex items-center gap-3">
          <!-- 全局快速纪要搜索框（在纪要页自身隐藏，避免双搜索栏重叠） -->
          <div
            v-if="!route.path.startsWith('/minutes')"
            class="hidden lg:flex items-center gap-2 pm-input-shell rounded-xl px-3 py-1.5 w-64"
          >
            <Search class="w-3.5 h-3.5 text-slate-400 shrink-0" aria-hidden="true" />
            <input
              v-model="globalSearch"
              type="text"
              aria-label="全局搜索会议纪要"
              class="w-full bg-transparent border-none outline-none text-xs text-slate-800 placeholder:text-slate-400"
              placeholder="搜索会议标题或纪要关键字..."
              @keyup.enter="handleGlobalSearch"
            />
          </div>

          <!-- 服务就绪状态胶囊（收纳原工作台四大底层探针） -->
          <div
            class="hidden sm:inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-medium border select-none"
            :class="
              isEngineHealthy
                ? 'bg-emerald-50/90 text-emerald-700 border-emerald-200/80'
                : healthChecked
                  ? 'bg-slate-100 text-slate-500 border-slate-200'
                  : 'bg-sky-50 text-sky-700 border-sky-200/70'
            "
            :title="engineSummaryTooltip"
          >
            <span
              class="w-2 h-2 rounded-full"
              :class="
                isEngineHealthy
                  ? 'bg-emerald-500'
                  : healthChecked
                    ? 'bg-slate-400'
                    : 'bg-sky-500 animate-pulse'
              "
            />
            <span>{{ isEngineHealthy ? '引擎就绪' : healthChecked ? '离线模式' : '服务检测中' }}</span>
          </div>

          <!-- 发起新会议主按钮（在会议室自身隐藏，避免重复） -->
          <button
            v-if="!route.path.startsWith('/meeting-room')"
            type="button"
            class="pm-btn-gradient px-4 py-2 rounded-xl text-xs sm:text-sm flex items-center gap-1.5 cursor-pointer shrink-0"
            @click="navigate('/meeting-room')"
          >
            <Plus class="w-4 h-4" aria-hidden="true" />
            <span>发起新会议</span>
          </button>
        </div>
      </header>

      <!-- 移动端紧凑导航条 -->
      <nav
        aria-label="移动端导航"
        class="md:hidden flex items-center gap-1.5 px-4 py-2 overflow-x-auto bg-white/90 border-b border-slate-200/80"
      >
        <button
          v-for="item in navItems"
          :key="item.name"
          type="button"
          class="px-3 py-1.5 rounded-lg text-xs font-semibold whitespace-nowrap cursor-pointer"
          :class="
            route.path.startsWith(item.path)
              ? 'bg-sky-600 text-white'
              : 'text-slate-600 bg-slate-100/80'
          "
          @click="navigate(item.path)"
        >
          {{ item.label }}
        </button>
      </nav>

      <!-- 页面内容容器 -->
      <main class="flex-1 p-5 md:p-7 overflow-y-auto">
        <router-view />
      </main>
    </div>
  </div>
</template>
