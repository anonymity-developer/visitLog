<script setup lang="ts">
import { useWindowScroll } from '@vueuse/core'
import { BookHeart, CalendarDays, ChevronLeft, House, Map as MapIcon, Plus, UserRound } from 'lucide-vue-next'
import { computed } from 'vue'
import { RouterLink, RouterView, useRoute, useRouter } from 'vue-router'
import HealthBadge from './components/HealthBadge.vue'
import AppToast from './components/ui/AppToast.vue'
import { useCurrentUser } from './composables/useCurrentUser'

const { userId, users, setUser } = useCurrentUser()
const route = useRoute()
const router = useRouter()
const { y } = useWindowScroll()

const TAB_ROUTES = ['home', 'timeline', 'journals', 'map', 'upload']
const isTab = computed(() => TAB_ROUTES.includes(String(route.name)))
const isMap = computed(() => route.name === 'map')
const userLabel = computed(() => users.find((user) => user.id === userId.value)?.label ?? '')

function onUserChange(event: Event) {
  setUser(Number((event.target as HTMLSelectElement).value))
}

function goBack() {
  // history.state.back is set by vue-router when there is an in-app page to return to.
  if (window.history.state?.back) router.back()
  else void router.push(route.name === 'day' ? '/journal' : route.name === 'visit' ? '/timeline' : '/')
}
</script>

<template>
  <div class="shell">
    <header v-if="!isMap" class="appbar" :class="{ 'is-scrolled': y > 4 }">
      <template v-if="isTab">
        <RouterLink to="/" class="wordmark" aria-label="VisitLog 홈">VisitLog<span aria-hidden="true">.</span></RouterLink>
      </template>
      <template v-else>
        <button type="button" class="appbar-back" aria-label="뒤로 가기" @click="goBack">
          <ChevronLeft :size="26" aria-hidden="true" />
        </button>
        <p class="appbar-title">{{ route.meta.title }}</p>
      </template>
      <div class="appbar-actions">
        <HealthBadge v-if="route.name === 'home'" />
        <label class="user-pill">
          <span class="avatar"><UserRound :size="15" aria-hidden="true" /></span>
          <span>{{ userLabel }}</span>
          <span class="sr-only">현재 사용자 바꾸기</span>
          <select :value="userId" @change="onUserChange">
            <option v-for="user in users" :key="user.id" :value="user.id">{{ user.label }}</option>
          </select>
        </label>
      </div>
    </header>

    <main class="main" :class="{ 'is-flush': isMap }">
      <!-- Changing the user or record ends the previous screen and its data requests. -->
      <RouterView :key="`${userId}:${$route.path}`" />
    </main>

    <nav class="tabbar" aria-label="주요 화면">
      <RouterLink to="/" class="tab" exact-active-class="is-active">
        <House :size="24" aria-hidden="true" />기록장
      </RouterLink>
      <RouterLink to="/timeline" class="tab" active-class="is-active">
        <CalendarDays :size="24" aria-hidden="true" />타임라인
      </RouterLink>
      <RouterLink to="/journal" class="tab" active-class="is-active" :class="{ 'is-active': route.name === 'day' }">
        <BookHeart :size="24" aria-hidden="true" />일기
      </RouterLink>
      <RouterLink to="/map" class="tab" active-class="is-active">
        <MapIcon :size="24" aria-hidden="true" />지도
      </RouterLink>
      <RouterLink to="/upload" class="tab tab-upload" active-class="is-active">
        <span class="tab-icon"><Plus :size="20" stroke-width="2.6" aria-hidden="true" /></span>올리기
      </RouterLink>
    </nav>

    <AppToast />
  </div>
</template>
