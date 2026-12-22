<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { errorMessage } from '../api/client'
import { createPlace, importPlace, listImagePlaceHints, searchPlaces } from '../api/places'
import type { Coordinates, ImagePlaceHint, PlaceCandidate, PlaceCategory, PlaceSearch } from '../api/places'
import type { Place } from '../types/api'
import LocationPicker from './LocationPicker.vue'

const props = defineProps<{
  places: Place[]
  current?: Place | null
  disabled?: boolean
  inputId: string
  draftId?: number
}>()

const placeId = defineModel<number | null>({ required: true })
const emit = defineEmits<{ created: [place: Place] }>()

const creating = ref(false)
const name = ref('')
const latitude = ref<number | null>(null)
const longitude = ref<number | null>(null)
const saving = ref(false)
const error = ref('')
const searching = ref(false)
const searchOpen = ref(false)
const searchError = ref('')
const query = ref('')
const mode = ref<PlaceSearch['mode']>('keyword')
const category = ref<PlaceCategory>('food')
const results = ref<PlaceCandidate[] | null>(null)
const center = ref<Coordinates | null>(null)
const selected = ref<PlaceCandidate | null>(null)
const lastSearch = ref<PlaceSearch | null>(null)
const hints = ref<ImagePlaceHint[]>([])
let controller: AbortController | null = null
const categoryNames: Record<PlaceCategory, string> = { food: '음식점', cafe: '카페', tourism: '관광명소', culture: '문화시설' }

const trimmedName = computed(() => name.value.trim())
const hintNames = computed(() => [...new Set(hints.value.flatMap((hint) => hint.name ? [hint.name] : []))])
const hintCategories = computed(() => [...new Set(hints.value.flatMap((hint) => hint.category === 'unknown' ? [] : [hint.category]))])

watch(() => [searchOpen.value, props.draftId] as const, async ([open, id], _, invalidate) => {
  hints.value = []
  if (!open || !id) return
  const request = new AbortController()
  invalidate(() => request.abort())
  try {
    const source = await listImagePlaceHints(id, request.signal)
    if (!request.signal.aborted) hints.value = source
  } catch {
    // Photo hints are optional. The user can always search with their own words.
  }
})

function onSelect(event: Event) {
  const value = (event.target as HTMLSelectElement).value
  placeId.value = value === '' ? null : Number(value)
}

function openForm() {
  creating.value = true
  name.value = ''
  latitude.value = null
  longitude.value = null
  error.value = ''
  selected.value = null
}

async function find(wide = false, suggestion?: string) {
  if (suggestion !== undefined) {
    mode.value = 'keyword'
    query.value = suggestion
  }
  const q = query.value.trim()
  if (mode.value !== 'nearby' && !q) return
  controller?.abort()
  const request = new AbortController()
  controller = request
  searching.value = true
  searchError.value = ''
  const parameters: PlaceSearch = { mode: mode.value, draftId: props.draftId, wide }
  if (mode.value === 'nearby') parameters.category = category.value
  else parameters.q = q
  try {
    const response = await searchPlaces(parameters, request.signal)
    if (request.signal.aborted) return
    results.value = response.items
    center.value = response.center
    lastSearch.value = parameters
  } catch (caught) {
    if (!request.signal.aborted) searchError.value = errorMessage(caught)
  } finally {
    if (controller === request) searching.value = false
  }
}

function selectCandidate(candidate: PlaceCandidate) {
  openForm()
  selected.value = candidate
  // Kakao's name and coordinates may only be shown, not stored, so they never prefill the form.
  // The draft's own photo GPS is the user's data: use it as the starting pin when there is one.
  if (center.value) onLocation(center.value.latitude, center.value.longitude)
  searchOpen.value = false
}

/** Enter while a Korean syllable is still being composed only commits the syllable; it must not submit. */
function onEnter(event: KeyboardEvent, action: () => unknown) {
  if (event.isComposing || event.keyCode === 229) return
  event.preventDefault()
  void action()
}

function findHintCategory(value: PlaceCategory) {
  category.value = value
  mode.value = 'nearby'
  void find()
}

onBeforeUnmount(() => controller?.abort())

function onLocation(lat: number | null, lng: number | null) {
  latitude.value = lat
  longitude.value = lng
}

async function submit() {
  if (!trimmedName.value || saving.value) return
  saving.value = true
  error.value = ''
  try {
    const fields = { name: trimmedName.value, latitude: latitude.value, longitude: longitude.value }
    const providerPlaceId = selected.value?.providerPlaceId
    const place = providerPlaceId && lastSearch.value
      ? await importPlace({ ...fields, ...lastSearch.value, providerPlaceId })
      : await createPlace(fields)
    emit('created', place)
    placeId.value = place.id
    creating.value = false
  } catch (caught) {
    error.value = errorMessage(caught)
  } finally {
    saving.value = false
  }
}

function placeLabel(place: Place): string {
  return place.latitude === null ? `${place.name} (좌표 없음)` : place.name
}

// Keep the draft's saved place selectable even if the place list failed to load or is stale.
const options = computed(() =>
  props.current && !props.places.some((place) => place.id === props.current?.id)
    ? [props.current, ...props.places]
    : props.places,
)
</script>

<template>
  <div class="place-picker">
    <div class="place-select-row">
      <select :id="inputId" :value="placeId ?? ''" :disabled="disabled" @change="onSelect">
        <option value="">장소 미정</option>
        <option v-for="place in options" :key="place.id" :value="place.id">{{ placeLabel(place) }}</option>
      </select>
    </div>

    <div class="actions search-actions">
      <button type="button" class="button button-small" :disabled="disabled || saving"
        :aria-expanded="searchOpen" @click="searchOpen = !searchOpen; creating = false">장소 검색</button>
      <button v-if="!creating" type="button" class="button button-small" :disabled="disabled"
        @click="searchOpen = false; openForm()">직접 입력</button>
    </div>

    <section v-if="searchOpen" class="place-form" aria-label="카카오맵 장소 검색">
      <div v-if="hintNames.length || hintCategories.length">
        <p class="small muted">사진에서 찾은 단서</p>
        <p v-if="hintNames.length > 1" class="small muted">
          서로 다른 상호가 보여요. 여러 장소를 방문했다면 사진을 확인해 새 초안으로 나눠 보세요.
        </p>
        <div class="actions">
          <button v-for="word in hintNames" :key="word" type="button" class="button button-small"
            :disabled="searching" @click="find(false, word)">{{ word }}</button>
          <button v-for="kind in hintCategories" :key="kind" type="button" class="button button-small"
            :disabled="searching" @click="findHintCategory(kind)">주변 {{ categoryNames[kind] }}</button>
        </div>
      </div>
      <label class="field">
        <span>찾는 방법</span>
        <select v-model="mode" :disabled="searching">
          <option value="keyword">가게 이름</option>
          <option value="address">주소</option>
          <option v-if="draftId" value="nearby">촬영 위치 주변</option>
        </select>
      </label>
      <label v-if="mode === 'nearby'" class="field">
        <span>장소 종류</span>
        <select v-model="category" :disabled="searching">
          <option value="food">음식점</option>
          <option value="cafe">카페</option>
          <option value="tourism">관광명소</option>
          <option value="culture">문화시설</option>
        </select>
      </label>
      <label v-else class="field">
        <span>{{ mode === 'address' ? '도로명·지번 주소' : '가게 이름과 지역' }}</span>
        <input v-model="query" maxlength="100"
          :placeholder="mode === 'address' ? '예: 부산 해운대구 달맞이길' : '예: 해운대 카페'" @keydown.enter="onEnter($event, find)" />
      </label>
      <div class="actions">
        <button type="button" class="button button-primary button-small"
          :disabled="searching || (mode !== 'nearby' && !query.trim())" @click="find()">
          {{ searching ? '찾는 중…' : '검색' }}
        </button>
        <button v-if="results?.length === 0 && center && lastSearch?.mode === 'keyword' && !lastSearch.wide"
          type="button" class="button button-small" @click="find(true)">지역 제한 없이 찾기</button>
      </div>
      <p v-if="searchError" class="text-error small" role="alert">{{ searchError }}</p>
      <p v-else-if="results?.length === 0" class="small muted" role="status">검색 결과가 없어요.</p>
      <ul v-else-if="results?.length" class="place-results" aria-label="카카오맵 검색 결과">
        <li v-for="(item, index) in results" :key="item.providerPlaceId ?? index">
          <div>
            <strong>{{ item.name }}</strong>
            <div v-if="item.address && item.address !== item.name" class="small muted">{{ item.address }}</div>
            <div v-if="item.category || item.distanceMeters !== null" class="small muted">
              {{ [item.category, item.distanceMeters !== null ? item.distanceMeters + 'm' : null].filter(Boolean).join(' · ') }}
            </div>
          </div>
          <div class="actions">
            <a v-if="item.providerUrl" class="small" :href="item.providerUrl" target="_blank" rel="noopener noreferrer">카카오맵</a>
            <button type="button" class="button button-small" @click="selectCandidate(item)">이 장소 선택</button>
          </div>
        </li>
      </ul>
    </section>

    <div v-if="creating" class="place-form">
      <p v-if="selected" class="small">
        카카오맵 검색 결과 <strong>{{ selected.name }}</strong>
        <span v-if="selected.address && selected.address !== selected.name"> · {{ selected.address }}</span>
      </p>
      <label class="field">
        <span>내 기록에 쓸 장소 이름</span>
        <input v-model="name" type="text" maxlength="100" placeholder="예: 바닷가 국숫집" @keydown.enter="onEnter($event, submit)" />
      </label>
      <button v-if="selected && center" type="button" class="button button-small"
        @click="onLocation(center.latitude, center.longitude)">사진 촬영 위치로 기록</button>
      <LocationPicker :latitude="latitude" :longitude="longitude" :preview="selected" @change="onLocation" />
      <p v-if="error" class="text-error small" role="alert">{{ error }}</p>
      <div class="actions">
        <button type="button" class="button button-primary button-small" :disabled="!trimmedName || saving" @click="submit">
          {{ saving ? '만드는 중…' : '장소 만들기' }}
        </button>
        <button type="button" class="button button-small" :disabled="saving" @click="creating = false">취소</button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.search-actions { margin-top: 0.45rem; }
.place-results { list-style: none; margin: 0; padding: 0; }
.place-results li { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center;
  gap: 0.45rem; padding: 0.65rem 0; border-bottom: 1px solid var(--border, #d8cfc4); }
.place-results li:last-child { border-bottom: 0; }
</style>
