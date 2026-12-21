<script setup lang="ts">
import { computed } from 'vue'
import { formatLocalDate } from '../composables/useDateFilter'
import type { DraftGrouping, Photo } from '../types/api'

const props = defineProps<{
  grouping: DraftGrouping
  photos: Photo[]
}>()

const day = (takenAt: string) => takenAt.slice(0, 10)
const time = (takenAt: string) => takenAt.slice(11, 16)

const isReview = computed(() => props.grouping.kind === 'REVIEW')

const crossesMidnight = computed(() => {
  const { firstTakenAt, lastTakenAt } = props.grouping
  return firstTakenAt !== null && lastTakenAt !== null && day(firstTakenAt) !== day(lastTakenAt)
})

const timeRange = computed(() => {
  const { firstTakenAt, lastTakenAt } = props.grouping
  if (firstTakenAt === null || lastTakenAt === null) return null
  const start = `${formatLocalDate(day(firstTakenAt))} ${time(firstTakenAt)}`
  if (firstTakenAt === lastTakenAt) return start
  return `${start} ~ ${crossesMidnight.value ? `${formatLocalDate(day(lastTakenAt))} ` : ''}${time(lastTakenAt)}`
})

const single = computed(() => props.photos.length === 1)
const withoutGps = computed(() => props.photos.filter((photo) => !photo.hasGps).length)
const withoutTime = computed(() => props.photos.filter((photo) => photo.takenAt === null).length)
const unknownOffset = computed(() => props.photos.some((photo) => photo.takenAt !== null && photo.takenOffset === null))
const mixedOffsets = computed(() => new Set(props.photos.flatMap((photo) => photo.takenOffset ?? [])).size > 1)
</script>

<template>
  <section class="evidence" :data-kind="grouping.kind" :aria-label="isReview ? '확인이 필요한 이유' : '묶은 근거'">
    <template v-if="isReview">
      <h3>확인이 필요해요</h3>
      <p v-if="grouping.edited">
        {{ grouping.reviewReason === 'NO_GPS' ? '처음에 위치 정보가 없는' : '처음에 촬영 시각이 없는' }} 사진을 모아 둔 초안이에요. 같은 방문의 사진인지 확인해 주세요.
      </p>
      <p v-else-if="grouping.reviewReason === 'NO_GPS'">
        사진에 위치 정보가 없어 자동으로 묶지 않았어요. 촬영 날짜가 같은 사진을 모아 둔 것이고, 같은 방문이라는 뜻은 아니에요.
      </p>
      <p v-else>
        사진에 촬영 시각이 없어 자동으로 묶지 않았어요. 날짜를 추측하지 않고 비워 두었어요. 서로 다른 방문이 섞여 있을 수 있어요.
      </p>
    </template>
    <h3 v-else>묶은 근거</h3>

    <dl v-if="photos.length > 0">
      <div v-if="timeRange">
        <dt>촬영 시각</dt>
        <dd>{{ timeRange }}</dd>
      </div>
      <template v-if="!isReview && !single">
        <div v-if="grouping.longestGapMinutes !== null">
          <dt>촬영 간격</dt>
          <dd>최대 {{ grouping.longestGapMinutes }}분 <span class="muted">(기준 {{ grouping.gapLimitMinutes }}분 이내)</span></dd>
        </div>
        <div v-if="grouping.radiusMeters !== null">
          <dt>위치</dt>
          <dd>중심에서 최대 {{ grouping.radiusMeters }}m <span class="muted">(기준 {{ grouping.radiusLimitMeters }}m 이내)</span></dd>
        </div>
      </template>
    </dl>

    <ul v-if="photos.length > 0" class="evidence-notes">
      <li v-if="!isReview && single && !grouping.edited">
        시각과 위치 기준으로 함께 묶인 사진이 없어요. 관련 있는 사진이 다른 초안에 있을 수 있어요.
      </li>
      <li v-if="!isReview && crossesMidnight && !grouping.edited">자정을 넘긴 사진이 있어요. 방문 날짜는 첫 사진 날짜로 제안했어요.</li>
      <li v-if="unknownOffset">시간대 정보가 없는 사진이 있어요. 카메라에 기록된 시각을 그대로 썼어요.</li>
      <li v-if="mixedOffsets">시간대가 다른 사진이 섞여 있어요. 시각은 사진마다 기록된 현지 시각이에요.</li>
      <template v-if="grouping.edited">
        <li>사진을 옮겨서 처음 제안과 달라졌어요. 시각과 거리는 지금 들어 있는 사진 기준이에요.</li>
        <li v-if="!isReview && withoutGps > 0">위치 정보가 없는 사진 {{ withoutGps }}장은 거리 계산에서 뺐어요.</li>
        <li v-if="withoutTime > 0 && timeRange">촬영 시각이 없는 사진 {{ withoutTime }}장은 시각 계산에서 뺐어요.</li>
      </template>
    </ul>
  </section>
</template>
