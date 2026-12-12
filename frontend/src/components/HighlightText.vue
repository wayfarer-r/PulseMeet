<script setup lang="ts">
import { computed } from 'vue'
import { splitHighlightParts } from '@/utils/highlight'

const props = defineProps<{
  text?: string | null
  keyword?: string | null
}>()

const parts = computed(() => splitHighlightParts(props.text, props.keyword))
</script>

<template>
  <span>
    <template v-for="(part, idx) in parts" :key="idx">
      <mark v-if="part.matched" class="pm-highlight">{{ part.text }}</mark>
      <template v-else>{{ part.text }}</template>
    </template>
  </span>
</template>
