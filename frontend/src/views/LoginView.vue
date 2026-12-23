<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getAuthConfig, KAKAO_LOGIN_URL } from '../api/auth'
import { errorMessage } from '../api/client'
import { useConfirm } from '../composables/useConfirm'
import { useCurrentUser } from '../composables/useCurrentUser'
import type { AuthConfig } from '../types/auth'

const route = useRoute()
const router = useRouter()
const { demoUsers, signInAsDemo } = useCurrentUser()
const { ask } = useConfirm()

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

function startNaver() {
  void ask({
    title: '네이버 로그인은 준비 중이에요',
    description: '지금은 카카오 로그인으로 시작해 주세요.',
    confirmLabel: '확인',
    danger: false,
    noticeOnly: true,
  })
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
    <div class="login-brand">
      <h1 class="wordmark login-wordmark">VisitLog<span aria-hidden="true">.</span></h1>
    </div>

    <div class="login-actions">
      <p v-if="loginError" class="notice" data-kind="error" role="alert">{{ loginError }}</p>
      <p v-if="loadError" class="notice" data-kind="error" role="alert">{{ loadError }}</p>

      <button v-if="config?.kakao" type="button" class="social social-kakao" :disabled="busy" @click="startKakao">
        <svg class="social-mark" viewBox="0 0 24 24" aria-hidden="true">
          <path d="M12 3.2c-5.3 0-9.6 3.4-9.6 7.6 0 2.7 1.8 5.1 4.5 6.4l-1 3.6c-.1.3.3.6.6.4l4.3-2.8c.4 0 .8.1 1.2.1 5.3 0 9.6-3.4 9.6-7.7S17.3 3.2 12 3.2z" />
        </svg>
        <span>카카오 로그인</span>
      </button>
      <p v-else-if="config && !config.kakao" class="login-note">카카오 로그인이 설정되지 않았어요.</p>

      <button type="button" class="social social-naver" :disabled="busy" @click="startNaver">
        <svg class="social-mark" viewBox="0 0 24 24" aria-hidden="true">
          <path d="M15.6 12.8 8.2 2.5H2.5v19h5.9V11.2l7.4 10.3h5.7v-19h-5.9z" />
        </svg>
        <span>네이버 로그인</span>
      </button>

      <div v-if="config?.demo" class="login-demo">
        <button v-for="demo in demoUsers" :key="demo.id" type="button" class="link-button" :disabled="busy"
          @click="enterDemo(demo.id)">
          {{ demo.label }}로 둘러보기
        </button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.login {
  display: grid;
  grid-template-rows: 1fr auto;
  min-height: 100dvh;
  padding: 20px var(--gutter) calc(28px + env(safe-area-inset-bottom, 0px));
  background: var(--bg);
}
.login-brand { display: grid; place-items: center; }
.login-wordmark { margin: 0; font-size: 44px; letter-spacing: -0.04em; }

.login-actions { display: grid; gap: 10px; }
.social {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  width: 100%;
  min-height: 54px;
  border: 0;
  border-radius: 12px;
  font: inherit;
  font-size: 16px;
  font-weight: 700;
  cursor: pointer;
}
.social:disabled { opacity: 0.6; cursor: default; }
.social-mark { width: 18px; height: 18px; }
/* Kakao design guide: #FEE500 container, black symbol, 85% black label. */
.social-kakao { background: #fee500; color: rgba(0, 0, 0, 0.85); }
.social-kakao .social-mark { fill: #000; }
/* Naver brand: #03C75A container, white N and label. */
.social-naver { background: #03c75a; color: #fff; }
.social-naver .social-mark { width: 15px; height: 15px; fill: #fff; }
.login-note { margin: 0; color: var(--text-3); font-size: 14px; text-align: center; }
.login-demo { display: flex; justify-content: center; gap: 16px; margin-top: 4px; }
.login-demo .link-button { color: var(--text-3); font-size: 13px; }
</style>
