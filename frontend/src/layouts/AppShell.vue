<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Activity,
  Crown,
  FileSearch,
  Film,
  Home,
  LogOut,
  Video
} from 'lucide-vue-next'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()

const navItems = [
  { name: 'dashboard', label: '工作台概览', path: '/dashboard', icon: Home },
  { name: 'meeting-room', label: '实时会议室', path: '/meeting-room', icon: Video },
  { name: 'recordings', label: 'FFmpeg 录制库', path: '/recordings', icon: Film },
  { name: 'minutes', label: 'AI 纪要与检索', path: '/minutes', icon: FileSearch },
  { name: 'membership', label: '会员时长中心', path: '/membership', icon: Crown }
]

const currentTitle = computed(() => (route.meta.title as string) || '工作台概览')

function navigate(path: string) {
  if (route.path !== path) {
    router.push(path)
  }
}

async function handleSafeLogout() {
  if (authStore.isRecordingMeeting) {
    await ElMessageBox.alert(
      '检测到当前有正在进行的会议录制。为防止音视频数据丢失，请先回到实时会议室点击“结束并保存会议”，再退出登录。',
      '无法直接退出登录',
      {
        type: 'warning',
        confirmButtonText: '我知道了'
      }
    )
    return
  }

  try {
    await ElMessageBox.confirm('确定要安全退出当前账号吗？退出后将立即销毁本地与服务端登录凭证。', '安全退出确认', {
      type: 'info',
      confirmButtonText: '确认退出',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }

  await authStore.logout()
  ElMessage.success('已安全退出登录')
  router.replace('/auth')
}
</script>

<template>
  <div class="pm-ambient-canvas min-h-screen w-full flex text-slate-900">
    <!-- 左侧毛玻璃导航栏 -->
    <aside class="pm-glass-sidebar w-64 shrink-0 hidden md:flex flex-col justify-between p-5">
      <div>
        <!-- Brand -->
        <button
          type="button"
          class="flex items-center gap-3 px-2 py-1.5 mb-7 w-full text-left rounded-xl cursor-pointer transition-opacity hover:opacity-90"
          @click="navigate('/dashboard')"
        >
          <span
            class="w-10 h-10 rounded-2xl flex items-center justify-center text-white shadow-md"
            style="background: linear-gradient(135deg, #0ea5e9 0%, #0d9488 100%)"
          >
            <Activity class="w-5 h-5" aria-hidden="true" />
          </span>
          <div>
            <div class="font-bold text-base tracking-tight text-slate-900">PulseMeet AI</div>
            <div class="text-xs text-slate-500">智能会议与 AI 纪要</div>
          </div>
        </button>

        <!-- Nav Links -->
        <nav aria-label="主导航" class="space-y-1.5">
          <button
            v-for="item in navItems"
            :key="item.name"
            type="button"
            class="w-full flex items-center gap-3 px-3.5 py-2.5 rounded-xl text-sm font-medium transition-all duration-200 cursor-pointer"
            :class="
              route.path.startsWith(item.path)
                ? 'bg-sky-100/75 text-sky-900 border border-white/80 shadow-sm backdrop-blur-md'
                : 'text-slate-600 hover:bg-white/55 hover:text-slate-900 hover:translate-x-0.5 border border-transparent'
            "
            @click="navigate(item.path)"
          >
            <component
              :is="item.icon"
              class="w-4 h-4 shrink-0"
              :class="route.path.startsWith(item.path) ? 'text-sky-600' : 'text-slate-500'"
              aria-hidden="true"
            />
            <span>{{ item.label }}</span>
          </button>
        </nav>
      </div>

      <!-- 底部当前用户状态卡片与安全退出 -->
      <div class="pm-glass-tile pm-glass-static p-3.5 !rounded-2xl space-y-3">
        <div
          class="flex items-center gap-3 cursor-pointer"
          @click="navigate('/membership')"
          title="点击前往会员中心"
        >
          <div
            class="w-9 h-9 rounded-full flex items-center justify-center text-sm font-semibold text-white shrink-0"
            style="background: linear-gradient(135deg, #0284c7, #0d9488)"
          >
            {{ authStore.user?.memberName?.slice(0, 1) || '会' }}
          </div>
          <div class="min-w-0 flex-1">
            <div class="text-sm font-semibold text-slate-900 truncate">
              {{ authStore.user?.memberName || '已登录用户' }}
            </div>
            <div class="text-xs flex items-center gap-1.5" :class="authStore.isMember ? 'text-emerald-700' : 'text-slate-500'">
              <span
                class="w-1.5 h-1.5 rounded-full inline-block"
                :class="authStore.isMember ? 'bg-emerald-500' : 'bg-slate-400'"
              />
              <span class="truncate tabular-nums">
                {{ authStore.isMember ? `尊享会员 · 剩 ${authStore.user?.remainingDays} 天` : '普通用户 · 可升级' }}
              </span>
            </div>
          </div>
        </div>

        <button
          type="button"
          class="w-full py-2 px-3 rounded-xl text-xs font-medium text-slate-600 hover:text-rose-700 hover:bg-rose-50/70 border border-white/60 transition-colors flex items-center justify-center gap-1.5 cursor-pointer"
          @click="handleSafeLogout"
        >
          <LogOut class="w-3.5 h-3.5" aria-hidden="true" />
          <span>安全退出登录</span>
        </button>
      </div>
    </aside>

    <!-- 主内容区域 -->
    <div class="flex-1 flex flex-col min-w-0">
      <header class="h-16 px-6 md:px-8 flex items-center justify-between border-b border-white/60 bg-white/30 backdrop-blur-xl">
        <div class="flex items-center gap-2 text-sm">
          <span class="text-slate-500">工作台</span>
          <span class="text-slate-300">/</span>
          <span class="font-semibold text-slate-900">{{ currentTitle }}</span>
        </div>

        <div class="flex items-center gap-3">
          <button
            type="button"
            class="hidden sm:inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl text-xs font-semibold bg-white/60 hover:bg-white/85 border border-white/80 text-slate-700 transition-colors cursor-pointer"
            @click="navigate('/membership')"
          >
            <Crown class="w-3.5 h-3.5 text-sky-600" aria-hidden="true" />
            <span>{{ authStore.isMember ? `会员剩余 ${authStore.user?.remainingDays} 天` : '升级会员时长' }}</span>
          </button>

          <button
            type="button"
            class="pm-btn-gradient px-4 py-2 rounded-xl text-sm flex items-center gap-2 cursor-pointer"
            @click="navigate('/meeting-room')"
          >
            <Video class="w-4 h-4" aria-hidden="true" />
            <span>发起即时会议</span>
          </button>
        </div>
      </header>

      <main class="flex-1 p-6 md:p-8 overflow-y-auto">
        <router-view />
      </main>
    </div>
  </div>
</template>
