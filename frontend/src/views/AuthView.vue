<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import {
  Activity,
  Cloud,
  Lock,
  Mic,
  Pause,
  Phone,
  QrCode,
  Square,
  User,
  UserCheck,
  Video
} from 'lucide-vue-next'
import { useAuthStore } from '@/stores/auth'
import heroPersonA from '@/assets/avatars/hero-person-1.webp'
import heroPersonB from '@/assets/avatars/hero-person-2.webp'
import heroPersonC from '@/assets/avatars/hero-person-3.webp'

const router = useRouter()
const route = useRoute()
const authStore = useAuthStore()

const activeMode = ref<'login' | 'register'>('login')
const loginTab = ref<'password' | 'code' | 'qr'>('password')
const submitting = ref(false)
const agreed = ref(true)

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

const codePhone = ref('')
const verifyCode = ref('')
const joinDialogVisible = ref(false)
const quickJoinCode = ref('')

function handleQuickJoinByCode() {
  const clean = quickJoinCode.value.replace(/\s+/g, '').trim()
  if (!clean) {
    ElMessage.warning('请输入 9 位数字会议号')
    return
  }
  joinDialogVisible.value = false
  router.push(`/join/${clean}`)
}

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

const heroWaveLeft = [20, 44, 66, 34, 80, 52, 92, 40, 64, 26]
const heroWaveRight = [28, 58, 36, 84, 48, 96, 56, 72, 32, 22]
const recordWave = [10, 22, 34, 18, 42, 26, 48, 20, 36, 14, 28, 20, 44, 16, 26, 10]

function enterRegister() {
  activeMode.value = 'register'
}

function backToLogin() {
  activeMode.value = 'login'
  loginTab.value = 'password'
}

function handleSocialLogin(provider: '微信' | 'QQ' | '抖音') {
  ElMessage.info(`${provider} 登录暂未开放，请使用账号密码登录`)
}

function handleCodeLogin() {
  ElMessage.info('验证码登录暂未开放，请使用密码登录')
}

function handleUtility(name: string) {
  ElMessage.info(`${name}功能暂未开放，请先登录后使用`)
}

function handleForgotPassword() {
  ElMessage.info('请联系管理员重置登录密码')
}

function handleLegal(name: '服务协议' | '隐私政策') {
  ElMessage.info(`${name}内容暂未开放`)
}

async function handleLogin() {
  if (!loginFormRef.value) return
  const valid = await loginFormRef.value.validate().catch(() => false)
  if (!valid) return
  if (!agreed.value) {
    ElMessage.warning('请先阅读并同意《服务协议》和《隐私政策》')
    return
  }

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
  <div class="auth-page">
    <!-- ============ 左侧品牌展示区 ============ -->
    <aside class="auth-hero" aria-hidden="true">
      <div class="auth-hero__grid"></div>
      <div class="auth-hero__glow"></div>

      <div class="auth-hero__inner">
        <span class="hero-badge">PulseMeet Pro · 轻量高效</span>

        <div class="hero-intro">
          <svg class="hero-pulse-line" viewBox="0 0 800 80" preserveAspectRatio="none" fill="none">
            <path
              d="M0 40H48L58 40L66 27L76 55L86 12L98 68L110 30L120 40H300L310 40L318 26L328 54L338 10L350 70L362 32L372 40H488L498 40L506 27L516 55L526 13L538 67L550 30L560 40H700L710 40L718 28L728 52L738 18L748 62L758 34L766 40H800"
              stroke="rgba(96, 165, 250, 0.42)"
              stroke-width="2"
              stroke-linecap="round"
              stroke-linejoin="round"
            />
          </svg>

          <div class="hero-brand">
            <span class="pm-logo-tile hero-logo">
              <Activity class="hero-logo__icon" />
            </span>
            <span class="hero-brand__name">PulseMeet</span>
          </div>
          <h1 class="hero-title">轻量级录屏与视频会议</h1>
          <p class="hero-subtitle">高清录屏 · 极速会议 · 协作分享</p>
        </div>

        <div class="hero-visual">
          <div class="hero-wave hero-wave--left">
            <i v-for="(h, idx) in heroWaveLeft" :key="idx" :style="{ height: `${h}px` }"></i>
          </div>
          <div class="hero-wave hero-wave--right">
            <i v-for="(h, idx) in heroWaveRight" :key="idx" :style="{ height: `${h}px` }"></i>
          </div>

          <div class="hero-window">
            <div class="hero-window__bar">
              <i class="hero-dot hero-dot--red"></i>
              <i class="hero-dot hero-dot--yellow"></i>
              <i class="hero-dot hero-dot--green"></i>
            </div>
            <div class="hero-window__body">
              <div class="hero-record">
                <span class="hero-rec"><i></i>REC 00:14:28</span>
                <div class="hero-record__wave">
                  <i v-for="(h, idx) in recordWave" :key="idx" :style="{ height: `${h}px` }"></i>
                </div>
              </div>
              <div class="hero-people">
                <div class="hero-person hero-person--a">
                  <img :src="heroPersonA" alt="" draggable="false" />
                </div>
                <div class="hero-person hero-person--b">
                  <img :src="heroPersonB" alt="" draggable="false" />
                </div>
                <div class="hero-person hero-person--c">
                  <img :src="heroPersonC" alt="" draggable="false" />
                </div>
              </div>
            </div>
          </div>

          <div class="hero-synced">
            <Cloud class="hero-synced__icon" />
            <span>云端已同步</span>
          </div>

          <div class="hero-toolbar">
            <Mic />
            <Video />
            <Pause />
            <Square class="hero-toolbar__stop" />
            <Cloud class="hero-toolbar__cloud" />
          </div>
        </div>

        <ul class="hero-features">
          <li>
            <i class="hero-features__dot"></i>
            <div>
              <strong>高清屏幕录制</strong>
              <span>1080P/60FPS 无损录屏，声画同步</span>
            </div>
          </li>
          <li>
            <i class="hero-features__dot"></i>
            <div>
              <strong>极速多人会议</strong>
              <span>一键入会，低延时高清音视频</span>
            </div>
          </li>
          <li>
            <i class="hero-features__dot"></i>
            <div>
              <strong>云端录制管理</strong>
              <span>录屏会议自动存档，链接秒级分享</span>
            </div>
          </li>
        </ul>
      </div>
    </aside>

    <!-- ============ 右侧登录/注册区 ============ -->
    <div class="auth-main">
      <header class="auth-topbar">
        <div class="auth-topbar__brand">
          <span class="pm-logo-tile topbar-logo">
            <Activity class="topbar-logo__icon" />
          </span>
          <span class="auth-topbar__name">PulseMeet</span>
        </div>
        <button
          type="button"
          class="px-3.5 py-1.5 rounded-full text-xs font-semibold bg-sky-50 text-sky-700 border border-sky-200 hover:bg-sky-100 transition-colors cursor-pointer"
          @click="joinDialogVisible = true"
        >
          免登录 · 输入会议号加入 →
        </button>
      </header>

      <div
        v-if="joinDialogVisible"
        class="fixed inset-0 z-50 bg-slate-950/50 backdrop-blur-xs flex items-center justify-center p-4"
        @click.self="joinDialogVisible = false"
      >
        <div class="w-full max-w-sm rounded-2xl bg-white border border-slate-200 shadow-2xl p-6 space-y-4">
          <div class="flex items-center justify-between">
            <h3 class="text-base font-bold text-slate-900">免登录加入在线会议</h3>
            <button
              type="button"
              class="text-xs text-slate-400 hover:text-slate-700 cursor-pointer"
              @click="joinDialogVisible = false"
            >
              关闭
            </button>
          </div>
          <input
            v-model="quickJoinCode"
            type="text"
            maxlength="16"
            placeholder="请输入 9 位数字会议号，如 839201475"
            class="w-full text-sm font-mono rounded-xl border border-slate-200 px-3.5 py-2.5 outline-none focus:border-sky-500"
            @keyup.enter="handleQuickJoinByCode"
          />
          <button
            type="button"
            class="w-full py-2.5 rounded-xl bg-sky-600 hover:bg-sky-700 text-white text-sm font-semibold cursor-pointer"
            @click="handleQuickJoinByCode"
          >
            立即加入会议
          </button>
        </div>
      </div>

      <main class="auth-content">
        <section class="auth-card">
          <!-- 登录模式 -->
          <template v-if="activeMode === 'login'">
            <header class="auth-card__head">
              <h1 class="auth-card__title">欢迎登录 PulseMeet</h1>
            </header>

            <div class="auth-tabs" role="tablist" aria-label="登录方式">
              <button
                type="button"
                role="tab"
                aria-selected="false"
                class="auth-tab"
                :class="{ 'is-active': loginTab === 'code' }"
                @click="loginTab = 'code'"
              >
                验证码登录
              </button>
              <button
                type="button"
                role="tab"
                aria-selected="false"
                class="auth-tab"
                :class="{ 'is-active': loginTab === 'password' }"
                @click="loginTab = 'password'"
              >
                密码登录
              </button>
              <button
                type="button"
                role="tab"
                aria-selected="false"
                class="auth-tab"
                :class="{ 'is-active': loginTab === 'qr' }"
                @click="loginTab = 'qr'"
              >
                扫码登录
              </button>
              <span class="auth-tab-tail" aria-hidden="true"></span>
            </div>

            <!-- 密码登录 -->
            <div v-if="loginTab === 'password'" class="auth-panel">
              <el-form
                ref="loginFormRef"
                :model="loginForm"
                :rules="loginRules"
                class="auth-form"
                hide-required-asterisk
                @submit.prevent="handleLogin"
              >
                <el-form-item prop="username">
                  <el-input
                    v-model="loginForm.username"
                    placeholder="请输入登录账号"
                    autocomplete="username"
                    aria-label="登录账号"
                  >
                    <template #prefix>
                      <User class="auth-input-icon" aria-hidden="true" />
                    </template>
                  </el-input>
                </el-form-item>

                <el-form-item prop="password">
                  <el-input
                    v-model="loginForm.password"
                    type="password"
                    show-password
                    placeholder="请输入登录密码"
                    autocomplete="current-password"
                    aria-label="登录密码"
                    @keyup.enter="handleLogin"
                  >
                    <template #prefix>
                      <Lock class="auth-input-icon" aria-hidden="true" />
                    </template>
                  </el-input>
                </el-form-item>

                <div class="auth-agree">
                  <el-checkbox v-model="agreed" aria-label="同意服务协议和隐私政策" />
                  <span class="auth-agree__text">
                    我已阅读并同意
                    <button type="button" class="auth-link" @click="handleLegal('服务协议')">《服务协议》</button>
                    和
                    <button type="button" class="auth-link" @click="handleLegal('隐私政策')">《隐私政策》</button>
                  </span>
                </div>

                <button type="submit" class="auth-submit" :disabled="submitting">
                  {{ submitting ? '登录中...' : '登录' }}
                </button>
              </el-form>
            </div>

            <!-- 验证码登录（占位） -->
            <div v-else-if="loginTab === 'code'" class="auth-panel">
              <div class="auth-field">
                <Phone class="auth-field__icon" aria-hidden="true" />
                <span class="auth-field__prefix">+86</span>
                <input
                  v-model="codePhone"
                  type="tel"
                  class="auth-field__input"
                  placeholder="请输入手机号码"
                  maxlength="11"
                  aria-label="手机号码"
                />
              </div>
              <div class="auth-field">
                <Lock class="auth-field__icon" aria-hidden="true" />
                <input
                  v-model="verifyCode"
                  type="text"
                  class="auth-field__input"
                  placeholder="请输入验证码"
                  maxlength="6"
                  aria-label="验证码"
                />
                <button type="button" class="auth-code-btn" @click="handleCodeLogin">获取验证码</button>
              </div>
              <div class="auth-agree">
                <el-checkbox v-model="agreed" aria-label="同意服务协议和隐私政策" />
                <span class="auth-agree__text">
                  我已阅读并同意
                  <button type="button" class="auth-link" @click="handleLegal('服务协议')">《服务协议》</button>
                  和
                  <button type="button" class="auth-link" @click="handleLegal('隐私政策')">《隐私政策》</button>
                </span>
              </div>
              <button type="button" class="auth-submit" @click="handleCodeLogin">登录</button>
            </div>

            <!-- 扫码登录（占位） -->
            <div v-else class="auth-panel auth-panel--qr">
              <div class="auth-qr">
                <QrCode class="auth-qr__icon" aria-hidden="true" />
              </div>
              <p class="auth-qr__title">请使用手机 PulseMeet App 扫码登录</p>
              <p class="auth-qr__hint">扫码登录暂未开放，请使用密码登录</p>
            </div>

            <div class="auth-actions">
              <button
                type="button"
                role="tab"
                aria-selected="false"
                class="auth-outline-btn"
                @click="enterRegister"
              >
                立即注册
              </button>
            </div>

            <div class="auth-utility">
              <button type="button" class="auth-utility__join" @click="handleUtility('加入会议')">
                <Video aria-hidden="true" />
                <span>加入会议（免登录）</span>
              </button>
              <div class="auth-utility__links">
                <button type="button" class="auth-link" @click="handleUtility('快速发起录屏')">快速发起录屏</button>
                <span class="auth-utility__sep">|</span>
                <button type="button" class="auth-link" @click="handleForgotPassword">忘记密码</button>
              </div>
            </div>
          </template>

          <!-- 注册模式 -->
          <template v-else>
            <header class="auth-card__head">
              <h1 class="auth-card__title">欢迎注册 PulseMeet</h1>
              <p class="auth-card__subtitle">创建账号，开启高效录屏与会议</p>
            </header>

            <div class="auth-panel auth-panel--register">
              <el-form
                ref="registerFormRef"
                :model="registerForm"
                :rules="registerRules"
                class="auth-form"
                hide-required-asterisk
                @submit.prevent="handleRegister"
              >
                <el-form-item prop="username">
                  <el-input
                    v-model="registerForm.username"
                    placeholder="请输入登录账号（3-32位字母/数字/下划线）"
                    autocomplete="username"
                    aria-label="登录账号"
                  >
                    <template #prefix>
                      <User class="auth-input-icon" aria-hidden="true" />
                    </template>
                  </el-input>
                </el-form-item>

                <el-form-item prop="memberName">
                  <el-input
                    v-model="registerForm.memberName"
                    placeholder="请输入会员名称 / 昵称"
                    autocomplete="nickname"
                    aria-label="会员名称"
                  >
                    <template #prefix>
                      <UserCheck class="auth-input-icon" aria-hidden="true" />
                    </template>
                  </el-input>
                </el-form-item>

                <el-form-item prop="contact">
                  <el-input
                    v-model="registerForm.contact"
                    placeholder="请输入手机号或邮箱"
                    autocomplete="email"
                    aria-label="联系方式"
                  >
                    <template #prefix>
                      <Phone class="auth-input-icon" aria-hidden="true" />
                    </template>
                  </el-input>
                </el-form-item>

                <div class="auth-field-row">
                  <el-form-item prop="password">
                    <el-input
                      v-model="registerForm.password"
                      type="password"
                      show-password
                      placeholder="请设置登录密码"
                      autocomplete="new-password"
                      aria-label="登录密码"
                    >
                      <template #prefix>
                        <Lock class="auth-input-icon" aria-hidden="true" />
                      </template>
                    </el-input>
                  </el-form-item>

                  <el-form-item prop="confirmPassword">
                    <el-input
                      v-model="registerForm.confirmPassword"
                      type="password"
                      show-password
                      placeholder="请再次输入密码"
                      autocomplete="new-password"
                      aria-label="确认密码"
                      @keyup.enter="handleRegister"
                    >
                      <template #prefix>
                        <Lock class="auth-input-icon" aria-hidden="true" />
                      </template>
                    </el-input>
                  </el-form-item>
                </div>

                <button type="submit" class="auth-submit" :disabled="submitting">
                  {{ submitting ? '注册中...' : '立即注册' }}
                </button>
              </el-form>
            </div>

            <div class="auth-actions">
              <button
                type="button"
                role="tab"
                aria-selected="true"
                class="auth-outline-btn"
                @click="backToLogin"
              >
                已有账号？立即登录
              </button>
            </div>
          </template>

          <!-- 其他登录方式（共用） -->
          <div class="auth-other"><span>其他登录方式</span></div>
          <div class="auth-socials">
            <button
              type="button"
              class="auth-social auth-social--wechat"
              aria-label="使用微信登录"
              @click="handleSocialLogin('微信')"
            >
              <svg viewBox="0 0 24 24" width="19" height="19" fill="currentColor" aria-hidden="true">
                <path
                  d="M8.691 2.188C3.891 2.188 0 5.476 0 9.53c0 2.212 1.17 4.203 3.002 5.55a.59.59 0 0 1 .213.665l-.39 1.48c-.019.07-.048.141-.048.213 0 .163.13.295.29.295a.326.326 0 0 0 .167-.054l1.903-1.114a.864.864 0 0 1 .717-.098 10.16 10.16 0 0 0 2.837.403c.276 0 .543-.027.811-.05-.857-2.578.157-4.972 1.932-6.446 1.703-1.415 3.882-1.98 5.853-1.838-.576-3.583-4.196-6.348-8.596-6.348zM5.785 5.991c.642 0 1.162.529 1.162 1.18a1.17 1.17 0 0 1-1.162 1.178A1.17 1.17 0 0 1 4.623 7.17c0-.651.52-1.18 1.162-1.18zm5.813 0c.642 0 1.162.529 1.162 1.18a1.17 1.17 0 0 1-1.162 1.178 1.17 1.17 0 0 1-1.162-1.178c0-.651.52-1.18 1.162-1.18zm5.34 2.867c-1.797-.052-3.746.512-5.28 1.786-1.72 1.428-2.687 3.72-1.78 6.22.942 2.453 3.666 4.229 6.884 4.229.826 0 1.622-.12 2.361-.336a.722.722 0 0 1 .598.082l1.584.926a.272.272 0 0 0 .14.047c.134 0 .24-.111.24-.247 0-.06-.023-.12-.038-.177l-.327-1.233a.582.582 0 0 1-.023-.156.49.49 0 0 1 .201-.398C23.024 18.48 24 16.82 24 14.98c0-3.21-2.931-5.837-6.656-6.088V8.89c-.135-.01-.27-.027-.407-.03zm-2.53 3.274c.535 0 .969.44.969.982a.976.976 0 0 1-.969.983.976.976 0 0 1-.969-.983c0-.542.434-.982.97-.982zm4.844 0c.535 0 .969.44.969.982a.976.976 0 0 1-.969.983.976.976 0 0 1-.969-.983c0-.542.434-.982.969-.982z"
                />
              </svg>
              <span>微信</span>
            </button>
            <button
              type="button"
              class="auth-social auth-social--qq"
              aria-label="使用 QQ 登录"
              @click="handleSocialLogin('QQ')"
            >
              <svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor" aria-hidden="true">
                <path
                  d="M21.395 15.035a40 40 0 0 0-.803-2.264l-1.079-2.695c.001-.032.014-.562.014-.836C19.526 4.632 17.351 0 12 0S4.474 4.632 4.474 9.241c0 .274.013.804.014.836l-1.08 2.695a39 39 0 0 0-.802 2.264c-1.021 3.283-.69 4.643-.438 4.673.54.065 2.103-2.472 2.103-2.472 0 1.469.756 3.387 2.394 4.771-.612.188-1.363.479-1.845.835-.434.32-.379.646-.301.778.343.578 5.883.369 7.482.189 1.6.18 7.14.389 7.483-.189.078-.132.132-.458-.301-.778-.483-.356-1.233-.646-1.846-.836 1.637-1.384 2.393-3.302 2.393-4.771 0 0 1.563 2.537 2.103 2.472.251-.03.581-1.39-.438-4.673"
                />
              </svg>
              <span>QQ</span>
            </button>
            <button
              type="button"
              class="auth-social auth-social--douyin"
              aria-label="使用抖音登录"
              @click="handleSocialLogin('抖音')"
            >
              <svg viewBox="0 0 24 24" width="17" height="17" fill="currentColor" aria-hidden="true">
                <path
                  d="M12.525.02c1.31-.02 2.61-.01 3.91-.02.08 1.53.63 3.09 1.75 4.17 1.12 1.11 2.7 1.62 4.24 1.79v4.03c-1.44-.05-2.89-.35-4.2-.97-.57-.26-1.1-.59-1.62-.93-.01 2.92.01 5.84-.02 8.75-.08 1.4-.54 2.79-1.35 3.94-1.31 1.92-3.58 3.17-5.91 3.21-1.43.08-2.86-.31-4.08-1.03-2.02-1.19-3.44-3.37-3.65-5.71-.02-.5-.03-1-.01-1.49.18-1.9 1.12-3.72 2.58-4.96 1.66-1.44 3.98-2.13 6.15-1.72.02 1.48-.04 2.96-.04 4.44-.99-.32-2.15-.23-3.02.37-.63.41-1.11 1.04-1.36 1.75-.21.51-.15 1.07-.14 1.61.24 1.64 1.82 3.02 3.5 2.87 1.12-.01 2.19-.66 2.77-1.61.19-.33.4-.67.41-1.06.1-1.79.06-3.57.07-5.36.01-4.03-.01-8.05.02-12.07z"
                />
              </svg>
              <span>抖音</span>
            </button>
          </div>
        </section>
      </main>
    </div>
  </div>
</template>

<style scoped>
/* ============ 页面骨架 ============ */
.auth-page {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  min-height: 100vh;
  background-color: #f3f6fb;
  color: #0f1b33;
}

@media (min-width: 1024px) {
  .auth-page {
    grid-template-columns: minmax(0, 2fr) minmax(0, 3fr);
  }
}

.auth-page :focus-visible {
  outline: 2px solid #2563eb;
  outline-offset: 2px;
}

.auth-page :deep(.el-input__inner),
.auth-page :deep(.el-input__inner:focus),
.auth-page :deep(.el-input__inner:focus-visible),
.auth-page :deep(.el-checkbox__original:focus),
.auth-page :deep(.el-checkbox__original:focus-visible),
.auth-field__input:focus,
.auth-field__input:focus-visible {
  outline: none !important;
  box-shadow: none !important;
}

/* 系统 Logo 渐变底块 */
.pm-logo-tile {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: #ffffff;
  background: linear-gradient(135deg, #0ea5e9 0%, #0d9488 100%);
  box-shadow:
    0 10px 22px -10px rgba(14, 165, 233, 0.6),
    inset 0 1px 0 rgba(255, 255, 255, 0.28);
}

/* ============ 左侧深蓝品牌区 ============ */
.auth-hero {
  position: sticky;
  top: 0;
  align-self: start;
  display: none;
  height: 100vh;
  overflow: hidden;
  color: #ffffff;
  background:
    radial-gradient(560px 420px at 88% 8%, rgba(59, 130, 246, 0.5) 0%, rgba(59, 130, 246, 0) 70%),
    radial-gradient(520px 460px at 50% 58%, rgba(37, 99, 235, 0.32) 0%, rgba(37, 99, 235, 0) 72%),
    radial-gradient(460px 400px at 8% 92%, rgba(29, 78, 216, 0.3) 0%, rgba(29, 78, 216, 0) 70%),
    linear-gradient(160deg, #061124 0%, #0a1c3c 34%, #0c2757 64%, #081630 100%);
}

@media (min-width: 1024px) {
  .auth-hero {
    display: block;
  }
}

.auth-hero__grid {
  position: absolute;
  inset: 0;
  background-image:
    linear-gradient(rgba(147, 197, 253, 0.07) 1px, transparent 1px),
    linear-gradient(90deg, rgba(147, 197, 253, 0.07) 1px, transparent 1px);
  background-size: 72px 72px;
  -webkit-mask-image: radial-gradient(ellipse 85% 75% at 50% 60%, #000 25%, transparent 88%);
  mask-image: radial-gradient(ellipse 85% 75% at 50% 60%, #000 25%, transparent 88%);
}

.auth-hero__glow {
  position: absolute;
  left: 50%;
  top: 47%;
  width: 72%;
  aspect-ratio: 1.5;
  transform: translate(-50%, -50%);
  background: radial-gradient(closest-side, rgba(59, 130, 246, 0.28), rgba(59, 130, 246, 0));
  pointer-events: none;
}

.auth-hero__inner {
  position: relative;
  z-index: 1;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: clamp(12px, 2.2vh, 26px);
  height: 100%;
  padding: clamp(22px, 4.2vh, 44px) clamp(28px, 3.4vw, 54px);
}

.hero-badge {
  align-self: flex-start;
  display: inline-flex;
  align-items: center;
  padding: 7px 14px;
  border-radius: 10px;
  border: 1px solid rgba(255, 255, 255, 0.22);
  background: rgba(147, 197, 253, 0.1);
  color: #dbeafe;
  font-size: 13px;
  font-weight: 500;
  letter-spacing: 0.03em;
}

.hero-intro {
  position: relative;
}

.hero-pulse-line {
  position: absolute;
  left: -12%;
  right: -12%;
  top: 16px;
  width: 124%;
  height: 64px;
  pointer-events: none;
}

.hero-brand {
  position: relative;
  display: flex;
  align-items: center;
  gap: 14px;
}

.hero-logo {
  flex: none;
  width: 56px;
  height: 56px;
  border-radius: 15px;
}

.hero-logo__icon {
  width: 29px;
  height: 29px;
}

.hero-brand__name {
  font-size: clamp(32px, 3vw, 44px);
  font-weight: 800;
  letter-spacing: 0.01em;
  line-height: 1.15;
  color: #ffffff;
}

.hero-title {
  margin: clamp(12px, 2vh, 20px) 0 0;
  font-size: clamp(25px, 2.6vw, 38px);
  font-weight: 700;
  letter-spacing: 0.02em;
  line-height: 1.25;
  color: #f8fbff;
}

.hero-subtitle {
  margin: clamp(8px, 1.4vh, 14px) 0 0;
  font-size: clamp(14px, 1.2vw, 17px);
  letter-spacing: 0.08em;
  color: rgba(191, 219, 254, 0.8);
}

/* 产品窗口插画 */
.hero-visual {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  padding: 8px 0;
}

.hero-wave {
  position: absolute;
  top: 50%;
  transform: translateY(-50%);
  display: flex;
  align-items: center;
  gap: 3px;
  height: 120px;
  z-index: 0;
}

.hero-wave i {
  width: 3px;
  border-radius: 999px;
  background: linear-gradient(180deg, #93c5fd 0%, #3b82f6 100%);
  opacity: 0.5;
}

.hero-wave--left {
  left: 0;
}

.hero-wave--right {
  right: 0;
}

.hero-window {
  position: relative;
  z-index: 1;
  display: flex;
  flex-direction: column;
  width: min(74%, 520px);
  aspect-ratio: 16 / 10;
  border-radius: 16px;
  border: 1px solid rgba(147, 197, 253, 0.32);
  background: linear-gradient(150deg, rgba(37, 72, 140, 0.72) 0%, rgba(15, 32, 68, 0.9) 100%);
  box-shadow:
    0 34px 80px -24px rgba(2, 12, 32, 0.85),
    0 0 48px -8px rgba(59, 130, 246, 0.45),
    inset 0 1px 0 rgba(255, 255, 255, 0.16);
  backdrop-filter: blur(8px);
  -webkit-backdrop-filter: blur(8px);
}

.hero-window__bar {
  flex: none;
  display: flex;
  align-items: center;
  gap: 6px;
  height: 30px;
  padding: 0 12px;
  border-bottom: 1px solid rgba(147, 197, 253, 0.14);
}

.hero-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
}

.hero-dot--red {
  background: #f87171;
}

.hero-dot--yellow {
  background: #fbbf24;
}

.hero-dot--green {
  background: #34d399;
}

.hero-window__body {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: minmax(0, 1fr) 76px;
  gap: 10px;
  padding: 10px 12px 12px;
}

.hero-record {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 10px;
  border: 1px dashed rgba(147, 197, 253, 0.5);
  background: linear-gradient(135deg, rgba(59, 130, 246, 0.3) 0%, rgba(99, 102, 241, 0.24) 100%);
}

.hero-rec {
  position: absolute;
  top: 9px;
  left: 9px;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 8px;
  border-radius: 6px;
  background: rgba(8, 18, 38, 0.55);
  color: #ffffff;
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.04em;
  backdrop-filter: blur(6px);
}

.hero-rec i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #ef4444;
  box-shadow: 0 0 8px rgba(239, 68, 68, 0.9);
}

.hero-record__wave {
  display: flex;
  align-items: center;
  gap: 3px;
  height: 60px;
}

.hero-record__wave i {
  width: 3px;
  border-radius: 999px;
  background: linear-gradient(180deg, #ffffff 0%, #93c5fd 100%);
  opacity: 0.85;
}

.hero-people {
  display: grid;
  grid-template-rows: repeat(3, minmax(0, 1fr));
  gap: 6px;
  min-height: 0;
}

.hero-person {
  position: relative;
  min-height: 0;
  overflow: hidden;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.08);
}

.hero-person img {
  position: absolute;
  inset: 0;
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
  object-position: center 35%;
  user-select: none;
}

.hero-person--a {
  background: linear-gradient(160deg, #60a5fa 0%, #2563eb 100%);
}

.hero-person--b {
  background: linear-gradient(160deg, #2dd4bf 0%, #0f766e 100%);
}

.hero-person--c {
  background: linear-gradient(160deg, #a78bfa 0%, #6d28d9 100%);
}

.hero-synced {
  position: absolute;
  z-index: 2;
  top: 6%;
  right: 4%;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 8px 12px;
  border-radius: 10px;
  background: #ffffff;
  color: #1e3a8a;
  font-size: 12px;
  font-weight: 600;
  box-shadow: 0 16px 34px -14px rgba(2, 12, 32, 0.6);
}

.hero-synced__icon {
  width: 16px;
  height: 16px;
  color: #3b82f6;
  fill: rgba(59, 130, 246, 0.22);
}

.hero-toolbar {
  position: absolute;
  z-index: 2;
  bottom: 0;
  left: 5%;
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 9px 15px;
  border-radius: 12px;
  background: #ffffff;
  color: #64748b;
  box-shadow: 0 18px 36px -16px rgba(2, 12, 32, 0.65);
}

.hero-toolbar svg {
  width: 17px;
  height: 17px;
}

.hero-toolbar__stop {
  fill: currentColor;
}

.hero-toolbar__cloud {
  color: #2563eb;
  fill: rgba(37, 99, 235, 0.25);
}

/* 功能点 */
.hero-features {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: clamp(9px, 1.7vh, 17px);
}

.hero-features li {
  display: flex;
  align-items: flex-start;
  gap: 10px;
}

.hero-features__dot {
  flex: none;
  width: 7px;
  height: 7px;
  margin-top: 6px;
  border-radius: 50%;
  background: #60a5fa;
  box-shadow: 0 0 10px rgba(96, 165, 250, 0.85);
}

.hero-features strong {
  display: block;
  font-size: 15px;
  font-weight: 600;
  line-height: 1.4;
  color: #f8fafc;
}

.hero-features span {
  display: block;
  margin-top: 2px;
  font-size: 12.5px;
  line-height: 1.5;
  color: rgba(191, 219, 254, 0.72);
}

/* ============ 右侧主区域 ============ */
.auth-main {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 100vh;
}

.auth-topbar {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  height: 76px;
  padding: 0 clamp(20px, 3vw, 40px);
  background: #ffffff;
  border-bottom: 1px solid #eef2f7;
}

.auth-topbar__brand {
  display: inline-flex;
  align-items: center;
  gap: 10px;
}

.topbar-logo {
  width: 38px;
  height: 38px;
  border-radius: 10px;
}

.topbar-logo__icon {
  width: 19px;
  height: 19px;
}

.auth-topbar__name {
  font-size: 20px;
  font-weight: 700;
  letter-spacing: -0.01em;
  color: #0d1b33;
}

.auth-content {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 36px 24px 44px;
  background:
    radial-gradient(900px 520px at 72% 14%, #ffffff 0%, rgba(255, 255, 255, 0) 62%),
    linear-gradient(180deg, #f7f9fc 0%, #eef3fa 100%);
}

/* 登录卡片 */
.auth-card {
  --el-color-danger: #ef4444;
  --el-color-error: #ef4444;
  width: 100%;
  max-width: 560px;
  padding: 40px 44px 36px;
  border-radius: 18px;
  border: 1px solid #e8eef6;
  background: #ffffff;
  box-shadow:
    0 26px 64px -30px rgba(15, 35, 70, 0.28),
    0 2px 6px rgba(15, 35, 70, 0.04);
  animation: auth-card-in 480ms cubic-bezier(0.22, 1, 0.36, 1) both;
}

@keyframes auth-card-in {
  from {
    opacity: 0;
    transform: translateY(10px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

.auth-card__head {
  text-align: center;
}

.auth-card__title {
  margin: 0;
  font-size: 28px;
  line-height: 1.3;
  font-weight: 700;
  letter-spacing: 0.01em;
  color: #0d1b33;
}

.auth-card__subtitle {
  margin: 8px 0 0;
  font-size: 14px;
  line-height: 1.5;
  color: #8290a4;
}

/* 登录方式标签 */
.auth-tabs {
  position: relative;
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  margin-top: 28px;
  border-bottom: 1px solid #e7edf5;
}

.auth-tab {
  position: relative;
  padding: 0 4px 14px;
  border: 0;
  background: transparent;
  font-family: inherit;
  font-size: 15px;
  font-weight: 500;
  color: #8a94a6;
  cursor: pointer;
  transition: color 180ms ease;
}

.auth-tab:hover {
  color: #2563eb;
}

.auth-tab.is-active {
  color: #2563eb;
  font-weight: 600;
}

.auth-tab.is-active::after {
  content: '';
  position: absolute;
  left: 14%;
  right: 14%;
  bottom: -1px;
  height: 3px;
  border-radius: 999px;
  background: #2563eb;
}

.auth-tab.is-active::before {
  content: '';
  position: absolute;
  left: 50%;
  bottom: -5px;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #2563eb;
  border: 2px solid #ffffff;
  transform: translateX(-50%);
  z-index: 1;
}

.auth-tab-tail {
  position: absolute;
  width: 0;
  height: 0;
  overflow: hidden;
}

.auth-panel {
  margin-top: 26px;
}

.auth-panel--register {
  margin-top: 26px;
}

/* Element Plus 表单（浅色） */
.auth-form {
  --el-text-color-regular: #0f1b33;
  --el-input-text-color: #0f1b33;
  --el-input-placeholder-color: #9aa5b5;
  --el-input-icon-color: #8b97a8;
  --el-input-bg-color: #ffffff;
}

.auth-form :deep(.el-form-item) {
  margin-bottom: 18px;
}

.auth-form :deep(.el-input__wrapper) {
  min-height: 48px;
  padding: 0 14px;
  border-radius: 10px;
  background-color: #ffffff;
  box-shadow: 0 0 0 1px #dfe6f0 inset;
  transition: box-shadow 200ms ease, background-color 200ms ease;
}

.auth-form :deep(.el-input__wrapper:hover) {
  box-shadow: 0 0 0 1px #c3d0e2 inset;
}

.auth-form :deep(.el-input__wrapper.is-focus) {
  box-shadow:
    0 0 0 1px #2563eb inset,
    0 0 0 4px rgba(37, 99, 235, 0.12);
}

.auth-form :deep(.el-form-item.is-error .el-input__wrapper) {
  box-shadow: 0 0 0 1px #ef4444 inset;
}

.auth-form :deep(.el-form-item.is-error .el-input__wrapper.is-focus) {
  box-shadow:
    0 0 0 1px #ef4444 inset,
    0 0 0 4px rgba(239, 68, 68, 0.12);
}

.auth-form :deep(.el-input__inner) {
  height: 46px;
  line-height: 46px;
  font-size: 15px;
  color: #0f1b33;
  caret-color: #2563eb;
}

.auth-form :deep(.el-input__inner::placeholder) {
  color: #9aa5b5;
}

.auth-form :deep(.el-input__prefix) {
  align-items: center;
  color: #8b97a8;
}

.auth-form :deep(.el-input__prefix-inner > :last-child) {
  margin-right: 9px;
}

.auth-form :deep(.el-input__suffix) {
  align-items: center;
  color: #8b97a8;
}

.auth-form :deep(.el-input__suffix-inner .el-icon) {
  font-size: 16px;
  color: #8b97a8;
  transition: color 160ms ease;
}

.auth-form :deep(.el-input__suffix-inner .el-icon:hover) {
  color: #475569;
}

.auth-form :deep(.el-form-item__error) {
  padding-top: 4px;
  font-size: 12px;
  line-height: 1.4;
  color: #ef4444;
}

.auth-form :deep(input:-webkit-autofill),
.auth-form :deep(input:-webkit-autofill:hover),
.auth-form :deep(input:-webkit-autofill:focus) {
  -webkit-text-fill-color: #0f1b33;
  -webkit-box-shadow: 0 0 0 1000px #ffffff inset;
  caret-color: #2563eb;
  transition: background-color 999999s ease-out 0s;
}

.auth-input-icon {
  width: 17px;
  height: 17px;
  color: #8b97a8;
}

.auth-field-row {
  display: grid;
  grid-template-columns: 1fr;
  column-gap: 12px;
}

@media (min-width: 520px) {
  .auth-field-row {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

/* 协议勾选 */
.auth-agree {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin: -2px 0 18px;
  font-size: 13px;
  line-height: 1.5;
  color: #64748b;
}

.auth-agree :deep(.el-checkbox) {
  height: 18px;
  margin-top: 1px;
}

.auth-agree :deep(.el-checkbox__inner) {
  width: 16px;
  height: 16px;
  border-radius: 4px;
  border-color: #cbd5e1;
}

.auth-agree :deep(.el-checkbox__input.is-checked .el-checkbox__inner) {
  background-color: #2563eb;
  border-color: #2563eb;
}

.auth-agree__text {
  flex: 1;
  min-width: 0;
}

/* 主按钮 / 描边按钮 */
.auth-submit {
  width: 100%;
  height: 50px;
  border: 0;
  border-radius: 10px;
  background: linear-gradient(180deg, #3b82f6 0%, #2563eb 100%);
  color: #ffffff;
  font-family: inherit;
  font-size: 16px;
  font-weight: 600;
  letter-spacing: 0.06em;
  cursor: pointer;
  box-shadow:
    0 14px 28px -12px rgba(37, 99, 235, 0.55),
    inset 0 1px 0 rgba(255, 255, 255, 0.22);
  transition: filter 180ms ease, transform 180ms ease, box-shadow 180ms ease, opacity 180ms ease;
}

.auth-submit:hover:not(:disabled) {
  filter: brightness(1.05);
  box-shadow:
    0 18px 32px -12px rgba(37, 99, 235, 0.62),
    inset 0 1px 0 rgba(255, 255, 255, 0.25);
}

.auth-submit:active:not(:disabled) {
  transform: translateY(1px);
}

.auth-submit:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.auth-actions {
  margin-top: 12px;
}

.auth-outline-btn {
  width: 100%;
  height: 50px;
  border-radius: 10px;
  border: 1px solid #3b6fe0;
  background: #ffffff;
  color: #2563eb;
  font-family: inherit;
  font-size: 16px;
  font-weight: 600;
  letter-spacing: 0.04em;
  cursor: pointer;
  transition: background-color 180ms ease, border-color 180ms ease, transform 180ms ease;
}

.auth-outline-btn:hover {
  background: #f2f7ff;
  border-color: #2563eb;
}

.auth-outline-btn:active {
  transform: translateY(1px);
}

/* 底部辅助入口 */
.auth-utility {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  margin-top: 18px;
  font-size: 13.5px;
}

.auth-utility__join {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 0;
  border: 0;
  background: transparent;
  font-family: inherit;
  font-size: 13.5px;
  font-weight: 500;
  color: #1f2a44;
  cursor: pointer;
  transition: color 160ms ease;
}

.auth-utility__join:hover {
  color: #2563eb;
}

.auth-utility__join svg {
  width: 16px;
  height: 16px;
}

.auth-utility__links {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.auth-utility__sep {
  color: #cbd5e1;
}

.auth-link {
  padding: 0;
  border: 0;
  background: transparent;
  font-family: inherit;
  font-size: inherit;
  color: #2563eb;
  cursor: pointer;
}

.auth-link:hover {
  text-decoration: underline;
}

/* 验证码登录占位 */
.auth-field {
  display: flex;
  align-items: center;
  gap: 10px;
  height: 48px;
  margin-bottom: 16px;
  padding: 0 14px;
  border-radius: 10px;
  border: 1px solid #dfe6f0;
  background: #ffffff;
  transition: border-color 180ms ease, box-shadow 180ms ease;
}

.auth-field:focus-within {
  border-color: #2563eb;
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.12);
}

.auth-field__icon {
  flex: none;
  width: 17px;
  height: 17px;
  color: #8b97a8;
}

.auth-field__prefix {
  flex: none;
  padding-right: 10px;
  border-right: 1px solid #e5eaf2;
  font-size: 14.5px;
  font-weight: 500;
  color: #334155;
}

.auth-field__input {
  flex: 1;
  min-width: 0;
  height: 100%;
  border: 0;
  outline: none;
  background: transparent;
  font-family: inherit;
  font-size: 15px;
  color: #0f1b33;
}

.auth-field__input::placeholder {
  color: #9aa5b5;
}

.auth-code-btn {
  flex: none;
  padding: 6px 12px;
  border-radius: 8px;
  border: 1px solid #cfe0f5;
  background: #f3f8ff;
  font-family: inherit;
  font-size: 13px;
  font-weight: 500;
  color: #2563eb;
  cursor: pointer;
  transition: background-color 160ms ease, border-color 160ms ease;
}

.auth-code-btn:hover {
  background: #e8f1ff;
  border-color: #9fc2f0;
}

/* 扫码登录占位 */
.auth-panel--qr {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 6px 0 10px;
}

.auth-qr {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 148px;
  height: 148px;
  border-radius: 14px;
  border: 1px solid #e2e8f0;
  background: #ffffff;
  box-shadow: 0 12px 26px -16px rgba(15, 35, 70, 0.24);
}

.auth-qr__icon {
  width: 92px;
  height: 92px;
  color: #0f1b33;
}

.auth-qr__title {
  margin: 16px 0 0;
  font-size: 14px;
  font-weight: 500;
  color: #334155;
}

.auth-qr__hint {
  margin: 6px 0 0;
  font-size: 12.5px;
  color: #9aa5b5;
}

/* 其他登录方式 */
.auth-other {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 24px 0 15px;
  font-size: 12px;
  color: #9aa5b5;
}

.auth-other::before,
.auth-other::after {
  content: '';
  flex: 1;
  height: 1px;
  background: #e7edf5;
}

.auth-socials {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 12px;
}

.auth-social {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  min-width: 96px;
  height: 42px;
  padding: 0 20px;
  border-radius: 10px;
  border: 1px solid #e2e8f0;
  background: #ffffff;
  font-family: inherit;
  font-size: 14px;
  font-weight: 500;
  color: #1e293b;
  cursor: pointer;
  box-shadow: 0 2px 6px rgba(15, 23, 42, 0.04);
  transition: border-color 180ms ease, box-shadow 180ms ease, transform 180ms ease;
}

.auth-social svg {
  display: block;
}

.auth-social--wechat svg {
  color: #07c160;
}

.auth-social--qq svg {
  color: #12b7f5;
}

.auth-social--douyin svg {
  color: #161823;
}

.auth-social:hover {
  border-color: #c7d6ee;
  box-shadow: 0 10px 20px -12px rgba(37, 99, 235, 0.4);
  transform: translateY(-1px);
}

.auth-social:active {
  transform: translateY(0);
}

/* 响应式 */
@media (max-width: 560px) {
  .auth-topbar {
    height: 64px;
  }

  .auth-content {
    padding: 20px 14px 30px;
    align-items: flex-start;
  }

  .auth-card {
    padding: 28px 20px 26px;
    border-radius: 16px;
  }

  .auth-card__title {
    font-size: 23px;
  }

  .auth-tab {
    font-size: 14px;
  }

  .auth-utility {
    justify-content: center;
  }
}
</style>
