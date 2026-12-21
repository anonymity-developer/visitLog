<script setup lang="ts">
import type { Notice } from '../types/ui'

defineProps<{ notice: Notice | null }>()
defineEmits<{ close: [] }>()
</script>

<template>
  <div v-if="notice" class="notice" :data-kind="notice.kind" :role="notice.kind === 'error' ? 'alert' : 'status'">
    <span>{{ notice.text }}</span>
    <button type="button" class="notice-close" aria-label="알림 닫기" @click="$emit('close')">닫기</button>
  </div>
</template>
