<script setup lang="ts">
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, Layers } from 'lucide-vue-next'

const route = useRoute()
const router = useRouter()
</script>

<template>
  <div class="max-w-3xl mx-auto">
    <div class="pm-glass-card p-8 text-center space-y-4">
      <div class="w-12 h-12 rounded-2xl bg-sky-100 text-sky-700 flex items-center justify-center mx-auto">
        <Layers class="w-6 h-6" aria-hidden="true" />
      </div>
      <h2 class="text-xl font-bold text-slate-900">{{ route.meta.title }}</h2>
      <p class="text-sm text-slate-600 max-w-md mx-auto">
        {{ route.meta.stageHint || '该模块路由与布局壳已就绪，将在下一开发阶段完整交付。' }}
      </p>
      <div class="pt-2">
        <button
          type="button"
          class="pm-btn-gradient px-4 py-2 rounded-xl text-sm inline-flex items-center gap-2 cursor-pointer"
          @click="router.push('/dashboard')"
        >
          <ArrowLeft class="w-4 h-4" aria-hidden="true" />
          <span>返回工作台概览</span>
        </button>
      </div>
    </div>
  </div>
</template>
