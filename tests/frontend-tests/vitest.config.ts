import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath, URL } from 'node:url'

/**
 * 独立前端测试配置：
 * 1. 单向只读映射 @ -> ../../frontend/src；
 * 2. 所有组件和测试从当前工程解析同一套依赖，避免跨目录加载多个 Vue 实例；
 * 3. 纯内存 jsdom 环境运行，不占用前端研发 3000 端口。
 */
export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('../../frontend/src', import.meta.url))
    },
    dedupe: ['vue', 'vue-router', 'pinia', 'element-plus', 'axios', 'lucide-vue-next', '@element-plus/icons-vue']
  },
  test: {
    pool: 'forks',
    environment: 'jsdom',
    globals: true,
    setupFiles: ['./unit/setup.ts'],
    include: ['unit/**/*.{test,spec}.{ts,tsx}'],
    teardownTimeout: 2000,
    server: {
      deps: {
        inline: ['@vue/test-utils', 'vue-router', 'pinia', 'element-plus', /@vueuse/]
      }
    }
  }
})
