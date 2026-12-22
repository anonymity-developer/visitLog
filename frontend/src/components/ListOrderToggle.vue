<script setup lang="ts">
const order = defineModel<'newest' | 'oldest'>({ required: true })
defineProps<{ ariaLabel?: string }>()
const options = [
  { value: 'newest', label: '최신순' },
  { value: 'oldest', label: '오래된순' },
] as const
</script>

<template>
  <div class="order-options" role="group" :aria-label="ariaLabel ?? '기록 정렬'">
    <button v-for="option in options" :key="option.value" type="button"
      :aria-pressed="order === option.value" @click="order = option.value">
      {{ option.label }}
    </button>
  </div>
</template>

<style scoped>
.order-options { display: inline-grid; grid-auto-flow: column; gap: 2px; width: fit-content; padding: 3px; border: 0; border-radius: 12px; background: var(--fill-strong); }
.order-options button { min-height: 32px; padding: 0 12px; border: 0; border-radius: 10px; background: transparent; color: var(--text-3); font: inherit; font-size: 13px; font-weight: 600; cursor: pointer; }
.order-options button[aria-pressed='true'] { background: var(--card); color: var(--text); box-shadow: 0 1px 3px rgba(2, 32, 71, .1); }
</style>
