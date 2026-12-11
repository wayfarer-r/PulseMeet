import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import AppShell from '@/layouts/AppShell.vue'
import DashboardView from '@/views/DashboardView.vue'
import ModulePlaceholderView from '@/views/ModulePlaceholderView.vue'

const routes: RouteRecordRaw[] = [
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
        component: ModulePlaceholderView,
        meta: {
          title: '实时会议室',
          stageHint: '阶段 3 交付：屏幕共享 + 摄像头画中画 + 倒计时 + MediaRecorder 录制与 FFmpeg 自动封装。'
        }
      },
      {
        path: 'recordings',
        name: 'recordings',
        component: ModulePlaceholderView,
        meta: {
          title: 'FFmpeg 录制库',
          stageHint: '阶段 3/4 交付：会议录制归档管理、Range 视频分片回放与手动重新转录触发。'
        }
      },
      {
        path: 'minutes',
        name: 'minutes',
        component: ModulePlaceholderView,
        meta: {
          title: 'AI 纪要与检索',
          stageHint: '阶段 4/5 交付：Whisper 双策略转录、SSE 实时进度、关键字高亮全文检索与时间戳联动跳转。'
        }
      },
      {
        path: 'membership',
        name: 'membership',
        component: ModulePlaceholderView,
        meta: {
          title: '会员时长中心',
          stageHint: '阶段 2 交付：月/季/年会员套餐（30/90/120天）、模拟扫码充值与有效期精确累加。'
        }
      }
    ]
  },
  {
    path: '/auth',
    name: 'auth',
    component: ModulePlaceholderView,
    meta: {
      title: '账号登录与注册',
      stageHint: '阶段 2 交付：完整账号注册（重复与格式校验）、BCrypt 登录鉴权与安全退出拦截。'
    }
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

export default router
