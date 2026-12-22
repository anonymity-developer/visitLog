<script setup lang="ts">
import { CircleAlert, CircleCheck } from 'lucide-vue-next'
import { useToast } from '../../composables/useToast'

const { toasts, dismiss } = useToast()
</script>

<template>
  <div class="toast-host" role="status" aria-live="polite">
    <TransitionGroup name="toast">
      <div v-for="toast in toasts" :key="toast.id" class="toast" :data-kind="toast.kind" @click="dismiss(toast.id)">
        <CircleAlert v-if="toast.kind === 'error'" class="toast-icon" :size="20" aria-hidden="true" />
        <CircleCheck v-else class="toast-icon" :size="20" aria-hidden="true" />
        <span>{{ toast.text }}</span>
      </div>
    </TransitionGroup>
  </div>
</template>
