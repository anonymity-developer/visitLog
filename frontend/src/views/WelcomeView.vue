<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { errorMessage } from '../api/client'
import { useCurrentUser } from '../composables/useCurrentUser'

const NICKNAME_MAX = 20

const router = useRouter()
const { user, saveProfile, signOut } = useCurrentUser()

// Prefill the Kakao nickname; a placeholder handle ("kakao-123") means Kakao did not share one.
const initial = user.value?.nickname ?? ''
const nickname = ref(/^kakao-\d+$/.test(initial) ? '' : initial.slice(0, NICKNAME_MAX))
const termsAgreed = ref(false)
const busy = ref(false)
const failure = ref('')

const trimmed = computed(() => nickname.value.trim())
const missing = computed(() => [
  ...(trimmed.value ? [] : ['닉네임']),
  ...(termsAgreed.value ? [] : ['필수 약관 동의']),
])

async function submit() {
  if (missing.value.length || busy.value) return
  busy.value = true
  failure.value = ''
  try {
    await saveProfile({ nickname: trimmed.value, termsAgreed: true })
    await router.replace('/')
  } catch (error) {
    failure.value = errorMessage(error)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <form class="welcome" @submit.prevent="submit">
    <div>
      <p class="wordmark welcome-wordmark">VisitLog<span aria-hidden="true">.</span></p>
      <h1 class="welcome-title">반가워요!<br />시작하기 전에 몇 가지만 알려 주세요</h1>

      <label class="field welcome-field">
        <span>닉네임 <em class="optional">필수</em></span>
        <input v-model="nickname" :maxlength="NICKNAME_MAX" autocomplete="nickname" placeholder="앱에서 보일 이름" required />
        <small class="welcome-hint tnum">{{ trimmed.length }} / {{ NICKNAME_MAX }}</small>
      </label>

      <div class="consents" role="group" aria-label="동의 항목">
        <label class="consent">
          <input v-model="termsAgreed" type="checkbox" />
          <span class="consent-text">
            <strong><em class="optional">필수</em> 서비스 이용약관과 개인정보 수집·이용에 동의해요</strong>
            <small>카카오 회원 번호, 닉네임, 프로필 사진과 직접 올린 사진·기록을 서비스 제공에만 써요.</small>
            <small>
              검색과 일기 초안을 위해 사진 썸네일(위치 정보 제거)·장소명·메모와 검색어를 Google Gemini로 분석해요.
              동행인 이름은 보내지 않아요.
            </small>
          </span>
        </label>
      </div>
    </div>

    <div class="welcome-actions">
      <p v-if="failure" class="notice" data-kind="error" role="alert">{{ failure }}</p>
      <p v-else-if="missing.length" class="small muted">시작하려면 {{ missing.join(', ') }}이 필요해요.</p>
      <button type="submit" class="button button-primary button-block" :disabled="missing.length > 0 || busy">
        {{ busy ? '저장 중…' : '시작하기' }}
      </button>
      <button type="button" class="link-button welcome-out" :disabled="busy" @click="signOut">다른 계정으로 로그인</button>
    </div>
  </form>
</template>

<style scoped>
.welcome { display: flex; flex-direction: column; justify-content: space-between; gap: 32px; min-height: 100dvh; padding: 48px var(--gutter) 32px; }
.welcome-wordmark { margin: 0 0 24px; font-size: 22px; }
.welcome-title { margin: 0 0 32px; color: var(--text); font-size: 24px; font-weight: 800; line-height: 1.4; letter-spacing: -0.03em; }
.welcome-field { display: grid; gap: 8px; }
.welcome-hint { justify-self: end; color: var(--text-3); font-size: 13px; }
.consents { display: grid; gap: 12px; margin-top: 24px; }
.consent { display: flex; align-items: flex-start; gap: 12px; padding: 16px; border-radius: var(--r-card); background: var(--card); cursor: pointer; }
.consent input { flex: none; width: 20px; height: 20px; margin: 2px 0 0; accent-color: var(--primary); }
.consent-text { display: grid; gap: 6px; }
.consent-text strong { color: var(--text); font-size: 15px; font-weight: 700; line-height: 1.4; }
.consent-text small { color: var(--text-3); font-size: 13px; line-height: 1.5; }
.welcome-actions { display: grid; gap: 10px; }
.welcome-out { justify-self: center; color: var(--text-3); font-size: 14px; }
</style>
