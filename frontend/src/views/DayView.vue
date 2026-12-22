<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { RouterLink, onBeforeRouteUpdate, useRouter } from 'vue-router'
import { errorMessage, isApiError } from '../api/client'
import { deleteJournal, getJournal, MOODS, saveJournal, type Journal, type Mood } from '../api/journals'
import { listVisits } from '../api/visits'
import DayPhotoCarousel from '../components/DayPhotoCarousel.vue'
import StateMessage from '../components/StateMessage.vue'
import WeatherLabel from '../components/WeatherLabel.vue'
import { formatLocalDate } from '../composables/useDateFilter'
import { useLeaveGuard } from '../composables/useLeaveGuard'
import { useVisitWeather, type VisitWeather } from '../composables/useVisitWeather'
import type { Visit } from '../types/api'

const props = defineProps<{ localDate: string }>()
const router = useRouter()
const selectedDate = ref(props.localDate)
const journal = ref<Journal | null>(null)
const visits = ref<Visit[]>([])
const locatedVisits = computed(() => visits.value.filter(({ place }) => place?.latitude != null && place.longitude != null))
const weather = useVisitWeather(() => locatedVisits.value.map(({ id }) => id))
const weatherAreas = computed(() => {
  const areas = new Map<string, { places: Map<number, string>; conditions: VisitWeather }>()
  for (const visit of locatedVisits.value) {
    const conditions = weather.value[visit.id]
    if (!conditions || !visit.place) continue
    const area = areas.get(conditions.areaKey) ?? { places: new Map<number, string>(), conditions }
    area.places.set(visit.place.id, visit.place.name)
    areas.set(conditions.areaKey, area)
  }
  return [...areas.entries()].map(([key, { places, conditions }]) => {
    const names = [...places.values()]
    return { key, name: names[0], otherPlaces: names.length - 1, conditions }
  })
})
const form = reactive<{ title: string; body: string; mood: Mood | null }>({ title: '', body: '', mood: null })
const state = ref<'loading' | 'ready' | 'error'>('loading')
const busy = ref<'save' | 'delete' | null>(null)
const notice = ref('')
const failure = ref('')
const conflict = ref(false)
let controller: AbortController | null = null

const dirty = computed(() =>
  form.title.trim() !== (journal.value?.title ?? '') ||
  form.body.trim() !== (journal.value?.body ?? '') ||
  form.mood !== (journal.value?.mood ?? null),
)
const hasContent = computed(() => form.title.trim() || form.body.trim() || form.mood)
function fill(record: Journal | null) {
  journal.value = record
  form.title = record?.title ?? ''
  form.body = record?.body ?? ''
  form.mood = record?.mood ?? null
}

async function load() {
  controller?.abort()
  controller = new AbortController()
  const signal = controller.signal
  state.value = 'loading'
  busy.value = null
  failure.value = ''
  conflict.value = false
  notice.value = ''
  const date = props.localDate
  try {
    const [day, records] = await Promise.all([
      getJournal(date, signal),
      listVisits({ from: date, to: date }, signal),
    ])
    if (signal.aborted) return
    fill(day)
    visits.value = records
    state.value = 'ready'
  } catch (error) {
    if (signal.aborted) return
    failure.value = errorMessage(error)
    state.value = 'error'
  }
}

async function persist(action: 'save' | 'delete') {
  if (busy.value || !controller) return
  if (action === 'save' && (!dirty.value || !hasContent.value)) return
  const current = journal.value
  if (action === 'delete' && (!current || !window.confirm('이 날 일기를 삭제할까요?'))) return
  const signal = controller.signal
  const date = props.localDate
  busy.value = action
  notice.value = ''
  failure.value = ''
  conflict.value = false
  try {
    if (action === 'delete' && current) {
      await deleteJournal(date, current.version, signal)
      if (signal.aborted) return
      fill(null)
      notice.value = '일기를 삭제했어요.'
    } else {
      const next = await saveJournal(date, {
        version: current?.version ?? null,
        title: form.title.trim() || null,
        body: form.body.trim() || null,
        mood: form.mood,
      }, signal)
      if (signal.aborted) return
      fill(next)
      notice.value = '하루 일기를 저장했어요.'
    }
  } catch (error) {
    if (signal.aborted) return
    conflict.value = isApiError(error, 'VERSION_CONFLICT', 'NOT_FOUND')
    failure.value = conflict.value
      ? '일기가 다른 곳에서 바뀌었어요. 작성한 내용은 화면에 남아 있어요.'
      : errorMessage(error)
  } finally {
    if (!signal.aborted) busy.value = null
  }
}

function windowConfirmReload() {
  return window.confirm('최신 일기를 불러오면 현재 작성 중인 내용이 사라져요. 다시 불러올까요?')
}

async function openDate() {
  if (!selectedDate.value || selectedDate.value === props.localDate) return
  const failure = await router.push({ name: 'day', params: { localDate: selectedDate.value } })
  if (failure) selectedDate.value = props.localDate
}

const leaveMessage = '저장하지 않은 일기 내용이 있어요. 화면을 이동할까요?'
useLeaveGuard(() => dirty.value, leaveMessage)
onBeforeRouteUpdate(() => !dirty.value || window.confirm(leaveMessage))
watch(() => props.localDate, (date) => {
  selectedDate.value = date
  void load()
}, { immediate: true })
onBeforeUnmount(() => controller?.abort())
</script>

<template>
  <section class="page-head">
    <p class="crumb"><RouterLink :to="{ name: 'journals' }">하루 일기</RouterLink> / {{ localDate }}</p>
    <div class="day-heading">
      <h1>{{ formatLocalDate(localDate) }}</h1>
      <form class="day-date" @submit.prevent="openDate">
        <label for="day-date">일기 날짜</label>
        <input id="day-date" v-model="selectedDate" type="date" min="1000-01-01" max="9999-12-31" required />
        <button type="submit" class="button button-small" :disabled="!selectedDate || selectedDate === localDate || busy !== null">
          날짜 열기
        </button>
      </form>
    </div>
  </section>

  <StateMessage v-if="state === 'loading'" kind="loading" title="하루 기록을 불러오는 중이에요" />
  <StateMessage v-else-if="state === 'error'" kind="error" title="하루 기록을 불러오지 못했어요" :description="failure" @retry="load" />

  <div v-else class="day-layout">
    <DayPhotoCarousel :visits="visits" />
    <form class="panel journal" :aria-busy="busy !== null" @submit.prevent="persist('save')">
      <h2 class="panel-title">하루 일기</h2>
      <section class="journal-weather" aria-labelledby="journal-weather-title">
        <h3 id="journal-weather-title">이날 방문지 날씨</h3>
        <p v-if="!locatedVisits.length" class="small muted">이 날짜에 위치를 기록한 방문이 있으면 날씨가 자동으로 표시돼요.</p>
        <p v-else-if="!weatherAreas.length" class="small muted" role="status">표시할 방문지 날씨가 아직 없어요.</p>
        <template v-else>
          <ul class="journal-weather-list">
            <li v-for="area in weatherAreas.slice(0, 2)" :key="area.key">
              <strong>{{ area.name }}<template v-if="area.otherPlaces"> 외 {{ area.otherPlaces }}곳</template></strong>
              <WeatherLabel :weather="area.conditions" />
            </li>
          </ul>
          <details v-if="weatherAreas.length > 2" :key="localDate">
            <summary>외 {{ weatherAreas.length - 2 }}곳</summary>
            <ul class="journal-weather-list">
              <li v-for="area in weatherAreas.slice(2)" :key="area.key">
                <strong>{{ area.name }}<template v-if="area.otherPlaces"> 외 {{ area.otherPlaces }}곳</template></strong>
                <WeatherLabel :weather="area.conditions" />
              </li>
            </ul>
          </details>
          <a class="small" href="https://open-meteo.com/" target="_blank" rel="noopener noreferrer">Open-Meteo</a>
        </template>
      </section>
      <fieldset :disabled="busy !== null" class="journal-fields">
        <fieldset class="mood-group">
          <legend>오늘의 감정 <em class="optional">선택</em></legend>
          <div class="moods">
            <label v-for="mood in MOODS" :key="mood.value" class="mood-choice">
              <input v-model="form.mood" type="radio" name="journal-mood" :value="mood.value" />
              <span><span aria-hidden="true">{{ mood.icon }}</span> {{ mood.label }}</span>
            </label>
          </div>
          <button v-if="form.mood" type="button" class="link-button small" @click="form.mood = null">감정 지우기</button>
        </fieldset>
        <label class="field">
          <span>제목 <em class="optional">선택</em></span>
          <input v-model="form.title" maxlength="100" />
        </label>
        <label class="field">
          <span>일기</span>
          <textarea v-model="form.body" rows="6" maxlength="4000" placeholder="기억하고 싶은 장면이나 마음을 적어 보세요."></textarea>
        </label>
      </fieldset>
      <p v-if="notice" class="muted" role="status">{{ notice }}</p>
      <p v-if="failure" class="text-error" role="alert">{{ failure }}</p>
      <div class="actions">
        <button type="submit" class="button button-primary" :disabled="!dirty || !hasContent || busy !== null">
          {{ busy === 'save' ? '저장 중…' : '일기 저장' }}
        </button>
        <button v-if="journal" type="button" class="button" :disabled="busy !== null" @click="persist('delete')">일기 삭제</button>
        <button v-if="conflict" type="button" class="button" @click="(!dirty || windowConfirmReload()) && load()">최신 일기 불러오기</button>
      </div>
    </form>

  </div>
</template>

<style scoped>
.day-layout { display: grid; gap: 1rem; align-items: start; }
.day-layout > * { min-width: 0; margin-bottom: 0; }
.day-heading, .day-date { display: flex; gap: .65rem; flex-wrap: wrap; align-items: center; }
.day-heading { justify-content: space-between; }
.day-date input { padding: 0 14px; min-height: 44px; }
.journal-weather { margin-bottom: 1rem; padding-bottom: 0.75rem; border-bottom: 1px solid var(--line); }
.journal-weather h3 { margin: 0 0 0.35rem; font-size: 1rem; }
.journal-weather p { margin: 0; }
.journal-weather-list { list-style: none; padding: 0; margin: 0.35rem 0; }
.journal-weather-list li { display: flex; flex-wrap: wrap; align-items: baseline; gap: 0.25rem 0.65rem; }
.journal-weather summary { cursor: pointer; margin-bottom: 0.35rem; }
.journal-fields, .mood-group { border: 0; padding: 0; margin: 0; min-width: 0; }
.mood-group { margin-bottom: 1rem; }
.mood-group legend { padding: 0; margin-bottom: .4rem; font-weight: 600; }
.moods { display: flex; flex-wrap: wrap; gap: .4rem; }
.mood-choice { position: relative; }
.mood-choice input { position: absolute; opacity: 0; }
.mood-choice > span { display: inline-flex; align-items: center; gap: .3rem; min-height: 44px; padding: .35rem .9rem; border: 0; border-radius: 999px; background: var(--fill); color: var(--text-2); font-weight: 600; cursor: pointer; transition: transform .12s; }
.mood-choice input:checked + span { background: var(--text); color: #fff; }
.mood-choice input:focus-visible + span { outline: 2px solid currentColor; outline-offset: 2px; }
@media (min-width: 780px) { .day-layout { grid-template-columns: minmax(0, 2fr) minmax(0, 3fr); } }
</style>
