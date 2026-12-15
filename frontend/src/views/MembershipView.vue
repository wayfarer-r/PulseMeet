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
  QrCode,
  ShieldCheck,
  Sparkles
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

// 模拟支付弹窗状态
const payDialogVisible = ref(false)
const selectedPlan = ref<MembershipPlan | null>(null)
const paying = ref(false)

// 编辑资料弹窗状态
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
 * 预览充值后的新有效期截止日期（与后端策略保持一致）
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

function openMockPay(plan: MembershipPlan) {
  selectedPlan.value = plan
  payDialogVisible.value = true
}

async function confirmMockPay() {
  if (!selectedPlan.value) return
  paying.value = true
  try {
    const result = await rechargeMembershipApi(selectedPlan.value.code)
    authStore.setUser(result.user)
    logs.value = [result.log, ...logs.value]
    payDialogVisible.value = false
    ElMessage.success(`模拟支付成功！已开通${selectedPlan.value.name}（+${selectedPlan.value.days} 天）`)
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
    <!-- 顶部说明栏 -->
    <div class="flex flex-wrap items-center justify-between gap-3">
      <div>
        <h1 class="text-2xl font-bold text-slate-900">会员充值与权益管理</h1>
        <p class="text-sm text-slate-600 mt-1">支持站内模拟扫码直充，首次开通从当前起算，未过期续费自动顺延累加。</p>
      </div>
      <span class="inline-flex items-center gap-1.5 px-3.5 py-1.5 rounded-full text-xs font-medium bg-emerald-100/75 text-emerald-800 border border-white/80">
        <ShieldCheck class="w-4 h-4 text-emerald-600" aria-hidden="true" />
        站内模拟直充模式 · 无需真实扣款
      </span>
    </div>

    <!-- 用户当前会员状态总览卡 -->
    <section class="pm-glass-card pm-glass-static p-6 md:p-7 grid grid-cols-1 lg:grid-cols-12 gap-6 items-center">
      <div class="lg:col-span-6 flex items-center gap-4">
        <div
          class="w-16 h-16 rounded-2xl flex items-center justify-center text-2xl font-bold text-white shadow-md shrink-0"
          style="background: linear-gradient(135deg, #0ea5e9 0%, #0d9488 100%)"
        >
          {{ user?.memberName?.slice(0, 1) || '会' }}
        </div>
        <div class="min-w-0 space-y-1.5">
          <div class="flex flex-wrap items-center gap-2.5">
            <h2 class="text-xl font-bold text-slate-900 truncate">{{ user?.memberName || '-' }}</h2>
            <span
              class="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-xs font-semibold"
              :class="
                isMember
                  ? 'bg-sky-100/85 text-sky-800 border border-sky-200/80'
                  : 'bg-slate-100/85 text-slate-600 border border-slate-200/80'
              "
            >
              <Crown class="w-3.5 h-3.5" aria-hidden="true" />
              {{ isMember ? '尊享会员' : '普通用户' }}
            </span>
            <button
              type="button"
              class="inline-flex items-center gap-1 text-xs font-medium text-sky-700 hover:text-sky-900 cursor-pointer"
              @click="openProfileEdit"
            >
              <Edit3 class="w-3.5 h-3.5" aria-hidden="true" />
              编辑资料
            </button>
          </div>
          <div class="text-xs text-slate-500 flex flex-wrap items-center gap-x-4 gap-y-1">
            <span>账号：{{ user?.username || '-' }}</span>
            <span>联系方式：{{ user?.contact || '-' }}</span>
          </div>
          <div class="text-sm text-slate-700 tabular-nums">
            <span class="text-slate-500">当前有效期：</span>
            <span v-if="isMember" class="font-semibold text-slate-900">
              {{ formatDateOnly(user?.memberStartTime) }} 至 {{ formatDateOnly(user?.memberEndTime) }}
            </span>
            <span v-else class="text-slate-500">尚未开通或已过期</span>
          </div>
        </div>
      </div>

      <div class="lg:col-span-6 space-y-3.5">
        <div class="flex items-center justify-between text-sm">
          <span class="font-semibold text-slate-800 tabular-nums">
            剩余会员时长：{{ user?.remainingDays ?? 0 }} 天
          </span>
          <span class="text-xs font-semibold" :class="isMember ? 'text-emerald-700' : 'text-slate-500'">
            {{ isMember ? '会员权益生效中' : '普通基础版' }}
          </span>
        </div>

        <div class="h-2.5 w-full rounded-full bg-slate-200/70 overflow-hidden">
          <div
            class="h-full rounded-full transition-all duration-500"
            style="background: linear-gradient(90deg, #0ea5e9 0%, #0d9488 100%)"
            :style="{ width: `${remainingProgress}%` }"
          />
        </div>

        <div class="grid grid-cols-2 gap-3 pt-1">
          <div class="pm-glass-tile pm-glass-static px-4 py-3">
            <div class="text-xs text-slate-500 flex items-center gap-1.5">
              <Clock class="w-3.5 h-3.5 text-sky-600" aria-hidden="true" />
              单次会议倒计时上限
            </div>
            <div class="text-base font-bold text-slate-900 mt-1 tabular-nums">{{ maxMinutesText }}</div>
          </div>
          <div class="pm-glass-tile pm-glass-static px-4 py-3">
            <div class="text-xs text-slate-500 flex items-center gap-1.5">
              <Sparkles class="w-3.5 h-3.5 text-teal-600" aria-hidden="true" />
              AI 纪要与视频回溯
            </div>
            <div class="text-base font-bold text-slate-900 mt-1">
              {{ isMember ? '全功能优先通道' : '基础体验可用' }}
            </div>
          </div>
        </div>
      </div>
    </section>

    <!-- 三档会员套餐卡片（30 / 90 / 120 天） -->
    <section class="grid grid-cols-1 md:grid-cols-3 gap-5">
      <article
        v-for="plan in plans"
        :key="plan.code"
        class="pm-glass-card p-6 flex flex-col justify-between gap-6 relative"
        :class="plan.recommended ? '!border-sky-300/90 ring-1 ring-sky-200/70' : ''"
      >
        <span
          v-if="plan.recommended"
          class="absolute top-4 right-4 px-3 py-1 rounded-full text-xs font-semibold text-white shadow-sm"
          style="background: linear-gradient(135deg, #0ea5e9 0%, #0d9488 100%)"
        >
          推荐方案 · 性价比优选
        </span>

        <div class="space-y-4">
          <div>
            <div class="text-sm font-semibold text-slate-700">{{ plan.name }}</div>
            <div class="mt-2 flex items-baseline gap-2">
              <span class="text-4xl font-bold tracking-tight text-slate-900 tabular-nums">{{ plan.days }}</span>
              <span class="text-sm font-medium text-slate-600">天</span>
              <span class="ml-auto text-lg font-bold text-sky-700 tabular-nums">¥{{ Number(plan.amount).toFixed(2) }}</span>
            </div>
            <p class="text-xs text-slate-500 mt-2">{{ plan.description }}</p>
          </div>

          <ul class="space-y-2.5 pt-2 border-t border-white/70">
            <li
              v-for="feature in plan.features"
              :key="feature"
              class="flex items-start gap-2 text-xs sm:text-sm text-slate-700"
            >
              <Check class="w-4 h-4 text-teal-600 shrink-0 mt-0.5" aria-hidden="true" />
              <span>{{ feature }}</span>
            </li>
          </ul>
        </div>

        <button
          type="button"
          class="w-full py-2.5 rounded-xl text-sm font-semibold transition-all duration-200 cursor-pointer"
          :class="
            plan.recommended
              ? 'pm-btn-gradient'
              : plan.code === 'YEAR'
                ? 'bg-slate-900 text-white hover:bg-slate-800 shadow-sm'
                : 'bg-white/80 hover:bg-white text-slate-800 border border-slate-200/80 shadow-sm'
          "
          @click="openMockPay(plan)"
        >
          {{ isMember ? `立即续费 ${plan.days} 天` : `立即开通 ${plan.days} 天` }}
        </button>
      </article>
    </section>

    <!-- 历史充值记录表格 -->
    <section class="pm-glass-card pm-glass-static p-6 space-y-4">
      <div class="flex items-center justify-between gap-3">
        <div class="flex items-center gap-2">
          <CalendarClock class="w-5 h-5 text-sky-600" aria-hidden="true" />
          <h3 class="text-base font-bold text-slate-900">最近站内开通与时长变动记录</h3>
        </div>
        <span class="text-xs text-slate-500">提交模拟支付后即时更新会员结束时间</span>
      </div>

      <div v-if="logs.length === 0" class="pm-glass-tile pm-glass-static py-10 text-center text-sm text-slate-500">
        暂无充值记录，选择上方任意会员套餐即可体验站内模拟充值。
      </div>

      <div v-else class="overflow-x-auto">
        <table class="w-full text-left border-collapse text-sm">
          <thead>
            <tr class="border-b border-slate-200/70 text-xs text-slate-500">
              <th class="py-3 px-3 font-medium">记录编号</th>
              <th class="py-3 px-3 font-medium">会员方案</th>
              <th class="py-3 px-3 font-medium">充值天数</th>
              <th class="py-3 px-3 font-medium">模拟金额</th>
              <th class="py-3 px-3 font-medium">新到期时间</th>
              <th class="py-3 px-3 font-medium">状态</th>
              <th class="py-3 px-3 font-medium text-right">操作时间</th>
            </tr>
          </thead>
          <tbody class="divide-y divide-slate-200/50">
            <tr v-for="row in logs" :key="row.id" class="hover:bg-white/40 transition-colors">
              <td class="py-3.5 px-3 font-mono text-xs text-slate-700">{{ row.orderNo }}</td>
              <td class="py-3.5 px-3 font-semibold text-slate-900">{{ row.planName }}</td>
              <td class="py-3.5 px-3 font-semibold text-sky-700 tabular-nums">+{{ row.addDays }} 天</td>
              <td class="py-3.5 px-3 text-slate-700 tabular-nums">¥{{ Number(row.amount).toFixed(2) }}</td>
              <td class="py-3.5 px-3 text-slate-700 tabular-nums">{{ row.afterEndTime }}</td>
              <td class="py-3.5 px-3">
                <span class="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-xs font-medium bg-emerald-100/80 text-emerald-800">
                  <CheckCircle2 class="w-3.5 h-3.5" aria-hidden="true" />
                  已生效
                </span>
              </td>
              <td class="py-3.5 px-3 text-right text-xs text-slate-500 tabular-nums">{{ row.createTime }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <!-- 模拟支付二维码确认弹窗 -->
    <el-dialog
      v-model="payDialogVisible"
      title="站内模拟支付确认"
      width="440px"
      align-center
      destroy-on-close
    >
      <div v-if="selectedPlan" class="space-y-5">
        <div class="rounded-2xl bg-sky-50/80 border border-sky-100 p-4 space-y-2 text-sm">
          <div class="flex justify-between">
            <span class="text-slate-600">已选套餐</span>
            <span class="font-bold text-slate-900">{{ selectedPlan.name }}（+{{ selectedPlan.days }} 天）</span>
          </div>
          <div class="flex justify-between">
            <span class="text-slate-600">应付金额（模拟）</span>
            <span class="font-bold text-sky-700 text-base tabular-nums">¥{{ Number(selectedPlan.amount).toFixed(2) }}</span>
          </div>
          <div class="flex justify-between text-xs pt-1 border-t border-sky-200/60">
            <span class="text-slate-500">预计生效后新到期时间</span>
            <span class="font-semibold text-teal-700 tabular-nums">{{ predictedEndTimeText }}</span>
          </div>
        </div>

        <!-- 模拟二维码展示区 -->
        <div class="flex flex-col items-center justify-center py-4 px-6 rounded-2xl bg-slate-50 border border-slate-200/80 space-y-3">
          <div class="w-36 h-36 rounded-2xl bg-white border border-slate-200 shadow-sm flex items-center justify-center relative">
            <QrCode class="w-28 h-28 text-slate-800 stroke-[1.5]" aria-hidden="true" />
            <span
              class="absolute px-2 py-0.5 rounded-md text-[10px] font-bold text-white"
              style="background: linear-gradient(135deg, #0ea5e9, #0d9488)"
            >
              模拟支付
            </span>
          </div>
          <p class="text-xs text-slate-500 text-center">
            教学实训演示专用模拟二维码，无需真实微信/支付宝付款，点击下方按钮即可完成回调入账。
          </p>
        </div>
      </div>

      <template #footer>
        <div class="flex items-center justify-end gap-3">
          <el-button @click="payDialogVisible = false">取消</el-button>
          <button
            type="button"
            class="pm-btn-gradient px-5 py-2 rounded-xl text-sm cursor-pointer disabled:opacity-60"
            :disabled="paying"
            @click="confirmMockPay"
          >
            {{ paying ? '正在处理...' : '确认模拟支付' }}
          </button>
        </div>
      </template>
    </el-dialog>

    <!-- 编辑个人资料弹窗 -->
    <el-dialog v-model="profileDialogVisible" title="修改个人资料" width="420px" align-center>
      <el-form ref="profileFormRef" :model="profileForm" :rules="profileRules" label-position="top">
        <el-form-item label="会员名称 / 昵称" prop="memberName">
          <el-input v-model="profileForm.memberName" placeholder="请输入 2-32 位昵称" />
        </el-form-item>
        <el-form-item label="联系方式（手机号或邮箱）" prop="contact">
          <el-input v-model="profileForm.contact" placeholder="请输入 11 位手机号或邮箱" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="profileDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingProfile" @click="handleSaveProfile">保存资料</el-button>
      </template>
    </el-dialog>
  </div>
</template>
