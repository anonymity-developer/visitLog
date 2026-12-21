<script setup lang="ts">
defineProps<{
  kind: 'loading' | 'empty' | 'error'
  title: string
  description?: string
}>()

defineEmits<{ retry: [] }>()
</script>

<template>
  <div class="state" :data-kind="kind" :role="kind === 'error' ? 'alert' : 'status'">
    <span v-if="kind === 'loading'" class="spinner" aria-hidden="true"></span>
    <p class="state-title">{{ title }}</p>
    <p v-if="description" class="state-description">{{ description }}</p>
    <div class="state-actions">
      <button v-if="kind === 'error'" type="button" class="button" @click="$emit('retry')">다시 시도</button>
      <slot />
    </div>
  </div>
</template>
