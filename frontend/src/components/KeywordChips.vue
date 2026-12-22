<script setup lang="ts">
import { computed } from 'vue'
import { keywordFor, type KeywordSource } from '../types/keywords'

const props = defineProps<{
  items: ReadonlyArray<{ code: string; source?: KeywordSource }>
  limit?: number
  /** Mark keywords the AI picked with a small sparkle. */
  marker?: boolean
}>()

const shown = computed(() =>
  props.items.slice(0, props.limit ?? props.items.length).flatMap((item) => {
    const keyword = keywordFor(item.code)
    return keyword ? [{ ...keyword, source: item.source }] : []
  }),
)
</script>

<template>
  <span v-if="shown.length" class="kw-chips">
    <span v-for="keyword in shown" :key="keyword.code" class="kw-chip">
      <span aria-hidden="true">{{ keyword.icon }}</span>{{ keyword.label }}
      <template v-if="marker && keyword.source === 'AI'">
        <span class="kw-ai" aria-hidden="true" title="AI가 고른 키워드">✨</span>
        <span class="sr-only">(AI 추천)</span>
      </template>
    </span>
  </span>
</template>
