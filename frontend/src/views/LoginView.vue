<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getAuthConfig, KAKAO_LOGIN_URL } from '../api/auth'
import { errorMessage } from '../api/client'
import { useCurrentUser } from '../composables/useCurrentUser'
import type { AuthConfig } from '../types/auth'

const route = useRoute()
const router = useRouter()
const { demoUsers, signInAsDemo } = useCurrentUser()

const config = ref<AuthConfig | null>(null)
const loadError = ref('')
const busy = ref(false)

// The server sends people back here with ?error= when Kakao login does not finish.
const ERRORS: Record<string, string> = {
  cancelled: '카카오 로그인을 취소했어요.',
  state: '로그인 요청이 만료됐어요. 다시 시도해 주세요.',
  kakao: '카카오에서 로그인 정보를 받지 못했어요. 잠시 후 다시 시도해 주세요.',
  disabled: '카카오 로그인이 아직 설정되지 않았어요.',
}
const loginError = computed(() => {
  const code = typeof route.query.error === 'string' ? route.query.error : ''
  return code ? (ERRORS[code] ?? '로그인하지 못했어요. 다시 시도해 주세요.') : ''
})

onMounted(async () => {
  try {
    config.value = await getAuthConfig()
  } catch (error) {
    loadError.value = errorMessage(error)
  }
})

function startKakao() {
  busy.value = true
  // Full-page navigation: the server redirects to Kakao and back, then sets the session cookie.
  window.location.assign(KAKAO_LOGIN_URL)
}

async function enterDemo(id: number) {
  busy.value = true
  try {
    await signInAsDemo(id)
    const next = typeof route.query.next === 'string' && route.query.next.startsWith('/') ? route.query.next : '/'
    await router.replace(next)
  } catch (error) {
    loadError.value = errorMessage(error)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section class="login">
    <div class="login-hero">
      <p class="wordmark login-wordmark">VisitLog<span aria-hidden="true">.</span></p>
      <h1 class="login-title">사진만 올리면<br />하루가 정리돼요</h1>
      <p class="login-sub">다녀온 곳과 그날의 마음을 한곳에 남겨 보세요.</p>
    </div>

    <div class="login-actions">
      <p v-if="loginError" class="notice" data-kind="error" role="alert">{{ loginError }}</p>
      <p v-if="loadError" class="notice" data-kind="error" role="alert">{{ loadError }}</p>

      <button v-if="config?.kakao" type="button" class="kakao-login" :disabled="busy" @click="startKakao">
        <svg class="kakao-symbol" viewBox="0 0 24 24" aria-hidden="true">
          <path d="M12 3.2c-5.3 0-9.6 3.4-9.6 7.6 0 2.7 1.8 5.1 4.5 6.4l-1 3.6c-.1.3.3.6.6.4l4.3-2.8c.4 0 .8.1 1.2.1 5.3 0 9.6-3.4 9.6-7.7S17.3 3.2 12 3.2z" />
        </svg>
        <span>카카오 로그인</span>
      </button>
      <p v-else-if="config && !config.kakao" class="login-note">
        카카오 로그인이 설정되지 않았어요. 관리자에게 문의해 주세요.
      </p>

      <div v-if="config?.demo" class="login-demo">
        <p class="login-note">개발용 데모 계정</p>
        <div class="login-demo-buttons">
          <button v-for="demo in demoUsers" :key="demo.id" type="button" class="button button-tonal"
            :disabled="busy" @click="enterDemo(demo.id)">
            {{ demo.label }}로 둘러보기
          </button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.login { display: flex; flex-direction: column; justify-content: space-between; min-height: calc(100dvh - 48px); padding: 48px var(--gutter) 32px; }
.login-hero { padding-top: 12vh; }
.login-wordmark { margin: 0 0 28px; font-size: 24px; }
.login-title { margin: 0; color: var(--text); font-size: 30px; font-weight: 800; line-height: 1.32; letter-spacing: -0.03em; }
.login-sub { margin: 14px 0 0; color: var(--text-2); font-size: 16px; }
.login-actions { display: flex; flex-direction: column; gap: 12px; }
/* Kakao login button per the Kakao design guide: #FEE500 container, black symbol, 85% black label. */
.kakao-login { display: flex; align-items: center; justify-content: center; gap: 8px; width: 100%; min-height: 54px; border: 0; border-radius: 12px; background: #fee500; color: rgba(0, 0, 0, 0.85); font: inherit; font-size: 16px; font-weight: 700; cursor: pointer; }
.kakao-login:disabled { opacity: 0.6; cursor: default; }
.kakao-symbol { width: 20px; height: 20px; fill: #000; }
.login-note { margin: 0; color: var(--text-3); font-size: 14px; text-align: center; }
.login-demo { display: flex; flex-direction: column; gap: 8px; margin-top: 8px; }
.login-demo-buttons { display: flex; gap: 8px; }
.login-demo-buttons .button { flex: 1; }
</style>
