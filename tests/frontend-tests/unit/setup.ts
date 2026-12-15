/**
 * Vitest 测试环境初始化（解决 Node 22+ 实验性 globalThis.localStorage 未传 --localstorage-file 时为 undefined 的问题）
 */
const createMemoryStorage = (): Storage => {
  const store = new Map<string, string>()
  return {
    get length() {
      return store.size
    },
    clear() {
      store.clear()
    },
    getItem(key: string) {
      return store.has(key) ? store.get(key)! : null
    },
    key(index: number) {
      return Array.from(store.keys())[index] ?? null
    },
    removeItem(key: string) {
      store.delete(key)
    },
    setItem(key: string, value: string) {
      store.set(String(key), String(value))
    }
  }
}

const memStorage = createMemoryStorage()
Object.defineProperty(globalThis, 'localStorage', {
  value: memStorage,
  configurable: true,
  writable: true
})
if (typeof window !== 'undefined') {
  Object.defineProperty(window, 'localStorage', {
    value: memStorage,
    configurable: true,
    writable: true
  })
}
