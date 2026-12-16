import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { RouterView } from 'vue-router'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import { fetchCurrentUserApi, loginApi, logoutApi, registerApi } from '@/api/auth'
import { TOKEN_STORAGE_KEY } from '@/api/http'
import { useAuthStore } from '@/stores/auth'
import router from '@/router'

// 保留业务路由守卫、Pinia 和 Element Plus 的真实校验，仅替换接口响应。
vi.mock('@/api/auth')
vi.mock('@/api/meeting', () => ({ listMeetingsApi: vi.fn(async () => []) }))
vi.mock('@/api/system', () => ({ fetchSystemHealth: vi.fn(async () => ({ status: 'UP' })) }))

const profile = {
  id: 101, username: 'user_m1_01', memberName: '张测试', contact: '13800138001',
  userType: 0, remainingDays: 0, maxMeetingDurationSec: 180
}
const registration = {
  username: profile.username, memberName: profile.memberName, contact: profile.contact,
  password: 'Pulse123', confirmPassword: 'Pulse123'
}

enableAutoUnmount(afterEach)
beforeEach(() => {
  localStorage.clear()
  setActivePinia(createPinia())
  vi.mocked(fetchCurrentUserApi).mockResolvedValue(profile)
  vi.mocked(registerApi).mockResolvedValue(profile)
  vi.mocked(loginApi).mockResolvedValue({ token: 'test-login', user: profile })
})

afterEach(() => {
  ElMessage.closeAll()
  vi.restoreAllMocks()
  vi.clearAllMocks()
  localStorage.clear()
})

async function openPage(path = '/auth', expectedError?: Error) {
  await router.push(path)
  const page = mount(RouterView, {
    global: {
      plugins: [router, ElementPlus],
      // AuthView 将接口拒绝交给 Vue 处理，只接收指定的模拟异常。
      config: expectedError ? { errorHandler: err => { if (err !== expectedError) throw err } } : {}
    }
  })
  await flushPromises()
  return page
}

async function submitRegistration(values: Partial<typeof registration>, expectedError?: Error) {
  const page = await openPage('/auth', expectedError)
  await page.get('[role="tab"]:last-child').trigger('click')
  const data = { ...registration, ...values }
  const inputs = page.findAll('form input')
  expect(inputs).toHaveLength(5)
  const fields = [data.username, data.memberName, data.contact, data.password, data.confirmPassword]
  for (const [index, value] of fields.entries()) await inputs[index].setValue(value)
  await page.get('form').trigger('submit')
  await flushPromises()
  return page
}

describe('注册表单与自动登录', () => {
  it.each([
    ['M1-TC-01', 'abc', '13800138001', '123456'],
    ['M1-TC-02', 'user_01_'.repeat(4), 'qa.team@pulsemeet.cn', 'A'.repeat(32)]
  ])('%s、M1-TC-03/04、IT-01 合法边界注册后进入工作台', async (_, username, contact, password) => {
    const user = { ...profile, username, contact }
    vi.mocked(registerApi).mockResolvedValueOnce(user)
    vi.mocked(loginApi).mockResolvedValueOnce({ token: 'new-user', user })
    const page = await submitRegistration({ username, contact, password, confirmPassword: password })
    expect(registerApi).toHaveBeenCalledTimes(1)
    expect(registerApi).toHaveBeenCalledWith({ username, memberName: profile.memberName, contact, password })
    expect(loginApi).toHaveBeenCalledTimes(1)
    expect(loginApi).toHaveBeenCalledWith({ username, password })
    expect(vi.mocked(registerApi).mock.invocationCallOrder[0]).toBeLessThan(vi.mocked(loginApi).mock.invocationCallOrder[0])
    expect(router.currentRoute.value.path).toBe('/dashboard')
    expect(page.get('aside').text()).toContain(profile.memberName)
    expect(page.get('h1').text()).toContain('欢迎回来，张测试')
    expect(page.text()).toContain('普通用户')
  })

  const usernameError = '账号须为 3-32 位字母、数字或下划线'
  const passwordError = '密码长度须在 6-32 位之间'
  const nameError = '会员名称长度须在 2-32 位之间'
  const contactError = '请输入有效的 11 位手机号或邮箱地址'
  type InvalidField = [string, Partial<typeof registration>, string | RegExp]
  const invalidFields: InvalidField[] = [
    ...['ab', 'a'.repeat(33), 'user@01', '测试号', 'a b'].map<InvalidField>(username =>
      ['M1-TC-03', { username }, usernameError]),
    ...['12345', 'a'.repeat(33)].map<InvalidField>(password =>
      ['M1-TC-04', { password, confirmPassword: password }, passwordError]),
    ['M1-TC-04', { confirmPassword: 'Pulse124' }, '两次输入的密码不一致'],
    ['M1-TC-05', { memberName: '张' }, nameError],
    ['M1-TC-05', { memberName: '张'.repeat(33) }, nameError],
    ['M1-TC-05', { memberName: '   ' }, /会员名称/],
    ...['12345678901', '1380013800', 'bad-email@', '@test.com'].map<InvalidField>(contact =>
      ['M1-TC-05', { contact }, contactError])
  ]
  it.each(invalidFields)('%s 非法字段 %j 应在发送请求前拦截', async (_, values, message) => {
    const page = await submitRegistration(values)
    expect(registerApi).not.toHaveBeenCalled()
    expect(loginApi).not.toHaveBeenCalled()
    expect(router.currentRoute.value.path).toBe('/auth')
    // Element Plus 在校验结束后延时展示错误文本。
    await vi.waitFor(() => expect(page.findAll('.el-form-item__error').map(el => el.text()).join()).toMatch(message))
  })

  it('M1-TC-05 全空提交显示五项必填提示', async () => {
    const page = await submitRegistration({ username: '', memberName: '', contact: '', password: '', confirmPassword: '' })
    await vi.waitFor(() => expect(page.findAll('.el-form-item__error').map(el => el.text())).toEqual([
      '请输入登录账号', '请输入会员名称', '请输入手机号或邮箱', '请设置登录密码', '请再次确认密码'
    ]))
    expect(registerApi).not.toHaveBeenCalled()
  })

  it('M1-TC-06 服务端拒绝重复注册后，不继续登录，允许修改再提交', async () => {
    const duplicate = new Error('该账号已被注册，请更换其他账号')
    vi.mocked(registerApi).mockRejectedValueOnce(duplicate)
    const page = await submitRegistration({}, duplicate)
    expect(registerApi).toHaveBeenCalledTimes(1)
    expect(loginApi).not.toHaveBeenCalled()
    expect(router.currentRoute.value.path).toBe('/auth')
    expect(page.get('button[type="submit"]').attributes('disabled')).toBeUndefined()
  })
})

describe('登录表单、路由守卫与工作台', () => {
  it('M2-TC-02 登录失败后留在登录页，恢复提交按钮且无登录态', async () => {
    const rejected = new Error('账号或密码错误')
    vi.mocked(loginApi).mockRejectedValueOnce(rejected)
    const page = await openPage('/auth', rejected)
    await page.get('[autocomplete="username"]').setValue(profile.username)
    await page.get('[autocomplete="current-password"]').setValue('Wrong999')
    await page.get('form').trigger('submit')
    await flushPromises()
    expect(loginApi).toHaveBeenCalledTimes(1)
    expect(useAuthStore().isAuthenticated).toBe(false)
    expect(router.currentRoute.value.path).toBe('/auth')
    expect(page.get('button[type="submit"]').attributes('disabled')).toBeUndefined()
  })

  it('M2-TC-03 登录时两个必填项都为空，显示对应提示', async () => {
    const page = await openPage()
    await page.get('form').trigger('submit')
    await vi.waitFor(() => expect(page.findAll('.el-form-item__error').map(el => el.text())).toEqual([
      '请输入登录账号', '请输入登录密码'
    ]))
    expect(loginApi).not.toHaveBeenCalled()
    expect(router.currentRoute.value.path).toBe('/auth')
  })

  it.each(['/dashboard', '/meeting-room', '/recordings', '/minutes', '/membership'])(
    'M2-TC-04 未登录访问 %s 需保留目标页', async path => {
      await openPage(path)
      expect(router.currentRoute.value.path).toBe('/auth')
      expect(router.currentRoute.value.query.redirect).toBe(path)
      expect(fetchCurrentUserApi).not.toHaveBeenCalled()
    }
  )

  it.each([
    ['/auth', '/dashboard', '提交'],
    ['/dashboard?from=auth', '/dashboard?from=auth', '回车']
  ])('M2-TC-01/04 从 %s 登录后应转到 %s（%s）', async (from, target, action) => {
    const page = await openPage(from)
    await page.get('[autocomplete="username"]').setValue(' user_m1_01 ')
    const input = page.get('[autocomplete="current-password"]')
    await input.setValue('Pulse123')
    if (action === '提交') await page.get('form').trigger('submit')
    else await input.trigger('keyup.enter')
    await flushPromises()
    expect(loginApi).toHaveBeenCalledTimes(1)
    expect(loginApi).toHaveBeenCalledWith({ username: profile.username, password: 'Pulse123' })
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBe('test-login')
    expect(router.currentRoute.value.fullPath).toBe(target)
    expect(page.get('h1').text()).toContain(profile.memberName)
    expect(page.get('nav').text()).toContain('会员与权益')
    expect(page.text()).toContain('引擎就绪')
  })

  it('M2-TC-05 刷新时从本地恢复登录态，已登录访问认证页回到工作台', async () => {
    localStorage.setItem(TOKEN_STORAGE_KEY, 'test-login')
    const page = await openPage('/dashboard')
    expect(fetchCurrentUserApi).toHaveBeenCalledTimes(1)
    expect(useAuthStore().user).toEqual(profile)
    expect(page.get('h1').text()).toContain(profile.memberName)
    await router.push('/auth')
    expect(router.currentRoute.value.path).toBe('/dashboard')
    expect(loginApi).not.toHaveBeenCalled()
  })

  it('M2-TC-06 取消退出时保留当前页面和用户资料', async () => {
    localStorage.setItem(TOKEN_STORAGE_KEY, 'test-login')
    const page = await openPage('/dashboard')
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValueOnce('cancel')
    const logout = page.findAll('button').find(button => button.text().includes('安全退出登录'))
    expect(logout).toBeDefined()
    await logout!.trigger('click')
    await flushPromises()
    expect(confirm).toHaveBeenCalledTimes(1)
    expect(logoutApi).not.toHaveBeenCalled()
    expect(useAuthStore().user).toEqual(profile)
    expect(useAuthStore().isAuthenticated).toBe(true)
    expect(router.currentRoute.value.path).toBe('/dashboard')
  })
})
