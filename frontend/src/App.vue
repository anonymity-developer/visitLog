<script setup lang="ts">
import { useWindowScroll } from '@vueuse/core'
import { CalendarDays, ChevronLeft, House, MapPinned, Plus, Search, UserRound } from 'lucide-vue-next'
import { computed } from 'vue'
import { RouterLink, RouterView, useRoute, useRouter } from 'vue-router'
import AppToast from './components/ui/AppToast.vue'
import ConfirmDialog from './components/ui/ConfirmDialog.vue'
import { useCurrentUser } from './composables/useCurrentUser'
import { useDaysCalendar } from './composables/useDaysCalendar'

const { userId, users, setUser } = useCurrentUser()
const route = useRoute()
const router = useRouter()
const { y } = useWindowScroll()

const TAB_ROUTES = ['home', 'places', 'days', 'journals', 'upload']
const isTab = computed(() => TAB_ROUTES.includes(String(route.name)))
const isMap = computed(() => route.name === 'places' && route.query.view === 'map')
/** Search sits in the app bar of the Places and Days tabs; Home has its own search field. */
const showSearch = computed(() => route.name === 'places' || route.name === 'days')
const daysCalendar = useDaysCalendar()
const userLabel = computed(() => users.find((user) => user.id === userId.value)?.label ?? '')

function onUserChange(event: Event) {
  setUser(Number((event.target as HTMLSelectElement).value))
}

function goBack() {
  // history.state.back is set by vue-router when there is an in-app page to return to.
  if (window.history.state?.back) router.back()
  else void router.push(route.name === 'day' ? '/days' : route.name === 'place' ? '/places' : route.name === 'visit' ? '/places' : '/')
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
        <button v-if="route.name === 'days'" type="button" class="appbar-icon press" aria-label="날짜로 가기" title="날짜로 가기"
          aria-haspopup="dialog" @click="daysCalendar = true">
          <CalendarDays :size="21" aria-hidden="true" />
        </button>
        <RouterLink v-if="showSearch" to="/search" class="appbar-icon press" aria-label="검색" title="검색">
          <Search :size="21" aria-hidden="true" />
        </RouterLink>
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
      <RouterLink to="/" class="tab" exact-active-class="is-active" aria-label="홈">
        <House :size="24" aria-hidden="true" />Home
      </RouterLink>
      <RouterLink to="/places" class="tab" active-class="is-active" aria-label="장소" :class="{ 'is-active': route.name === 'place' }">
        <MapPinned :size="24" aria-hidden="true" />Places
      </RouterLink>
      <RouterLink to="/days" class="tab" active-class="is-active" aria-label="하루" :class="{ 'is-active': route.name === 'journals' || route.name === 'day' }">
        <CalendarDays :size="24" aria-hidden="true" />Days
      </RouterLink>
      <RouterLink to="/upload" class="tab tab-upload" active-class="is-active" aria-label="기록 남기기">
        <span class="tab-icon"><Plus :size="20" stroke-width="2.6" aria-hidden="true" /></span>Upload
      </RouterLink>
    </nav>

    <AppToast />
    <ConfirmDialog />
  </div>
</template>
