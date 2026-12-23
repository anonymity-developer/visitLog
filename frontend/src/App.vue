<script setup lang="ts">
import { useWindowScroll } from '@vueuse/core'
import { CalendarDays, ChevronLeft, House, MapPinned, Plus, Search, UserRound } from 'lucide-vue-next'
import { computed, ref } from 'vue'
import { RouterLink, RouterView, useRoute, useRouter } from 'vue-router'
import AppToast from './components/ui/AppToast.vue'
import ConfirmDialog from './components/ui/ConfirmDialog.vue'
import CreateSheet from './components/CreateSheet.vue'
import { useConfirm } from './composables/useConfirm'
import { useCurrentUser } from './composables/useCurrentUser'
import { useToast } from './composables/useToast'

const { user, userId, signOut } = useCurrentUser()
const { ask } = useConfirm()
const toast = useToast()
const route = useRoute()
const router = useRouter()
const { y } = useWindowScroll()

const TAB_ROUTES = ['home', 'places', 'days', 'upload']
const isTab = computed(() => TAB_ROUTES.includes(String(route.name)))
const isMap = computed(() => route.name === 'places' && route.query.view === 'map')
/** Search sits in the app bar of the Places and Days tabs; Home has its own search field. */
const showSearch = computed(() => route.name === 'places' || route.name === 'days')
const creating = ref(false)
/** The login page fills the screen without the app bar and tab bar. */
const bare = computed(() => route.name === 'login' || route.name === 'welcome')

async function confirmSignOut() {
  const ok = await ask({ title: '로그아웃할까요?', confirmLabel: '로그아웃', danger: false })
  if (!ok) return
  try {
    await signOut()
  } catch {
    toast.show('로그아웃하지 못했어요. 다시 시도해 주세요.', 'error')
  }
}

function goBack() {
  // history.state.back is set by vue-router when there is an in-app page to return to.
  if (window.history.state?.back) router.back()
  else void router.push(route.name === 'day' ? '/days' : route.name === 'place' ? '/places' : route.name === 'visit' ? '/places' : '/')
}
</script>

<template>
  <main v-if="bare" class="shell main is-flush">
    <RouterView />
    <AppToast />
    <ConfirmDialog />
  </main>
  <div v-else class="shell">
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
        <RouterLink v-if="showSearch" to="/search" class="appbar-icon press" aria-label="검색" title="검색">
          <Search :size="21" aria-hidden="true" />
        </RouterLink>
        <button v-if="user" type="button" class="user-pill" :title="`${user.nickname} · 로그아웃`" @click="confirmSignOut">
          <img v-if="user.profileImageUrl" class="avatar" :src="user.profileImageUrl" alt="" referrerpolicy="no-referrer" />
          <span v-else class="avatar"><UserRound :size="15" aria-hidden="true" /></span>
          <span class="user-name">{{ user.nickname }}</span>
          <span class="sr-only">로그아웃</span>
        </button>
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
      <RouterLink to="/days" class="tab" active-class="is-active" aria-label="하루" :class="{ 'is-active': route.name === 'day' }">
        <CalendarDays :size="24" aria-hidden="true" />Days
      </RouterLink>
      <button type="button" class="tab tab-upload" :class="{ 'is-active': route.name === 'upload' }" aria-label="사진 올리기"
        aria-haspopup="dialog" @click="creating = true">
        <span class="tab-icon"><Plus :size="20" stroke-width="2.6" aria-hidden="true" /></span>Upload
      </button>
    </nav>

    <CreateSheet v-model:open="creating" />
    <AppToast />
    <ConfirmDialog />
  </div>
</template>
