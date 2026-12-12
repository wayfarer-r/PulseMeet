import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import AppShell from '@/layouts/AppShell.vue'
import AuthView from '@/views/AuthView.vue'
import DashboardView from '@/views/DashboardView.vue'
import MeetingRoomView from '@/views/MeetingRoomView.vue'
import MembershipView from '@/views/MembershipView.vue'
import MinutesCenterView from '@/views/MinutesCenterView.vue'
import RecordingsView from '@/views/RecordingsView.vue'
import { useAuthStore } from '@/stores/auth'

const routes: RouteRecordRaw[] = [
  {
    path: '/auth',
    name: 'auth',
    component: AuthView,
    meta: { title: '账号登录与注册', public: true }
  },
  {
    path: '/',
    component: AppShell,
    redirect: '/dashboard',
    children: [
      {
        path: 'dashboard',
        name: 'dashboard',
        component: DashboardView,
        meta: { title: '工作台概览' }
      },
      {
        path: 'meeting-room',
        name: 'meeting-room',
        component: MeetingRoomView,
        meta: { title: '实时会议室' }
      },
      {
        path: 'recordings',
        name: 'recordings',
        component: RecordingsView,
        meta: { title: 'FFmpeg 录制库' }
      },
      {
        path: 'minutes',
        name: 'minutes',
        component: MinutesCenterView,
        meta: { title: 'AI 纪要与检索' }
      },
      {
        path: 'membership',
        name: 'membership',
        component: MembershipView,
        meta: { title: '会员时长中心' }
      }
    ]
  },
  {
    path: '/:pathMatch(.*)*',
    redirect: '/dashboard'
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

router.beforeEach(async (to) => {
  const authStore = useAuthStore()
  const isPublic = Boolean(to.meta.public)

  if (!authStore.isAuthenticated) {
    if (isPublic) return true
    return { path: '/auth', query: { redirect: to.fullPath } }
  }

  if (!authStore.profileLoaded) {
    try {
      await authStore.fetchProfile()
    } catch {
      return { path: '/auth', query: { redirect: to.fullPath } }
    }
  }

  if (to.path === '/auth') {
    return { path: '/dashboard' }
  }

  return true
})

export default router
