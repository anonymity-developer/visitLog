<script setup lang="ts">
import { onMounted, ref } from 'vue'

type ConnectionState = 'checking' | 'ready' | 'unavailable'

const healthPath = '/actuator/health'
const connection = ref<ConnectionState>('checking')

const statusCopy: Record<ConnectionState, { label: string; description: string }> = {
  checking: {
    label: '연결 확인 중',
    description: 'Spring Boot의 상태 응답을 기다리고 있어요.',
  },
  ready: {
    label: '연결 완료',
    description: '프런트엔드에서 백엔드 상태를 정상적으로 확인했어요.',
  },
  unavailable: {
    label: '연결 확인 필요',
    description: '백엔드가 시작됐는지 확인한 뒤 다시 시도해 주세요.',
  },
}

async function checkConnection() {
  connection.value = 'checking'

  try {
    const response = await fetch(healthPath, {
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

onMounted(checkConnection)
</script>

<template>
  <main class="shell">
    <header class="header">
      <span class="wordmark">VisitLog</span>
      <span class="environment">로컬 개발 환경</span>
    </header>

    <section class="intro" aria-labelledby="page-title">
      <h1 id="page-title">방문첩</h1>
      <p>사진으로 남긴 하루를 장소별 방문 기록으로 모아 보는 서비스예요.</p>
    </section>

    <section class="connection" aria-labelledby="connection-title">
      <div class="connection-heading">
        <div>
          <h2 id="connection-title">백엔드 연결</h2>
          <code>{{ healthPath }}</code>
        </div>
        <button type="button" :disabled="connection === 'checking'" @click="checkConnection">
          다시 확인
        </button>
      </div>

      <div class="status" role="status">
        <div class="status-label" :data-state="connection">
          <span class="status-dot" aria-hidden="true"></span>
          {{ statusCopy[connection].label }}
        </div>
        <p>{{ statusCopy[connection].description }}</p>
      </div>
    </section>
  </main>
</template>
