<script setup lang="ts">
import ExternalRating from '../components/ExternalRating.vue'
import WeatherLabel from '../components/WeatherLabel.vue'
import { useVisitWeather } from '../composables/useVisitWeather'
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { errorMessage, isApiError } from '../api/client'
import { listPlaces } from '../api/places'
import { deleteVisit, getVisit, listVisits, updateVisit } from '../api/visits'
import DeleteVisitDialog from '../components/DeleteVisitDialog.vue'
import NoticeBar from '../components/NoticeBar.vue'
import PhotoThumb from '../components/PhotoThumb.vue'
import StateMessage from '../components/StateMessage.vue'
import VisitEditForm from '../components/VisitEditForm.vue'
import StarScore from '../components/ui/StarScore.vue'
import { formatLocalDate, formatLocalTime, useDateFilter } from '../composables/useDateFilter'
import { useLeaveGuard } from '../composables/useLeaveGuard'
import { useToast } from '../composables/useToast'
import type { Place, Visit } from '../types/api'
import type { DraftFields, Notice } from '../types/ui'

const props = defineProps<{ visitId: number }>()

const router = useRouter()
const toast = useToast()
const { setAll, setDay } = useDateFilter()
const visit = ref<Visit | null>(null)
const state = ref<'loading' | 'ready' | 'not-found' | 'error'>('loading')
const loadError = ref('')
const notice = ref<Notice | null>(null)
const busy = ref<'save' | 'reload' | 'delete' | null>(null)

const editing = ref(false)
const dirty = ref(false)
const conflict = ref(false)
// Bumping the key remounts the form so it starts over from the current visit.
const formKey = ref(0)
const places = ref<Place[]>([])
const weather = useVisitWeather(() => visit.value?.localDate ? [visit.value.id] : [])
const placesError = ref(false)
const editButton = ref<HTMLButtonElement | null>(null)

const confirmingDelete = ref(false)
const deleteError = ref('')
let unmounted = false

const previousVisits = ref<Visit[]>([])
watch(() => visit.value?.place?.id, async (placeId, _, onCleanup) => {
  previousVisits.value = []
  if (!placeId) return
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  try {
    const items = await listVisits({ placeId }, controller.signal)
    if (!controller.signal.aborted) {
      previousVisits.value = items.filter((item) => item.id !== props.visitId)
    }
  } catch {
    // The current visit is still available if its previous visits could not be loaded.
  }
})

async function load() {
  state.value = 'loading'
  try {
    visit.value = await getVisit(props.visitId)
    state.value = 'ready'
  } catch (error) {
    if (isApiError(error, 'NOT_FOUND')) state.value = 'not-found'
    else {
      loadError.value = errorMessage(error)
      state.value = 'error'
    }
  }
}

function openDay(path: '/timeline' | '/map') {
  if (!visit.value) return
  if (visit.value.localDate) setDay(visit.value.localDate)
  else setAll()
  void router.push(path)
}

function showNotFound() {
  editing.value = false
  dirty.value = false
  confirmingDelete.value = false
  state.value = 'not-found'
}

async function loadPlaces() {
  try {
    places.value = await listPlaces()
    placesError.value = false
  } catch {
    placesError.value = true
  }
}

function onPlaceCreated(place: Place) {
  places.value = [...places.value.filter((item) => item.id !== place.id), place].sort((a, b) => a.name.localeCompare(b.name, 'ko'))
}

function startEdit() {
  notice.value = null
  conflict.value = false
  editing.value = true
  void loadPlaces()
}

async function closeEdit() {
  editing.value = false
  dirty.value = false
  conflict.value = false
  await nextTick()
  editButton.value?.focus()
}

/** Replaces the shown visit with the server's. On failure the old one, its version and any edits stay. */
async function reloadLatest(): Promise<boolean> {
  busy.value = 'reload'
  try {
    visit.value = await getVisit(props.visitId)
    return true
  } catch (error) {
    if (isApiError(error, 'NOT_FOUND')) showNotFound()
    else notice.value = { kind: 'error', text: `최신 내용을 불러오지 못했어요. ${errorMessage(error)}` }
    return false
  } finally {
    busy.value = null
  }
}

async function cancelEdit() {
  const outdated = conflict.value
  await closeEdit()
  if (outdated) await reloadLatest()
}

async function loadLatestIntoForm() {
  if (busy.value || !(await reloadLatest())) return
  conflict.value = false
  formKey.value += 1
  toast.show('최신 내용을 불러왔어요.')
}

async function save(fields: DraftFields) {
  if (!visit.value || busy.value) return
  busy.value = 'save'
  notice.value = null
  try {
    // visit.version only moves when the user saves or loads the latest, so a retry after a 409 conflicts again.
    visit.value = await updateVisit(visit.value.id, { version: visit.value.version, ...fields })
    busy.value = null
    toast.show('방문을 수정했어요.')
    await closeEdit()
  } catch (error) {
    if (isApiError(error, 'VERSION_CONFLICT')) conflict.value = true
    else if (isApiError(error, 'NOT_FOUND')) showNotFound()
    else notice.value = { kind: 'error', text: errorMessage(error) }
  } finally {
    busy.value = null
  }
}

function askDelete() {
  notice.value = null
  deleteError.value = ''
  confirmingDelete.value = true
}

async function remove() {
  if (!visit.value || busy.value) return
  busy.value = 'delete'
  deleteError.value = ''
  try {
    await deleteVisit(visit.value.id, visit.value.version)
    // The user may have moved on while the request was running; do not pull them back.
    if (!unmounted) await router.replace('/timeline')
  } catch (error) {
    if (isApiError(error, 'VERSION_CONFLICT')) {
      confirmingDelete.value = false
      if (await reloadLatest()) {
        notice.value = {
          kind: 'error',
          text: '다른 곳에서 이 방문이 바뀌어 삭제하지 않았어요. 최신 내용을 불러왔으니 확인한 뒤 다시 삭제해 주세요.',
        }
      }
    } else if (isApiError(error, 'NOT_FOUND')) showNotFound()
    else if (confirmingDelete.value) deleteError.value = errorMessage(error)
    // The browser can force the dialog closed while the request is running.
    else notice.value = { kind: 'error', text: `방문을 삭제하지 못했어요. ${errorMessage(error)}` }
  } finally {
    busy.value = null
  }
}

useLeaveGuard(() => dirty.value, '저장하지 않은 방문 변경이 있어요. 이 화면을 떠날까요?')

onMounted(load)
onBeforeUnmount(() => (unmounted = true))
</script>

<template>
  <StateMessage v-if="state === 'loading'" kind="loading" title="방문을 불러오는 중이에요" />
  <StateMessage
    v-else-if="state === 'not-found'"
    kind="empty"
    title="방문을 찾을 수 없어요"
    description="삭제됐거나 다른 사용자의 기록일 수 있어요."
  >
    <RouterLink to="/timeline" class="button">타임라인으로</RouterLink>
  </StateMessage>
  <StateMessage v-else-if="state === 'error'" kind="error" title="방문을 불러오지 못했어요" :description="loadError" @retry="load" />

  <template v-else-if="visit">
    <section class="page-head">
      <h1 :class="{ 'is-unknown': !visit.place }">{{ visit.place?.name ?? '장소 미정' }}</h1>
      <p>{{ formatLocalDate(visit.localDate) }} · {{ formatLocalTime(visit.localTime) }}</p>
      <WeatherLabel v-if="weather[visit.id]" :weather="weather[visit.id]" :region="visit.place?.name" full />
    </section>

    <NoticeBar :notice="notice" @close="notice = null" />

    <template v-if="editing">
      <p v-if="placesError" class="small text-error">
        장소 목록을 불러오지 못했어요.
        <button type="button" class="link-button" @click="loadPlaces">다시 불러오기</button>
      </p>
      <VisitEditForm
        :key="formKey"
        :visit="visit"
        :places="places"
        :busy="busy !== null"
        :saving="busy === 'save'"
        :conflict="conflict"
        @save="save"
        @cancel="cancelEdit"
        @load-latest="loadLatestIntoForm"
        @place-created="onPlaceCreated"
        @place-removed="places = places.filter((place) => place.id !== $event)"
        @dirty-change="dirty = $event"
      />
    </template>

    <section v-else class="panel">
      <div class="form-head">
        <h2 class="panel-title">방문 기록</h2>
        <button type="button" class="button button-small button-danger" :disabled="busy !== null" @click="askDelete">삭제</button>
      </div>
      <dl v-if="visit.companion || visit.note || visit.rating || visit.place" class="draft-summary">
        <div v-if="visit.companion">
          <dt>동행인</dt>
          <dd>{{ visit.companion }}</dd>
        </div>
        <div v-if="visit.note">
          <dt>소감</dt>
          <dd class="pre-line">{{ visit.note }}</dd>
        </div>
        <div v-if="visit.rating">
          <dt>내 별점</dt>
          <dd><StarScore :value="visit.rating" /></dd>
        </div>
        <div v-if="visit.place">
          <dt>주소</dt>
          <dd>
            {{ visit.place.address ?? '주소 미정' }}
            <small v-if="visit.place.latitude === null" class="muted visit-no-map">좌표가 없어 지도에는 표시되지 않아요</small>
          </dd>
        </div>
      </dl>
      <p v-else class="muted">아직 남긴 소감이나 별점이 없어요.</p>
      <ExternalRating v-if="visit.place" :place="visit.place" />
      <nav class="chip-links" aria-label="관련 화면">
        <RouterLink v-if="visit.localDate" :to="`/days/${visit.localDate}`" class="chip">이날 일기</RouterLink>
        <button v-if="visit.place && visit.place.latitude !== null" type="button" class="chip" @click="openDay('/map')">
          {{ visit.localDate ? '이날 지도' : '전체 기간 지도' }}
        </button>
        <button type="button" class="chip" @click="openDay('/timeline')">
          {{ visit.localDate ? '이날 타임라인' : '전체 기간 타임라인' }}
        </button>
        <a v-if="visit.place?.providerUrl" :href="visit.place.providerUrl" target="_blank" rel="noopener noreferrer" class="chip">
          카카오맵
        </a>
      </nav>
      <div class="form-actions">
        <button ref="editButton" type="button" class="button button-primary" :disabled="busy !== null" @click="startEdit">수정</button>
      </div>
    </section>

    <section class="panel">
      <h2 class="panel-title">사진 {{ visit.photos.length }}장</h2>
      <div class="thumb-grid thumb-grid-lg">
        <PhotoThumb v-for="photo in visit.photos" :key="photo.id" :url="photo.thumbnailUrl" :alt="photo.fileName" size="lg" />
      </div>
    </section>

    <section v-if="previousVisits.length" class="panel">
      <h2 class="panel-title">이 장소의 다른 방문</h2>
      <ul class="visit-list">
        <li v-for="previous in previousVisits" :key="previous.id">
          <RouterLink :to="`/visits/${previous.id}`" class="visit-card">
            <div class="visit-card-body">
              <strong>{{ formatLocalDate(previous.localDate) }}</strong>
              <StarScore v-if="previous.rating" :value="previous.rating" class="muted small" />
              <span v-if="previous.note" class="pre-line">{{ previous.note }}</span>
            </div>
          </RouterLink>
        </li>
      </ul>
    </section>

    <DeleteVisitDialog
      v-if="confirmingDelete"
      :photo-count="visit.photos.length"
      :deleting="busy === 'delete'"
      :error="deleteError"
      @confirm="remove"
      @close="confirmingDelete = false"
    />
  </template>
</template>
