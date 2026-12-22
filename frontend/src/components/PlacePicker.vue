<script setup lang="ts">
import { Check, ChevronRight, ExternalLink, MapPin, PencilLine, Search, Sparkles, X } from 'lucide-vue-next'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { errorMessage } from '../api/client'
import { createPlace, importPlace, listImagePlaceHints, removeSavedPlace, renamePlace, searchPlaces } from '../api/places'
import type { Coordinates, ImagePlaceHint, PlaceCandidate, PlaceCategory, PlaceSearch } from '../api/places'
import { useConfirm } from '../composables/useConfirm'
import { useToast } from '../composables/useToast'
import type { Place } from '../types/api'
import LocationPicker from './LocationPicker.vue'
import BottomSheet from './ui/BottomSheet.vue'

const props = defineProps<{
  places: Place[]
  current?: Place | null
  disabled?: boolean
  inputId: string
  draftId?: number
}>()

const placeId = defineModel<number | null>({ required: true })
const emit = defineEmits<{ created: [place: Place]; removed: [id: number] }>()
const toast = useToast()
const { ask } = useConfirm()

const open = ref(false)
const step = ref<'pick' | 'create' | 'rename'>('pick')
const name = ref('')
const editingPlace = ref<Place | null>(null)
const latitude = ref<number | null>(null)
const longitude = ref<number | null>(null)
const saving = ref(false)
const error = ref('')
const searching = ref(false)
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

// Keep the draft's saved place selectable even if the place list failed to load or is stale.
const options = computed(() =>
  props.current && !props.places.some((place) => place.id === props.current?.id)
    ? [props.current, ...props.places]
    : props.places,
)
const chosenPlace = computed(() => options.value.find((place) => place.id === placeId.value) ?? null)

watch(open, (isOpen) => {
  if (isOpen) return
  controller?.abort()
  results.value = null
  selected.value = null
  center.value = null
  lastSearch.value = null
  searchError.value = ''
  query.value = ''
  hints.value = []
})

watch(() => [open.value, props.draftId] as const, async ([isOpen, id], _, invalidate) => {
  if (!isOpen || !id) return
  const request = new AbortController()
  invalidate(() => request.abort())
  try {
    const source = await listImagePlaceHints(id, request.signal)
    if (!request.signal.aborted) hints.value = source
  } catch {
    // Photo hints are optional. The user can always search with their own words.
  }
})

function openSheet() {
  if (props.disabled) return
  step.value = 'pick'
  error.value = ''
  open.value = true
}

function choose(id: number | null) {
  placeId.value = id
  open.value = false
}

function startCreate(candidate: PlaceCandidate | null) {
  step.value = 'create'
  error.value = ''
  selected.value = candidate
  // A picked result starts as the user's draft: its name and pin, both editable before saving.
  name.value = candidate?.name ?? ''
  const start = candidate ?? chosenPlace.value
  onLocation(start?.latitude ?? null, start?.longitude ?? null)
}

function startRename(place: Place) {
  step.value = 'rename'
  editingPlace.value = place
  name.value = place.name
  error.value = ''
}

async function saveName() {
  if (!editingPlace.value || !trimmedName.value || saving.value) return
  saving.value = true
  error.value = ''
  try {
    emit('created', await renamePlace(editingPlace.value.id, trimmedName.value))
    step.value = 'pick'
    toast.show('별명을 수정했어요.')
  } catch (caught) {
    error.value = errorMessage(caught)
  } finally {
    saving.value = false
  }
}

async function remove(place: Place) {
  if (saving.value) return
  if (!await ask({ title: `‘${place.name}’을 내 장소에서 뺄까요?`, description: '기존 기록은 그대로 남아요.', confirmLabel: '빼기' })) return
  saving.value = true
  error.value = ''
  try {
    await removeSavedPlace(place.id)
    emit('removed', place.id)
    toast.show('내 장소에서 뺐어요.')
  } catch (caught) {
    error.value = errorMessage(caught)
  } finally {
    saving.value = false
  }
}

/** Enter while a Korean syllable is still being composed only commits the syllable; it must not submit. */
function onEnter(event: KeyboardEvent, action: () => unknown) {
  if (event.isComposing || event.keyCode === 229) return
  event.preventDefault()
  void action()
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

function findHintCategory(value: PlaceCategory) {
  category.value = value
  mode.value = 'nearby'
  void find()
}

function onLocation(lat: number | null, lng: number | null) {
  latitude.value = lat
  longitude.value = lng
}

async function submit() {
  if (!trimmedName.value || saving.value) return
  saving.value = true
  error.value = ''
  try {
    const source = selected.value
    const fields = { name: trimmedName.value, latitude: latitude.value, longitude: longitude.value, address: source?.address ?? null }
    const providerPlaceId = source?.providerPlaceId
    const place = providerPlaceId && lastSearch.value
      ? await importPlace({ ...fields, ...lastSearch.value, providerPlaceId })
      : await createPlace(fields)
    emit('created', place)
    placeId.value = place.id
    open.value = false
    toast.show(place.latitude === null ? `'${place.name}'을 좌표 없이 만들었어요` : `'${place.name}'을 만들었어요`)
  } catch (caught) {
    error.value = errorMessage(caught)
  } finally {
    saving.value = false
  }
}

onBeforeUnmount(() => controller?.abort())
</script>

<template>
  <button
    :id="inputId"
    type="button"
    class="place-trigger"
    :class="{ 'is-empty': !chosenPlace }"
    :disabled="disabled"
    aria-haspopup="dialog"
    @click="openSheet"
  >
    <span class="cell-icon" :class="{ 'is-set': chosenPlace }"><MapPin :size="20" aria-hidden="true" /></span>
    <span class="cell-main">
      <span class="cell-title">{{ chosenPlace?.name ?? '장소를 골라 주세요' }}</span>
      <span class="cell-sub">
        <template v-if="!chosenPlace">검색하거나 내 장소에서 고를 수 있어요</template>
        <template v-else-if="chosenPlace.address">{{ chosenPlace.address }}</template>
        <template v-else-if="chosenPlace.latitude === null">좌표 없음 · 지도에는 표시되지 않아요</template>
        <template v-else>지도에 표시돼요</template>
      </span>
    </span>
    <ChevronRight class="cell-chevron" :size="20" aria-hidden="true" />
  </button>

  <BottomSheet
    v-model:open="open"
    :title="step === 'pick' ? '어디였나요?' : step === 'rename' ? '내 장소 별명 편집' : '이 장소로 기록할까요?'"
    :description="step === 'pick' ? '가게 이름이나 주소로 찾거나 내 장소에서 골라 주세요.' : undefined"
  >
    <!-- Step 1: search or pick -->
    <template v-if="step === 'pick'">
      <div class="segmented picker-modes" role="group" aria-label="찾는 방법">
        <button type="button" :aria-pressed="mode === 'keyword'" @click="mode = 'keyword'">가게 이름</button>
        <button type="button" :aria-pressed="mode === 'address'" @click="mode = 'address'">주소</button>
        <button v-if="draftId" type="button" :aria-pressed="mode === 'nearby'" @click="mode = 'nearby'">촬영 위치 주변</button>
      </div>

      <div v-if="mode === 'nearby'" class="category-row" role="group" aria-label="장소 종류">
        <button
          v-for="(label, key) in categoryNames"
          :key="key"
          type="button"
          class="chip chip-filled"
          :aria-pressed="category === key"
          @click="category = key; find()"
        >{{ label }}</button>
      </div>
      <form v-else class="picker-search" @submit.prevent>
        <Search :size="20" class="picker-search-icon" aria-hidden="true" />
        <input
          v-model="query"
          type="text"
          maxlength="100"
          enterkeyhint="search"
          :placeholder="mode === 'address' ? '예: 부산 해운대구 달맞이길' : '예: 해운대 카페'"
          :aria-label="mode === 'address' ? '도로명·지번 주소' : '가게 이름과 지역'"
          @keydown.enter="onEnter($event, find)"
        />
        <button type="button" class="button button-primary button-small" :disabled="searching || !query.trim()" @click="find()">
          {{ searching ? '찾는 중' : '검색' }}
        </button>
      </form>

      <div v-if="hintNames.length || hintCategories.length" class="hint-block">
        <p class="hint-title"><Sparkles :size="14" aria-hidden="true" /> 사진에서 찾은 단서</p>
        <div class="chip-wrap">
          <button v-for="word in hintNames" :key="word" type="button" class="chip chip-filled" :disabled="searching" @click="find(false, word)">{{ word }}</button>
          <button v-for="kind in hintCategories" :key="kind" type="button" class="chip chip-filled" :disabled="searching" @click="findHintCategory(kind)">주변 {{ categoryNames[kind] }}</button>
        </div>
        <p v-if="hintNames.length > 1" class="small muted">서로 다른 상호가 보여요. 여러 곳을 들렀다면 초안을 나눠 보세요.</p>
      </div>

      <p v-if="searchError" class="text-error small" role="alert">{{ searchError }}</p>
      <template v-else-if="results">
        <p v-if="results.length === 0" class="picker-empty" role="status">
          검색 결과가 없어요.
          <button v-if="center && lastSearch?.mode === 'keyword' && !lastSearch.wide" type="button" class="link-button" @click="find(true)">지역 제한 없이 찾기</button>
        </p>
        <ul v-else class="picker-list" aria-label="카카오맵 검색 결과">
          <li v-for="(item, index) in results" :key="item.providerPlaceId ?? index" class="picker-result">
            <button type="button" class="cell" @click="startCreate(item)">
              <span class="cell-main">
                <span class="cell-title">{{ item.name }}</span>
                <span class="cell-sub">
                  {{ item.address !== item.name ? item.address : '' }}
                  <template v-if="item.distanceMeters !== null"> · 사진에서 {{ item.distanceMeters }}m</template>
                </span>
                <span v-if="item.category" class="cell-sub">{{ item.category }}</span>
              </span>
            </button>
            <a v-if="item.providerUrl" class="result-link" :href="item.providerUrl" target="_blank" rel="noopener noreferrer"
              :aria-label="`${item.name} 카카오맵에서 보기`">카카오맵 <ExternalLink :size="12" aria-hidden="true" /></a>
          </li>
        </ul>
      </template>

      <h3 class="picker-section">내 장소</h3>
      <ul class="picker-list">
        <li>
          <button type="button" class="cell" @click="startCreate(null)">
            <span class="cell-icon is-set"><PencilLine :size="18" aria-hidden="true" /></span>
            <span class="cell-main"><span class="cell-title">직접 입력해서 만들기</span></span>
          </button>
        </li>
        <li v-for="place in places" :key="place.id" class="picker-result saved-result">
          <button type="button" class="cell" :aria-pressed="placeId === place.id" @click="choose(place.id)">
            <span class="cell-main">
              <span class="cell-title">{{ place.name }}</span>
              <span v-if="place.address" class="cell-sub">{{ place.address }}</span>
              <span v-else-if="place.latitude === null" class="cell-sub">좌표 없음</span>
            </span>
            <Check v-if="placeId === place.id" class="picked" :size="20" aria-hidden="true" />
          </button>
          <button type="button" class="saved-action" :disabled="saving" :aria-label="`${place.name} 별명 편집`" @click="startRename(place)">
            <PencilLine :size="17" aria-hidden="true" />
          </button>
          <button type="button" class="saved-action" :disabled="saving" :aria-label="`${place.name} 내 장소에서 제거`" @click="remove(place)">
            <X :size="18" aria-hidden="true" />
          </button>
        </li>
        <li>
          <button type="button" class="cell" :aria-pressed="placeId === null" @click="choose(null)">
            <span class="cell-main"><span class="cell-title muted">장소 미정으로 두기</span></span>
            <Check v-if="placeId === null" class="picked" :size="20" aria-hidden="true" />
          </button>
        </li>
      </ul>
      <p v-if="error" class="text-error small" role="alert">{{ error }}</p>
    </template>

    <template v-else-if="step === 'rename'">
      <label class="field">
        <span>별명</span>
        <input v-model="name" type="text" maxlength="100" @keydown.enter="onEnter($event, saveName)" />
      </label>
      <p class="picker-help">이 장소를 사용한 기록에도 새 별명이 표시돼요.</p>
      <p v-if="error" class="text-error small" role="alert">{{ error }}</p>
    </template>

    <template v-else>
      <div v-if="selected" class="chosen">
        <span>
          <strong>{{ selected.name }}</strong>
          <small v-if="selected.address && selected.address !== selected.name">{{ selected.address }}</small>
        </span>
        <button type="button" class="link-button" @click="step = 'pick'">바꾸기</button>
      </div>
      <LocationPicker :latitude="latitude" :longitude="longitude" @change="onLocation" />
      <p v-if="selected" class="picker-help">카카오맵 위치에 핀을 꽂았어요. 지도를 눌러 옮길 수 있어요.</p>
      <div class="pin-actions">
        <button v-if="selected && (latitude !== selected.latitude || longitude !== selected.longitude)" type="button"
          class="link-button" @click="onLocation(selected.latitude, selected.longitude)">카카오맵 위치로</button>
        <button v-if="center && (latitude !== center.latitude || longitude !== center.longitude)" type="button"
          class="link-button" @click="onLocation(center.latitude, center.longitude)">사진 촬영 위치로</button>
      </div>

      <label class="field">
        <span>{{ selected ? '내 장소 별명' : '장소 이름' }}</span>
        <input v-model="name" type="text" maxlength="100" placeholder="예: 바닷가 국숫집" @keydown.enter="onEnter($event, submit)" />
      </label>
      <p v-if="selected" class="picker-help">카카오맵 이름을 넣어 뒀어요. 저장하기 전에 원하는 별명으로 바꿀 수 있어요.</p>
      <p v-if="error" class="text-error small" role="alert">{{ error }}</p>
    </template>

    <template v-if="step !== 'pick'" #footer>
      <button type="button" class="button" :disabled="saving" @click="step = 'pick'">이전</button>
      <button v-if="step === 'rename'" type="button" class="button button-primary" :disabled="!trimmedName || saving" @click="saveName">
        {{ saving ? '저장 중…' : '별명 저장' }}
      </button>
      <button v-else type="button" class="button button-primary" :disabled="!trimmedName || saving" @click="submit">
        {{ saving ? '저장 중…' : '이 장소 사용' }}
      </button>
    </template>
  </BottomSheet>
</template>

<style scoped>
.place-trigger { display: flex; align-items: center; gap: 14px; width: 100%; min-height: 64px; padding: 10px 14px; border: 0; border-radius: 16px; background: var(--fill); color: var(--text); font: inherit; text-align: left; cursor: pointer; transition: transform .12s; }
.place-trigger:active:not(:disabled) { transform: scale(.98); }
.place-trigger:disabled { opacity: .6; cursor: default; }
.place-trigger.is-empty .cell-title { color: var(--text-3); }
.place-trigger .cell-icon { background: var(--card); }
.cell-icon.is-set { background: var(--primary-soft); color: var(--primary); }

.picker-modes { margin-bottom: 12px; }
.picker-search { display: flex; align-items: center; gap: 8px; height: 52px; padding: 0 6px 0 14px; border-radius: 14px; background: var(--fill); }
.picker-search:focus-within { background: var(--card); box-shadow: inset 0 0 0 2px var(--primary); }
.picker-search-icon { flex: none; color: var(--text-3); }
.picker-search input { flex: 1; min-width: 0; min-height: 0; height: 100%; padding: 0; background: none; box-shadow: none; }
.picker-search input:focus { box-shadow: none; background: none; }
.category-row, .chip-wrap { display: flex; flex-wrap: wrap; gap: 8px; }
.chip-filled { background: var(--fill); }
.hint-block { margin-top: 16px; }
.hint-title { display: flex; align-items: center; gap: 4px; margin: 0 0 8px; color: var(--primary); font-size: 13px; font-weight: 700; }

.picker-list { margin: 8px calc(-1 * var(--gutter)) 0; padding: 0; list-style: none; }
.picker-result { display: flex; align-items: center; padding-right: var(--gutter); }
.picker-result .cell { flex: 1; min-width: 0; }
.pin-actions { display: flex; flex-wrap: wrap; gap: 4px 16px; }
.saved-action { display: grid; flex: none; place-items: center; width: 44px; height: 44px; border: 0; border-radius: 12px; background: transparent; color: var(--text-2); }
.saved-action:hover { background: var(--fill); }
.result-link { flex: none; display: inline-flex; align-items: center; gap: 3px; padding: 7px 10px; border-radius: 10px; background: var(--fill); color: var(--text-2); font-size: 13px; font-weight: 600; text-decoration: none; }
.picker-empty { margin: 16px 0 0; color: var(--text-3); font-size: 15px; }
.picker-section { margin: 24px 0 0; color: var(--text-3); font-size: 13px; font-weight: 600; }
.picked { flex: none; color: var(--primary); }
.cell[aria-pressed="true"] .cell-title { color: var(--primary); }

.chosen { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 14px 16px; border-radius: 16px; background: var(--fill); }
.chosen strong { display: block; font-size: 16px; }
.chosen small { display: block; color: var(--text-3); font-size: 13px; }
.picker-help { margin: 14px 0 8px; color: var(--text-2); font-size: 14px; }
</style>
