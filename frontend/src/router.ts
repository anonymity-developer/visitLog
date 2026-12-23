import { createRouter, createWebHistory } from 'vue-router'
import { loadCurrentUser, setSignedOutHandler, useCurrentUser } from './composables/useCurrentUser'

function todayInKorea() {
  return new Intl.DateTimeFormat('sv-SE', {
    timeZone: 'Asia/Seoul',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).format(new Date())
}

export const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/welcome', name: 'welcome', component: () => import('./views/WelcomeView.vue'), meta: { title: '시작하기' } },
    { path: '/login', name: 'login', component: () => import('./views/LoginView.vue'), meta: { title: '로그인', public: true } },
    { path: '/', name: 'home', component: () => import('./views/HomeView.vue'), meta: { title: 'Home' } },
    { path: '/upload', name: 'upload', component: () => import('./views/UploadView.vue'), meta: { title: '사진 올리기' } },
    {
      path: '/uploads/:batchId(\\d+)',
      name: 'drafts',
      component: () => import('./views/DraftsView.vue'),
      props: (route) => ({ batchId: Number(route.params.batchId) }),
      meta: { title: '기록 초안' },
    },
    { path: '/search', name: 'search', component: () => import('./views/SearchView.vue'), meta: { title: '검색' } },
    { path: '/places', name: 'places', component: () => import('./views/PlacesView.vue'), meta: { title: 'Places' } },
    {
      path: '/places/:placeId(\\d+)',
      name: 'place',
      component: () => import('./views/PlaceView.vue'),
      props: (route) => ({ placeId: Number(route.params.placeId) }),
      meta: { title: '장소' },
    },
    // Days (dates with visits or a journal) replaced the timeline and the journal list; old links still land there.
    { path: '/days', name: 'days', component: () => import('./views/DaysView.vue'), meta: { title: 'Days' } },
    { path: '/timeline', redirect: '/days' },
    { path: '/journal', redirect: '/days' },
    { path: '/journal/write', redirect: () => ({ name: 'day', params: { localDate: todayInKorea() }, query: { write: '1' } }) },
    {
      path: '/days/:localDate(\\d{4}-\\d{2}-\\d{2})',
      name: 'day',
      component: () => import('./views/DayView.vue'),
      props: true,
      meta: { title: '하루 상세' },
    },
    { path: '/map', redirect: { path: '/places', query: { view: 'map' } } },
    {
      path: '/visits/:visitId(\\d+)',
      name: 'visit',
      component: () => import('./views/VisitDetailView.vue'),
      props: (route) => ({ visitId: Number(route.params.visitId) }),
      meta: { title: '기록 상세' },
    },
    { path: '/:pathMatch(.*)*', name: 'not-found', component: () => import('./views/NotFoundView.vue'), meta: { title: '없는 페이지' } },
  ],
  scrollBehavior: (to) => to.hash ? { el: to.hash } : { top: 0 },
})

// Every screen except the login page needs a signed-in user (Kakao session, or a demo user where allowed).
router.beforeEach(async (to) => {
  const { isSignedIn, needsOnboarding } = useCurrentUser()
  if (!isSignedIn.value) {
    try {
      await loadCurrentUser()
    } catch {
      // Server unreachable: let the screen load and show its own error.
      return true
    }
  }
  if (to.meta.public) return isSignedIn.value && to.name === 'login' ? { path: '/' } : true
  if (!isSignedIn.value) return { name: 'login', query: to.fullPath === '/' ? {} : { next: to.fullPath } }
  // A new member chooses a nickname and agrees to the terms before using the app.
  if (needsOnboarding.value && to.name !== 'welcome') return { name: 'welcome' }
  if (!needsOnboarding.value && to.name === 'welcome') return { path: '/' }
  return true
})

setSignedOutHandler(() => {
  const current = router.currentRoute.value
  if (current.name !== 'login') void router.replace({ name: 'login' })
})

router.afterEach((to) => {
  const title = typeof to.meta.title === 'string' ? to.meta.title : ''
  document.title = title ? `${title} | VisitLog` : 'VisitLog'
})
