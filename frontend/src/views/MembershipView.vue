<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import {
  CalendarClock,
  Check,
  CheckCircle2,
  Clock,
  Crown,
  Edit3,
  Mail,
  QrCode,
  Sparkles,
  User
} from 'lucide-vue-next'
import { useAuthStore } from '@/stores/auth'
import {
  fetchMembershipPlansApi,
  fetchRechargeLogsApi,
  rechargeMembershipApi,
  type MembershipPlan,
  type RechargeLogItem
} from '@/api/membership'

const authStore = useAuthStore()

const loading = ref(false)
const plans = ref<MembershipPlan[]>([])
const logs = ref<RechargeLogItem[]>([])

// 订阅收银台弹窗状态
const payDialogVisible = ref(false)
const selectedPlan = ref<MembershipPlan | null>(null)
const paying = ref(false)

// 编辑个人资料弹窗状态
const profileDialogVisible = ref(false)
const profileFormRef = ref<FormInstance>()
const savingProfile = ref(false)
const profileForm = reactive({
  memberName: '',
  contact: ''
})

const profileRules: FormRules = {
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
    { required: true, message: '请输入联系方式', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        const trimmed = typeof value === 'string' ? value.trim() : ''
        if (!trimmed) {
          callback(new Error('请输入联系方式'))
        } else if (!/^(1[3-9]\d{9}|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,})$/.test(trimmed)) {
          callback(new Error('联系方式须为有效的 11 位手机号或邮箱'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ]
}

const user = computed(() => authStore.user)
const isMember = computed(() => authStore.isMember)

const remainingProgress = computed(() => {
  const days = user.value?.remainingDays ?? 0
  if (days <= 0) return 0
  return Math.min(100, Math.round((days / 120) * 100))
})

const maxMinutesText = computed(() => {
  const sec = user.value?.maxMeetingDurationSec ?? 180
  return `${Math.round(sec / 60)} 分钟 / 场`
})

/**
 * 预览开通/续费后的预计新到期时间（与后端有效期策略一致）
 */
const predictedEndTimeText = computed(() => {
  if (!selectedPlan.value) return '-'
  const now = new Date()
  let base = now
  if (isMember.value && user.value?.memberEndTime) {
    const parsed = new Date(user.value.memberEndTime.replace(' ', 'T'))
    if (!Number.isNaN(parsed.getTime()) && parsed > now) {
      base = parsed
    }
  }
  const next = new Date(base.getTime() + selectedPlan.value.days * 86_400_000)
  return formatDateTime(next)
})

function formatDateTime(date: Date) {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

function formatDateOnly(val?: string | null) {
  if (!val) return '-'
  return val.slice(0, 10)
}

async function loadAllData() {
  loading.value = true
  try {
    const [planList, logList] = await Promise.all([
      fetchMembershipPlansApi(),
      fetchRechargeLogsApi(),
      authStore.fetchProfile(true)
    ])
    plans.value = planList
    logs.value = logList
  } finally {
    loading.value = false
  }
}

function openCheckoutModal(plan: MembershipPlan) {
  selectedPlan.value = plan
  payDialogVisible.value = true
}

async function confirmCheckout() {
  if (!selectedPlan.value) return
  paying.value = true
  try {
    const result = await rechargeMembershipApi(selectedPlan.value.code)
    authStore.setUser(result.user)
    logs.value = [result.log, ...logs.value]
    payDialogVisible.value = false
    ElMessage.success(`已成功开通${selectedPlan.value.name}（+${selectedPlan.value.days} 天）`)
  } finally {
    paying.value = false
  }
}

function openProfileEdit() {
  profileForm.memberName = user.value?.memberName || ''
  profileForm.contact = user.value?.contact || ''
  profileDialogVisible.value = true
}

async function handleSaveProfile() {
  if (!profileFormRef.value) return
  const valid = await profileFormRef.value.validate().catch(() => false)
  if (!valid) return

  savingProfile.value = true
  try {
    await authStore.updateProfile({
      memberName: profileForm.memberName.trim(),
      contact: profileForm.contact.trim()
    })
    profileDialogVisible.value = false
    ElMessage.success('个人资料已保存')
  } finally {
    savingProfile.value = false
  }
}

onMounted(loadAllData)
</script>

<template>
  <div class="max-w-6xl mx-auto space-y-6" v-loading="loading">
    <!-- 页面标题栏（精简克制，去除冗余“模拟支付”警示横幅） -->
    <div class="flex flex-wrap items-end justify-between gap-3">
      <div>
        <h1 class="text-2xl font-bold tracking-tight text-slate-900">会员与权益中心</h1>
        <p class="text-sm text-slate-500 mt-1">
          按需选择订阅方案，有效期内续费时长将在原到期日基础上自动顺延累加。
        </p>
      </div>
    </div>

    <!-- 顶部双栏：左个人 VIP 身份名片 + 右有效期配额进度条（对应图 10） -->
    <section class="pm-glass-card pm-glass-static p-6 md:p-7 grid grid-cols-1 lg:grid-cols-12 gap-6 items-center">
      <!-- 左侧身份名片 -->
      <div class="lg:col-span-6 flex items-start sm:items-center gap-4">
        <div
          class="w-16 h-16 rounded-2xl flex items-center justify-center text-2xl font-bold text-white shadow-md shrink-0"
          style="background: linear-gradient(135deg, #0284c7 0%, #0d9488 100%)"
        >
          {{ user?.memberName?.slice(0, 1) || '会' }}
        </div>

        <div class="min-w-0 flex-1 space-y-2">
          <div class="flex flex-wrap items-center gap-2.5">
            <h2 class="text-xl font-bold text-slate-900 truncate">{{ user?.memberName || '-' }}</h2>
            <span
              class="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-xs font-semibold border"
              :class="
                isMember
                  ? 'bg-amber-50 text-amber-800 border-amber-200/90'
                  : 'bg-slate-100 text-slate-600 border-slate-200/80'
              "
            >
              <Crown class="w-3.5 h-3.5" :class="isMember ? 'text-amber-600' : 'text-slate-500'" aria-hidden="true" />
              {{ isMember ? '尊享会员' : '普通用户' }}
            </span>

            <button
              type="button"
              class="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg text-xs font-semibold text-sky-700 bg-sky-50 hover:bg-sky-100/80 border border-sky-200/70 transition-colors cursor-pointer"
              @click="openProfileEdit"
            >
              <Edit3 class="w-3.5 h-3.5" aria-hidden="true" />
              <span>编辑资料</span>
            </button>
          </div>

          <div class="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-slate-500">
            <span class="inline-flex items-center gap-1">
              <User class="w-3.5 h-3.5 text-slate-400" aria-hidden="true" />
              账号：{{ user?.username || '-' }}
            </span>
            <span class="inline-flex items-center gap-1">
              <Mail class="w-3.5 h-3.5 text-slate-400" aria-hidden="true" />
              {{ user?.contact || '-' }}
            </span>
          </div>

          <div class="text-xs sm:text-sm text-slate-600 tabular-nums">
            <span class="text-slate-400">有效周期：</span>
            <span v-if="isMember" class="font-semibold text-slate-800">
              {{ formatDateOnly(user?.memberStartTime) }} 至 {{ formatDateOnly(user?.memberEndTime) }}
            </span>
            <span v-else class="text-slate-500">尚未开通或已过期</span>
          </div>
        </div>
      </div>

      <!-- 右侧有效期进度条与核心权益配额 -->
      <div class="lg:col-span-6 lg:border-l lg:border-slate-200/75 lg:pl-6 space-y-3.5">
        <div class="flex items-center justify-between text-sm">
          <span class="font-bold text-slate-900 tabular-nums">
            剩余会员时长：{{ user?.remainingDays ?? 0 }} 天
          </span>
          <span
            class="px-2.5 py-0.5 rounded-full text-xs font-semibold"
            :class="isMember ? 'bg-emerald-50 text-emerald-700' : 'bg-slate-100 text-slate-500'"
          >
            {{ isMember ? '权益生效中' : '基础配额' }}
          </span>
        </div>

        <div class="h-2.5 w-full rounded-full bg-slate-100 border border-slate-200/70 overflow-hidden">
          <div
            class="h-full rounded-full transition-all duration-500"
            style="background: linear-gradient(90deg, #0284c7 0%, #0ea5e9 55%, #0d9488 100%)"
            :style="{ width: `${remainingProgress}%` }"
          />
        </div>

        <div class="grid grid-cols-2 gap-3 pt-0.5">
          <div class="pm-glass-tile pm-glass-static px-4 py-3">
            <div class="text-xs text-slate-500 flex items-center gap-1.5">
              <Clock class="w-3.5 h-3.5 text-sky-600" aria-hidden="true" />
              单场录制时长上限
            </div>
            <div class="text-base font-bold text-slate-900 mt-1 tabular-nums">{{ maxMinutesText }}</div>
          </div>

          <div class="pm-glass-tile pm-glass-static px-4 py-3">
            <div class="text-xs text-slate-500 flex items-center gap-1.5">
              <Sparkles class="w-3.5 h-3.5 text-teal-600" aria-hidden="true" />
              智能纪要与视频回溯
            </div>
            <div class="text-base font-bold text-slate-900 mt-1">
              {{ isMember ? '优先转写与永久留存' : '基础转写与全文检索' }}
            </div>
          </div>
        </div>
      </div>
    </section>

    <!-- 中部三档阶梯订阅套餐卡片（30 / 90 [推荐] / 120 天） -->
    <section class="grid grid-cols-1 md:grid-cols-3 gap-5 items-stretch">
      <article
        v-for="plan in plans"
        :key="plan.code"
        class="pm-glass-card p-6 flex flex-col justify-between gap-6 relative"
        :class="
          plan.recommended
            ? '!border-sky-400 ring-2 ring-sky-500/15 shadow-lg'
            : ''
        "
      >
        <!-- 主推套餐顶部渐变高亮条与角标 -->
        <div
          v-if="plan.recommended"
          class="absolute inset-x-0 top-0 h-1.5"
          style="background: linear-gradient(90deg, #0284c7 0%, #0ea5e9 50%, #0d9488 100%)"
        />

        <div class="space-y-4">
          <div class="flex items-center justify-between gap-2">
            <span class="text-base font-bold text-slate-900">{{ plan.name }}</span>
            <span
              v-if="plan.recommended"
              class="px-2.5 py-0.5 rounded-full text-[11px] font-semibold text-white shadow-xs"
              style="background: linear-gradient(135deg, #0284c7 0%, #0d9488 100%)"
            >
              最受欢迎 · 推荐方案
            </span>
            <span
              v-else
              class="px-2.5 py-0.5 rounded-full text-[11px] font-semibold bg-slate-100 text-slate-600 tabular-nums"
            >
              {{ plan.days }} 天周期
            </span>
          </div>

          <!-- 价格与天数展示 -->
          <div class="pt-1">
            <div class="flex items-baseline gap-1.5">
              <span class="text-3xl font-extrabold tracking-tight text-slate-900 tabular-nums">
                ¥{{ Number(plan.amount).toFixed(2) }}
              </span>
              <span class="text-xs font-medium text-slate-500 tabular-nums">/ {{ plan.days }} 天</span>
            </div>
            <p v-if="plan.description" class="text-xs text-slate-500 mt-2 leading-relaxed">
              {{ plan.description }}
            </p>
          </div>

          <!-- 套餐包含权益列表 -->
          <ul v-if="plan.features?.length" class="space-y-2.5 pt-3 border-t border-slate-100">
            <li
              v-for="feature in plan.features"
              :key="feature"
              class="flex items-start gap-2 text-xs sm:text-sm text-slate-700"
            >
              <span class="w-4 h-4 rounded-full bg-teal-50 text-teal-600 flex items-center justify-center shrink-0 mt-0.5">
                <Check class="w-3 h-3 stroke-[2.5]" aria-hidden="true" />
              </span>
              <span>{{ feature }}</span>
            </li>
          </ul>
        </div>

        <button
          type="button"
          class="w-full py-2.5 px-4 rounded-xl text-sm font-semibold transition-all duration-200 cursor-pointer"
          :class="
            plan.recommended
              ? 'pm-btn-gradient'
              : plan.code === 'YEAR'
                ? 'bg-slate-900 text-white hover:bg-slate-800 shadow-xs'
                : 'bg-white hover:bg-slate-50 text-slate-800 border border-slate-200 shadow-xs'
          "
          @click="openCheckoutModal(plan)"
        >
          {{ isMember ? `立即续费 ${plan.days} 天` : `立即开通 ${plan.days} 天` }}
        </button>
      </article>
    </section>

    <!-- 底部标准财务订阅与时长变动明细表 -->
    <section class="pm-glass-card pm-glass-static p-6 space-y-4">
      <div class="flex flex-wrap items-center justify-between gap-3">
        <div class="flex items-center gap-2">
          <CalendarClock class="w-5 h-5 text-sky-600" aria-hidden="true" />
          <h3 class="text-base font-bold text-slate-900">订阅与时长变动明细</h3>
        </div>
        <span class="px-2.5 py-0.5 rounded-full text-xs font-medium bg-slate-100 text-slate-600 tabular-nums">
          共 {{ logs.length }} 笔记录
        </span>
      </div>

      <div v-if="logs.length === 0" class="pm-glass-tile pm-glass-static py-10 text-center text-sm text-slate-500">
        暂无充值记录，选择上方任意订阅方案即可即时开通会员权益。
      </div>

      <div v-else class="overflow-x-auto">
        <table class="w-full text-left border-collapse text-sm">
          <thead>
            <tr class="border-b border-slate-200/80 text-xs text-slate-500 bg-slate-50/70">
              <th class="py-3 px-3.5 font-semibold rounded-l-lg">订单编号</th>
              <th class="py-3 px-3.5 font-semibold">订阅方案</th>
              <th class="py-3 px-3.5 font-semibold">变动时长</th>
              <th class="py-3 px-3.5 font-semibold">订单金额</th>
              <th class="py-3 px-3.5 font-semibold">生效后到期时间</th>
              <th class="py-3 px-3.5 font-semibold">状态</th>
              <th class="py-3 px-3.5 font-semibold text-right rounded-r-lg">创建时间</th>
            </tr>
          </thead>
          <tbody class="divide-y divide-slate-100">
            <tr v-for="row in logs" :key="row.id" class="hover:bg-sky-50/40 transition-colors">
              <td class="py-3.5 px-3.5 font-mono text-xs text-slate-600">{{ row.orderNo }}</td>
              <td class="py-3.5 px-3.5 font-semibold text-slate-900">{{ row.planName }}</td>
              <td class="py-3.5 px-3.5 font-semibold text-sky-700 tabular-nums">+{{ row.addDays }} 天</td>
              <td class="py-3.5 px-3.5 font-medium text-slate-800 tabular-nums">¥{{ Number(row.amount).toFixed(2) }}</td>
              <td class="py-3.5 px-3.5 text-slate-600 tabular-nums">{{ row.afterEndTime }}</td>
              <td class="py-3.5 px-3.5">
                <span class="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-xs font-semibold bg-emerald-50 text-emerald-700 border border-emerald-200/70">
                  <CheckCircle2 class="w-3.5 h-3.5" aria-hidden="true" />
                  已生效
                </span>
              </td>
              <td class="py-3.5 px-3.5 text-right text-xs text-slate-500 tabular-nums">{{ row.createTime }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <!-- 弹窗 1：确认订阅收银台弹窗（对应图 11，克制收纳一枚“沙箱环境 · 免扣款”胶囊） -->
    <el-dialog
      v-model="payDialogVisible"
      title="确认订阅方案"
      width="440px"
      align-center
      destroy-on-close
    >
      <div v-if="selectedPlan" class="space-y-4">
        <div class="rounded-2xl bg-slate-50 border border-slate-200/80 p-4 space-y-2.5 text-sm">
          <div class="flex items-center justify-between">
            <span class="text-slate-500">已选方案</span>
            <span class="font-bold text-slate-900">{{ selectedPlan.name }}（+{{ selectedPlan.days }} 天）</span>
          </div>
          <div class="flex items-center justify-between">
            <span class="text-slate-500">订单金额</span>
            <div class="flex items-center gap-2">
              <span class="px-2 py-0.5 rounded-full text-[11px] font-medium bg-emerald-50 text-emerald-700 border border-emerald-200/80">
                沙箱环境 · 免扣款
              </span>
              <span class="font-bold text-sky-700 text-base tabular-nums">
                ¥{{ Number(selectedPlan.amount).toFixed(2) }}
              </span>
            </div>
          </div>
          <div class="flex items-center justify-between text-xs pt-2 border-t border-slate-200/70">
            <span class="text-slate-500">预计新到期时间</span>
            <span class="font-semibold text-teal-700 tabular-nums">{{ predictedEndTimeText }}</span>
          </div>
        </div>

        <!-- 扫码收银台展示区 -->
        <div class="flex flex-col items-center justify-center py-5 px-6 rounded-2xl bg-white border border-slate-200/80 space-y-2.5">
          <div class="w-36 h-36 rounded-2xl bg-slate-50 border border-slate-200/90 shadow-xs flex items-center justify-center relative">
            <QrCode class="w-28 h-28 text-slate-800 stroke-[1.5]" aria-hidden="true" />
            <span
              class="absolute px-2 py-0.5 rounded-md text-[10px] font-bold text-white shadow-xs"
              style="background: linear-gradient(135deg, #0284c7, #0d9488)"
            >
              扫码开通
            </span>
          </div>
          <p class="text-xs text-slate-500 text-center">
            确认订阅时长与到期时间无误后，点击下方按钮即时入账生效
          </p>
        </div>
      </div>

      <template #footer>
        <div class="flex items-center justify-end gap-2.5">
          <el-button @click="payDialogVisible = false">取消</el-button>
          <button
            type="button"
            class="pm-btn-gradient px-5 py-2 rounded-xl text-sm cursor-pointer disabled:opacity-60"
            :disabled="paying"
            @click="confirmCheckout"
          >
            {{ paying ? '正在处理...' : '确认支付开通' }}
          </button>
        </div>
      </template>
    </el-dialog>

    <!-- 弹窗 2：编辑个人资料弹窗（对应图 11） -->
    <el-dialog v-model="profileDialogVisible" title="编辑个人资料" width="420px" align-center>
      <el-form ref="profileFormRef" :model="profileForm" :rules="profileRules" label-position="top">
        <el-form-item label="会员昵称" prop="memberName">
          <el-input v-model="profileForm.memberName" placeholder="请输入 2-32 位会员昵称" />
        </el-form-item>
        <el-form-item label="联系方式（手机号或邮箱）" prop="contact">
          <el-input v-model="profileForm.contact" placeholder="请输入 11 位手机号或邮箱地址" />
        </el-form-item>
      </el-form>
      <template #footer>
        <div class="flex items-center justify-end gap-2.5">
          <el-button @click="profileDialogVisible = false">取消</el-button>
          <el-button type="primary" :loading="savingProfile" @click="handleSaveProfile">保存资料</el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>
