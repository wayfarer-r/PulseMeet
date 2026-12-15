import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import ElementPlus, { ElMessage } from 'element-plus'
import { fetchCurrentUserApi, updateProfileApi } from '@/api/auth'
import {
  fetchMembershipPlansApi, fetchRechargeLogsApi, rechargeMembershipApi,
  type MembershipPlan, type RechargeLogItem
} from '@/api/membership'
import { useAuthStore, type UserProfile } from '@/stores/auth'
import MembershipView from '@/views/MembershipView.vue'

vi.mock('@/api/auth')
vi.mock('@/api/membership')

const profile: UserProfile = {
  id: 101, username: 'it_user_01', memberName: '联调测试员', contact: '13811112222',
  userType: 0, remainingDays: 0, maxMeetingDurationSec: 180,
  memberStartTime: null, memberEndTime: null
}
const plans: MembershipPlan[] = [
  { code: 'MONTH', name: '月度会员', days: 30, amount: 29, recommended: false },
  { code: 'QUARTER', name: '季度会员', days: 90, amount: 79, recommended: true },
  { code: 'YEAR', name: '年度会员', days: 120, amount: 199, recommended: false }
].map(plan => ({ ...plan, description: '', features: [] }))

enableAutoUnmount(afterEach)
beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date(2026, 0, 1, 10, 30))
  vi.mocked(fetchMembershipPlansApi).mockResolvedValue(plans)
  vi.mocked(fetchRechargeLogsApi).mockResolvedValue([])
  vi.mocked(fetchCurrentUserApi).mockResolvedValue(profile)
})

afterEach(() => {
  ElMessage.closeAll()
  vi.useRealTimers()
  vi.clearAllMocks()
  localStorage.clear()
})

async function openMembership() {
  const pinia = createPinia()
  const store = useAuthStore(pinia)
  store.setToken('test-member')
  const page = mount(MembershipView, { global: { plugins: [pinia, ElementPlus] } })
  await flushPromises()
  async function click(text: string) {
    const button = page.findAll('button').find(el => el.text() === text)
    if (!button) throw new Error('会员中心缺少按钮 ' + text)
    await button.trigger('click')
    await flushPromises()
  }
  return { page, store, click }
}

describe('会员卡片、模拟支付与资料编辑', () => {
  it('M4-TC-01、IT-03 初始用户时长、空流水与三档套餐渲染', async () => {
    const { page } = await openMembership()
    const summary = page.get('section').text()
    expect(summary).toContain('普通用户')
    expect(summary).toContain('尚未开通或已过期')
    expect(summary).toContain('剩余会员时长：0 天')
    expect(summary).toContain('3 分钟 / 场')
    expect(page.text()).toContain('暂无充值记录')
    const cards = page.findAll('article')
    expect(cards).toHaveLength(3)
    plans.forEach((plan, i) => {
      expect(cards[i].text()).toContain(plan.name)
      expect(cards[i].text()).toContain('¥' + plan.amount.toFixed(2))
      expect(cards[i].get('button').text()).toBe('立即开通 ' + plan.days + ' 天')
      expect(cards[i].text().includes('推荐方案')).toBe(plan.recommended)
    })
  })

  it('M4-TC-02 月度支付弹窗预览后取消，用户与流水保持不变', async () => {
    const { page, store, click } = await openMembership()
    await click('立即开通 30 天')
    const dialog = page.get('[role="dialog"]')
    expect(dialog.isVisible()).toBe(true)
    expect(dialog.text()).toContain('月度会员（+30 天）')
    expect(dialog.text()).toContain('¥29.00')
    expect(dialog.text()).toContain('2026-01-31 10:30')
    expect(dialog.find('svg[class*="lucide-qr-code"]').exists()).toBe(true)
    await click('取消')
    expect(dialog.isVisible()).toBe(false)
    expect(rechargeMembershipApi).not.toHaveBeenCalled()
    expect(store.user).toEqual(profile)
    expect(page.text()).toContain('暂无充值记录')
  })

  it.each([
    { plan: plans[0], afterEndTime: '2026-01-31 10:30:00' },
    { plan: plans[1], afterEndTime: '2026-04-01 10:30:00' },
    { plan: plans[2], afterEndTime: '2026-05-01 10:30:00' }
  ])('M4-TC-03、IT-03 首次开通 $plan.name 后即时更新权益与流水', async ({ plan, afterEndTime }) => {
    const { page, store, click } = await openMembership()
    const createTime = '2026-01-01 10:30:00'
    const log: RechargeLogItem = {
      id: 1, orderNo: '#PM-20260101-0001', planCode: plan.code, planName: plan.name,
      amount: plan.amount, addDays: plan.days, beforeEndTime: null, afterEndTime, createTime
    }
    const user = {
      ...profile, userType: 1, remainingDays: plan.days, maxMeetingDurationSec: 3600,
      memberStartTime: createTime, memberEndTime: afterEndTime
    }
    let completePayment!: () => void
    const pending = new Promise<void>(resolve => { completePayment = resolve })
    vi.mocked(rechargeMembershipApi).mockImplementationOnce(async () => {
      await pending
      return { log, user }
    })
    await click('立即开通 ' + plan.days + ' 天')
    const dialog = page.get('[role="dialog"]')
    expect(dialog.text()).toContain(afterEndTime.slice(0, 16))
    expect(rechargeMembershipApi).not.toHaveBeenCalled()
    await click('确认模拟支付')
    const processing = dialog.findAll('button').find(el => el.text() === '正在处理...')
    expect(processing?.element.disabled).toBe(true)
    expect(store.isMember).toBe(false)
    completePayment()
    await flushPromises()
    expect(rechargeMembershipApi).toHaveBeenCalledTimes(1)
    expect(rechargeMembershipApi).toHaveBeenCalledWith(plan.code)
    expect(dialog.isVisible()).toBe(false)
    expect(store.isMember).toBe(true)
    expect(store.user).toEqual(user)
    const summary = page.get('section').text()
    expect(summary).toContain('尊享会员')
    expect(summary).toContain('剩余会员时长：' + plan.days + ' 天')
    expect(summary).toContain('60 分钟 / 场')
    expect(page.findAll('tbody tr')).toHaveLength(1)
    expect(page.findAll('tbody td').map(cell => cell.text())).toEqual([
      log.orderNo, plan.name, '+' + plan.days + ' 天', '¥' + plan.amount.toFixed(2),
      afterEndTime, '已生效', createTime
    ])
  })

  it('M4-TC-04 有效期内续费年度会员，预览从原到期时间顺延 120 天', async () => {
    vi.mocked(fetchCurrentUserApi).mockResolvedValueOnce({
      ...profile, userType: 1, remainingDays: 15, maxMeetingDurationSec: 3600,
      memberStartTime: '2025-12-17 10:30:00', memberEndTime: '2026-01-16 10:30:00'
    })
    const { page, click } = await openMembership()
    await click('立即续费 120 天')
    expect(page.get('[role="dialog"]').text()).toContain('2026-05-16 10:30')
  })

  it('M4-TC-05 过期后开通季度会员，按当前日期预览而非旧到期日', async () => {
    vi.mocked(fetchCurrentUserApi).mockResolvedValueOnce({
      ...profile, memberStartTime: '2025-11-15 10:30:00', memberEndTime: '2025-12-15 10:30:00'
    })
    const { page, click } = await openMembership()
    await click('立即开通 90 天')
    expect(page.get('[role="dialog"]').text()).toContain('2026-04-01 10:30')
  })

  it('M1-TC-08、IT-02 拦截无效联系方式，修正保存后会员中心与 Pinia 同步', async () => {
    const { page, store, click } = await openMembership()
    const updated = { memberName: '联调组长', contact: 'leader@pulsemeet.cn' }
    vi.mocked(updateProfileApi).mockResolvedValueOnce({ ...profile, ...updated })
    await click('编辑资料')
    const dialog = page.findAll('[role="dialog"]').find(el => el.isVisible())!
    const [name, contact] = dialog.findAll('input')
    expect(name.element.value).toBe(profile.memberName)
    expect(contact.element.value).toBe(profile.contact)
    await name.setValue(updated.memberName)
    await contact.setValue('111')
    await click('保存资料')
    expect(updateProfileApi).not.toHaveBeenCalled()
    expect(store.user).toEqual(profile)
    await contact.setValue(updated.contact)
    await click('保存资料')
    expect(updateProfileApi).toHaveBeenCalledTimes(1)
    expect(updateProfileApi).toHaveBeenCalledWith(updated)
    expect(store.user).toMatchObject(updated)
    expect(page.get('h2').text()).toBe(updated.memberName)
    expect(page.get('section').text()).toContain(updated.contact)
    expect(dialog.isVisible()).toBe(false)
  })
})
