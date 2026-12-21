<script setup lang="ts">
import { onMounted, ref } from 'vue'

type ConnectionState = 'checking' | 'ready' | 'unavailable'

const connection = ref<ConnectionState>('checking')

const labels: Record<ConnectionState, string> = {
  checking: '백엔드 확인 중',
  ready: '백엔드 연결됨',
  unavailable: '백엔드 연결 안 됨',
}

async function check() {
  connection.value = 'checking'
  try {
    const response = await fetch('/actuator/health', {
      headers: { Accept: 'application/json' },
      cache: 'no-store',
      signal: AbortSignal.timeout(5000),
    })
    const health = (await response.json()) as { status?: string } | null
    connection.value = response.ok && health?.status === 'UP' ? 'ready' : 'unavailable'
  } catch {
    connection.value = 'unavailable'
  }
}

onMounted(check)
</script>

<template>
  <button
    type="button"
    class="health"
    :data-state="connection"
    :disabled="connection === 'checking'"
    title="눌러서 다시 확인"
    @click="check"
  >
    <span class="status-dot" aria-hidden="true"></span>
    <span role="status">{{ labels[connection] }}</span>
  </button>
</template>
