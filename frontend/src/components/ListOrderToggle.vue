<script setup lang="ts">
const order = defineModel<'newest' | 'oldest'>({ required: true })
defineProps<{ ariaLabel?: string }>()
</script>

<template>
  <!-- One compact button: ▼ newest first, ▲ oldest first. -->
  <button type="button" class="order-toggle" :aria-label="`${ariaLabel ?? '정렬'}: ${order === 'newest' ? '최신순' : '오래된순'}, 눌러서 바꾸기`"
    @click="order = order === 'newest' ? 'oldest' : 'newest'">
    <span class="order-arrow" aria-hidden="true">{{ order === 'newest' ? '▼' : '▲' }}</span>
    {{ order === 'newest' ? '최신순' : '오래된순' }}
  </button>
</template>

<style scoped>
.order-toggle {
  display: inline-flex; flex: none; align-items: center; gap: 4px; min-height: 36px; padding: 0 6px;
  border: 0; background: transparent; color: var(--text-2); font: inherit; font-size: 13px; font-weight: 600;
  white-space: nowrap; cursor: pointer;
}
.order-arrow { font-size: 10px; color: var(--text-3); }
</style>
