import { createRouter, createWebHistory } from 'vue-router'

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
    { path: '/', name: 'home', component: () => import('./views/HomeView.vue'), meta: { title: 'Home' } },
    { path: '/upload', name: 'upload', component: () => import('./views/UploadView.vue'), meta: { title: '기록 남기기' } },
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
    // The Days feed replaces the timeline in the next step; until then /days shows it.
    { path: '/days', name: 'days', component: () => import('./views/DaysView.vue'), meta: { title: 'Days' } },
    { path: '/timeline', redirect: '/days' },
    { path: '/journal', name: 'journals', component: () => import('./views/JournalListView.vue'), meta: { title: '일기' } },
    { path: '/journal/write', redirect: () => ({ name: 'day', params: { localDate: todayInKorea() }, query: { write: '1' } }) },
    {
      path: '/days/:localDate(\\d{4}-\\d{2}-\\d{2})',
      name: 'day',
      component: () => import('./views/DayView.vue'),
      props: true,
      meta: { title: '하루' },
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

router.afterEach((to) => {
  const title = typeof to.meta.title === 'string' ? to.meta.title : ''
  document.title = title ? `${title} | VisitLog` : 'VisitLog'
})
