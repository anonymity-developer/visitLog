<script setup lang="ts">
import { computed, ref } from 'vue'
import { errorMessage } from '../api/client'
import { createPlace } from '../api/places'
import type { Place } from '../types/api'
import LocationPicker from './LocationPicker.vue'

const props = defineProps<{
  places: Place[]
  current?: Place | null
  disabled?: boolean
  inputId: string
}>()

const placeId = defineModel<number | null>({ required: true })
const emit = defineEmits<{ created: [place: Place] }>()

const creating = ref(false)
const name = ref('')
const latitude = ref<number | null>(null)
const longitude = ref<number | null>(null)
const saving = ref(false)
const error = ref('')

const trimmedName = computed(() => name.value.trim())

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
    const place = await createPlace({ name: trimmedName.value, latitude: latitude.value, longitude: longitude.value })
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
      <button v-if="!creating" type="button" class="button button-small" :disabled="disabled" @click="openForm">새 장소</button>
    </div>

    <div v-if="creating" class="place-form">
      <label class="field">
        <span>장소 이름</span>
        <input v-model="name" type="text" maxlength="100" placeholder="예: 바닷가 국숫집" @keydown.enter.prevent="submit" />
      </label>
      <LocationPicker :latitude="latitude" :longitude="longitude" @change="onLocation" />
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
