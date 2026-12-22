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
.order-options {
  display: inline-flex;
  width: fit-content;
  align-items: center;
  gap: 0.15rem;
  padding: 0.2rem;
  border: 1px solid var(--line);
  border-radius: 0.8rem;
  background: var(--surface-soft, #f6f1e9);
}

.order-options button {
  min-height: 2.75rem;
  padding: 0.35rem 0.75rem;
  border: 0;
  border-radius: 0.55rem;
  background: transparent;
  color: var(--muted);
  font-size: 0.9rem;
  cursor: pointer;
}

.order-options button[aria-pressed='true'] {
  background: var(--surface, white);
  color: var(--ink, #242421);
  font-weight: 700;
  box-shadow: 0 1px 3px #0002;
}
</style>
