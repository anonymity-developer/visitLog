<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { errorMessage, isApiError } from '../api/client'
import { getVisit } from '../api/visits'
import PhotoThumb from '../components/PhotoThumb.vue'
import StateMessage from '../components/StateMessage.vue'
import { formatLocalDate, formatLocalTime, useDateFilter } from '../composables/useDateFilter'
import type { Visit } from '../types/api'

const props = defineProps<{ visitId: number }>()

const router = useRouter()
const { setDay } = useDateFilter()
const visit = ref<Visit | null>(null)
const state = ref<'loading' | 'ready' | 'not-found' | 'error'>('loading')
const loadError = ref('')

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
  setDay(visit.value.localDate)
  void router.push(path)
}

onMounted(load)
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
      <p class="crumb"><RouterLink to="/timeline">타임라인</RouterLink> / 방문 #{{ visit.id }}</p>
      <h1 :class="{ 'is-unknown': !visit.place }">{{ visit.place?.name ?? '장소 미정' }}</h1>
      <p>{{ formatLocalDate(visit.localDate) }} · {{ formatLocalTime(visit.localTime) }}</p>
    </section>

    <section class="panel">
      <dl class="draft-summary">
        <div>
          <dt>동행인</dt>
          <dd>{{ visit.companion ?? '-' }}</dd>
        </div>
        <div>
          <dt>메모</dt>
          <dd class="pre-line">{{ visit.note ?? '-' }}</dd>
        </div>
        <div>
          <dt>위치</dt>
          <dd>
            <template v-if="visit.place && visit.place.latitude !== null && visit.place.longitude !== null">
              {{ visit.place.latitude.toFixed(5) }}, {{ visit.place.longitude.toFixed(5) }}
            </template>
            <template v-else>좌표 없음 (지도에 표시되지 않아요)</template>
          </dd>
        </div>
      </dl>
      <div class="actions">
        <button type="button" class="button" @click="openDay('/timeline')">이 날 타임라인</button>
        <button
          v-if="visit.place && visit.place.latitude !== null"
          type="button"
          class="button"
          @click="openDay('/map')"
        >
          이 날 지도
        </button>
      </div>
    </section>

    <section class="panel">
      <h2 class="panel-title">사진 {{ visit.photos.length }}장</h2>
      <div class="thumb-grid thumb-grid-lg">
        <PhotoThumb v-for="photo in visit.photos" :key="photo.id" :url="photo.thumbnailUrl" :alt="photo.fileName" size="lg" />
      </div>
    </section>
  </template>
</template>
