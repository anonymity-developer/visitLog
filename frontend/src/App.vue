<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { RouterLink, RouterView, useRoute } from 'vue-router'
import HealthBadge from './components/HealthBadge.vue'
import { headerReveal } from './composables/useHeaderReveal'
import { useCurrentUser } from './composables/useCurrentUser'

const { userId, users, setUser } = useCurrentUser()
const route = useRoute()
const isHome = computed(() => route.name === 'home')
const siteHeader = ref<HTMLElement>()
let observer: ResizeObserver | undefined

function onUserChange(event: Event) {
  setUser(Number((event.target as HTMLSelectElement).value))
}

// Sticky bars and anchor jumps keep clear of the fixed header through --header-h.
onMounted(() => {
  observer = new ResizeObserver(([entry]) => {
    const height = entry.target.getBoundingClientRect().height
    document.documentElement.style.setProperty('--header-h', `${Math.ceil(height)}px`)
  })
  if (siteHeader.value) observer.observe(siteHeader.value)
})
onBeforeUnmount(() => observer?.disconnect())
</script>

<template>
  <div class="app" :class="{ 'app--home': isHome }">
    <header
      ref="siteHeader"
      class="site-header"
      :class="{ 'is-hidden': headerReveal === 0 }"
      :style="headerReveal < 1 ? { opacity: headerReveal } : undefined"
    >
      <div class="header">
        <RouterLink to="/" class="wordmark" aria-label="VisitLog 홈">VisitLog<span aria-hidden="true">.</span></RouterLink>
        <nav class="nav" aria-label="주요 화면">
          <RouterLink to="/" class="nav-link" exact-active-class="is-active">기록장</RouterLink>
          <RouterLink to="/timeline" class="nav-link" active-class="is-active">타임라인</RouterLink>
          <RouterLink to="/map" class="nav-link" active-class="is-active">지도</RouterLink>
        </nav>
        <RouterLink to="/upload" class="button button-primary header-upload">사진 올리기</RouterLink>
        <label class="user-switch">
          <span class="sr-only">현재 사용자</span>
          <select :value="userId" @change="onUserChange">
            <option v-for="user in users" :key="user.id" :value="user.id">{{ user.label }}</option>
          </select>
        </label>
      </div>
    </header>

    <div class="shell">
      <main class="main">
        <!-- Changing the user or record ends the previous screen and its data requests. -->
        <RouterView :key="`${userId}:${$route.path}`" />
      </main>

      <footer class="footer">
        <HealthBadge />
        <span>사진과 방문 기록은 선택한 데모 사용자에게만 보여요.</span>
      </footer>
    </div>
  </div>
</template>
