<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import {
  Activity,
  ArrowRight,
  Check,
  Lock,
  Phone,
  Radio,
  Sparkles,
  User,
  UserCheck
} from 'lucide-vue-next'
import { useAuthStore } from '@/stores/auth'

const router = useRouter()
const route = useRoute()
const authStore = useAuthStore()

const activeMode = ref<'login' | 'register'>('login')
const submitting = ref(false)

const loginFormRef = ref<FormInstance>()
const registerFormRef = ref<FormInstance>()

const loginForm = reactive({
  username: '',
  password: ''
})

const registerForm = reactive({
  username: '',
  memberName: '',
  contact: '',
  password: '',
  confirmPassword: ''
})

const contactPattern = /^(1[3-9]\d{9}|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,})$/
const usernamePattern = /^[a-zA-Z0-9_]{3,32}$/

const loginRules: FormRules = {
  username: [
    { required: true, message: '请输入登录账号', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        if (typeof value !== 'string' || !value.trim()) {
          callback(new Error('请输入登录账号'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ],
  password: [{ required: true, message: '请输入登录密码', trigger: 'blur' }]
}

const registerRules: FormRules = {
  username: [
    { required: true, message: '请输入登录账号', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        const trimmed = typeof value === 'string' ? value.trim() : ''
        if (!trimmed) {
          callback(new Error('请输入登录账号'))
        } else if (!usernamePattern.test(trimmed)) {
          callback(new Error('账号须为 3-32 位字母、数字或下划线'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ],
  memberName: [
    { required: true, message: '请输入会员名称', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        const trimmed = typeof value === 'string' ? value.trim() : ''
        if (!trimmed) {
          callback(new Error('请输入会员名称'))
        } else if (trimmed.length < 2 || trimmed.length > 32) {
          callback(new Error('会员名称长度须在 2-32 位之间'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ],
  contact: [
    { required: true, message: '请输入手机号或邮箱', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        const trimmed = typeof value === 'string' ? value.trim() : ''
        if (!trimmed) {
          callback(new Error('请输入手机号或邮箱'))
        } else if (!contactPattern.test(trimmed)) {
          callback(new Error('请输入有效的 11 位手机号或邮箱地址'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ],
  password: [
    { required: true, message: '请设置登录密码', trigger: 'blur' },
    { min: 6, max: 32, message: '密码长度须在 6-32 位之间', trigger: 'blur' }
  ],
  confirmPassword: [
    { required: true, message: '请再次确认密码', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        if (value !== registerForm.password) {
          callback(new Error('两次输入的密码不一致'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ]
}

const currentPreviewDate = computed(() => {
  const now = new Date()
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())} ${pad(now.getHours())}:${pad(now.getMinutes())}`
})

const waveHeights = [10, 18, 28, 14, 34, 24, 38, 18, 30, 22, 36, 16, 26, 20, 32, 14, 22, 12]

async function handleLogin() {
  if (!loginFormRef.value) return
  const valid = await loginFormRef.value.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    await authStore.login({
      username: loginForm.username.trim(),
      password: loginForm.password
    })
    ElMessage.success('登录成功，欢迎回到 PulseMeet AI')
    const redirect = (route.query.redirect as string) || '/dashboard'
    router.replace(redirect)
  } finally {
    submitting.value = false
  }
}

async function handleRegister() {
  if (!registerFormRef.value) return
  const valid = await registerFormRef.value.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    await authStore.registerAndLogin({
      username: registerForm.username.trim(),
      memberName: registerForm.memberName.trim(),
      contact: registerForm.contact.trim(),
      password: registerForm.password
    })
    ElMessage.success('注册成功，已自动登录并进入工作台')
    router.replace('/dashboard')
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="pm-ambient-canvas min-h-screen w-full flex items-center justify-center p-4 sm:p-6 lg:p-10">
    <div class="w-full max-w-6xl grid grid-cols-1 lg:grid-cols-12 gap-6 items-stretch">
      <!-- 左侧品牌视觉展示卡（参考 light_01_auth.png） -->
      <section class="lg:col-span-6 pm-glass-card pm-glass-static p-7 sm:p-9 flex flex-col justify-between gap-8">
        <div class="space-y-6">
          <div class="flex items-center justify-between gap-3">
            <div class="flex items-center gap-3">
              <span
                class="w-10 h-10 rounded-2xl flex items-center justify-center text-white shadow-md"
                style="background: linear-gradient(135deg, #0ea5e9 0%, #0d9488 100%)"
              >
                <Activity class="w-5 h-5" aria-hidden="true" />
              </span>
              <span class="text-xl font-bold tracking-tight text-slate-900">PulseMeet</span>
            </div>
            <span class="px-3 py-1 rounded-full text-xs font-medium bg-sky-100/70 text-sky-800 border border-white/80">
              Neo-Glass · 浅色轻盈版
            </span>
          </div>

          <div class="space-y-3 pt-2">
            <h1 class="text-3xl sm:text-4xl font-bold tracking-tight text-slate-900 leading-tight">
              清透、高效的
              <span class="block bg-gradient-to-r from-sky-600 to-teal-600 bg-clip-text text-transparent mt-1">
                下一代 AI 会议空间
              </span>
            </h1>
            <p class="text-sm sm:text-base text-slate-600 leading-relaxed max-w-md">
              基于 FFmpeg 高清音视频多轨录制与 Whisper 语音解析引擎，让每一次远程协作轻盈有序、全程可检索。
            </p>
          </div>

          <!-- 两个轻玻璃微交互预览卡 -->
          <div class="space-y-4 pt-2">
            <div class="pm-glass-tile p-4 sm:p-5 space-y-3">
              <div class="flex items-center justify-between text-xs">
                <span class="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full bg-sky-100/75 text-sky-800 font-semibold">
                  <Sparkles class="w-3.5 h-3.5" aria-hidden="true" />
                  Whisper AI 语音纪要
                </span>
                <span class="text-teal-700 font-medium">自动持久化归档</span>
              </div>
              <div class="flex items-end gap-1.5 h-10 px-1" aria-hidden="true">
                <span
                  v-for="(h, idx) in waveHeights"
                  :key="idx"
                  class="w-1.5 rounded-full transition-all duration-300"
                  :style="{
                    height: `${h}px`,
                    background: idx % 2 === 0 ? '#0ea5e9' : '#0d9488',
                    opacity: 0.78
                  }"
                />
              </div>
              <p class="text-xs sm:text-sm text-slate-600 leading-relaxed">
                “会议结束后自动解析音视频流生成带时间戳的文本纪要，支持输入关键字瞬间跳转回放。”
              </p>
            </div>

            <div class="pm-glass-tile p-4 sm:p-5 flex items-center justify-between gap-4">
              <div class="space-y-1.5 min-w-0">
                <div class="inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full bg-emerald-100/75 text-emerald-800 text-xs font-medium">
                  <Radio class="w-3.5 h-3.5 text-emerald-600" aria-hidden="true" />
                  <span>FFmpeg 自动封装 MP4 / WAV</span>
                </div>
                <div class="text-sm font-semibold text-slate-900 truncate">产品交互评审与架构同步会议</div>
                <div class="text-xs text-slate-500">支持屏幕共享 + 摄像头画中画 + 动态倒计时</div>
              </div>
              <span class="text-xs font-medium text-slate-500 shrink-0 hidden sm:inline">双轨音视频</span>
            </div>
          </div>
        </div>

        <div class="flex flex-wrap items-center gap-x-6 gap-y-2 text-xs font-medium text-slate-600 pt-2 border-t border-white/60">
          <span class="inline-flex items-center gap-1.5">
            <Check class="w-3.5 h-3.5 text-teal-600" aria-hidden="true" />
            BCrypt 安全加密入库
          </span>
          <span class="inline-flex items-center gap-1.5">
            <Check class="w-3.5 h-3.5 text-teal-600" aria-hidden="true" />
            会员时长即时生效
          </span>
          <span class="inline-flex items-center gap-1.5">
            <Check class="w-3.5 h-3.5 text-teal-600" aria-hidden="true" />
            ngram 全文关键字检索
          </span>
        </div>
      </section>

      <!-- 右侧认证表单卡 -->
      <section class="lg:col-span-6 pm-glass-card pm-glass-static p-7 sm:p-10 flex flex-col justify-center">
        <!-- 顶部登录 / 注册分段胶囊 -->
        <div
          class="p-1.5 rounded-2xl bg-slate-100/70 border border-white/80 grid grid-cols-2 gap-1.5 mb-7"
          role="tablist"
          aria-label="认证模式切换"
        >
          <button
            type="button"
            role="tab"
            :aria-selected="activeMode === 'login'"
            class="py-2.5 rounded-xl text-sm font-semibold transition-all duration-200 cursor-pointer"
            :class="
              activeMode === 'login'
                ? 'bg-white/95 text-slate-900 shadow-sm'
                : 'text-slate-600 hover:text-slate-900'
            "
            @click="activeMode = 'login'"
          >
            账号登录
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="activeMode === 'register'"
            class="py-2.5 rounded-xl text-sm font-semibold transition-all duration-200 cursor-pointer"
            :class="
              activeMode === 'register'
                ? 'bg-white/95 text-slate-900 shadow-sm'
                : 'text-slate-600 hover:text-slate-900'
            "
            @click="activeMode = 'register'"
          >
            会议会员注册
          </button>
        </div>

        <!-- 登录表单 -->
        <div v-if="activeMode === 'login'" class="space-y-6">
          <div>
            <h2 class="text-2xl font-bold text-slate-900">欢迎回来</h2>
            <p class="text-sm text-slate-500 mt-1">登录账号后自动核验会员有效期并进入智能工作台</p>
          </div>

          <el-form
            ref="loginFormRef"
            :model="loginForm"
            :rules="loginRules"
            label-position="top"
            size="large"
            @submit.prevent="handleLogin"
          >
            <el-form-item label="登录账号" prop="username">
              <el-input
                v-model="loginForm.username"
                placeholder="请输入注册时的登录账号"
                autocomplete="username"
              >
                <template #prefix>
                  <User class="w-4 h-4 text-slate-400" aria-hidden="true" />
                </template>
              </el-input>
            </el-form-item>

            <el-form-item label="登录密码" prop="password">
              <el-input
                v-model="loginForm.password"
                type="password"
                show-password
                placeholder="请输入登录密码"
                autocomplete="current-password"
                @keyup.enter="handleLogin"
              >
                <template #prefix>
                  <Lock class="w-4 h-4 text-slate-400" aria-hidden="true" />
                </template>
              </el-input>
            </el-form-item>

            <button
              type="submit"
              class="pm-btn-gradient w-full py-3 rounded-xl text-sm mt-2 flex items-center justify-center gap-2 cursor-pointer disabled:opacity-60"
              :disabled="submitting"
            >
              <span>{{ submitting ? '验证登录中...' : '登录并进入工作台' }}</span>
              <ArrowRight class="w-4 h-4" aria-hidden="true" />
            </button>
          </el-form>

          <p class="text-center text-xs text-slate-500">
            还没有账号？
            <button
              type="button"
              class="text-sky-700 font-semibold hover:underline cursor-pointer"
              @click="activeMode = 'register'"
            >
              立即免费注册
            </button>
          </p>
        </div>

        <!-- 注册表单 -->
        <div v-else class="space-y-5">
          <div>
            <h2 class="text-2xl font-bold text-slate-900">创建您的会议账号</h2>
            <p class="text-sm text-slate-500 mt-1">注册默认开通普通用户身份，进入后可随时在会员中心升级时长</p>
          </div>

          <el-form
            ref="registerFormRef"
            :model="registerForm"
            :rules="registerRules"
            label-position="top"
            size="large"
            @submit.prevent="handleRegister"
          >
            <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
              <el-form-item label="登录账号（唯一）" prop="username">
                <el-input v-model="registerForm.username" placeholder="3-32位字母/数字/下划线">
                  <template #prefix>
                    <User class="w-4 h-4 text-slate-400" aria-hidden="true" />
                  </template>
                </el-input>
              </el-form-item>

              <el-form-item label="会员名称 / 昵称" prop="memberName">
                <el-input v-model="registerForm.memberName" placeholder="例如：陈宇航">
                  <template #prefix>
                    <UserCheck class="w-4 h-4 text-slate-400" aria-hidden="true" />
                  </template>
                </el-input>
              </el-form-item>
            </div>

            <el-form-item label="联系方式（手机号或邮箱）" prop="contact">
              <el-input v-model="registerForm.contact" placeholder="例如：13800138000 或 name@example.com">
                <template #prefix>
                  <Phone class="w-4 h-4 text-slate-400" aria-hidden="true" />
                </template>
              </el-input>
            </el-form-item>

            <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
              <el-form-item label="登录密码" prop="password">
                <el-input
                  v-model="registerForm.password"
                  type="password"
                  show-password
                  placeholder="至少 6 位密码"
                >
                  <template #prefix>
                    <Lock class="w-4 h-4 text-slate-400" aria-hidden="true" />
                  </template>
                </el-input>
              </el-form-item>

              <el-form-item label="确认密码" prop="confirmPassword">
                <el-input
                  v-model="registerForm.confirmPassword"
                  type="password"
                  show-password
                  placeholder="再次输入密码"
                >
                  <template #prefix>
                    <Lock class="w-4 h-4 text-slate-400" aria-hidden="true" />
                  </template>
                </el-input>
              </el-form-item>
            </div>

            <!-- 自动维护字段预览条 -->
            <div class="pm-glass-tile pm-glass-static px-4 py-3 mb-5 flex items-center justify-between gap-3 text-xs">
              <div>
                <div class="font-semibold text-slate-800">初始身份与创建时间自动维护</div>
                <div class="text-slate-500 mt-0.5 tabular-nums">
                  默认普通用户（单次会议 3 分钟）· {{ currentPreviewDate }} 自动入库
                </div>
              </div>
              <span class="px-2.5 py-1 rounded-full bg-sky-100/80 text-sky-800 font-semibold shrink-0">
                普通用户
              </span>
            </div>

            <button
              type="submit"
              class="pm-btn-gradient w-full py-3 rounded-xl text-sm flex items-center justify-center gap-2 cursor-pointer disabled:opacity-60"
              :disabled="submitting"
            >
              <span>{{ submitting ? '正在创建账号...' : '立即注册并进入系统主界面' }}</span>
              <ArrowRight class="w-4 h-4" aria-hidden="true" />
            </button>
          </el-form>

          <p class="text-center text-xs text-slate-500">
            已有账号？
            <button
              type="button"
              class="text-sky-700 font-semibold hover:underline cursor-pointer"
              @click="activeMode = 'login'"
            >
              点击切换账号登录
            </button>
          </p>
        </div>
      </section>
    </div>
  </div>
</template>
