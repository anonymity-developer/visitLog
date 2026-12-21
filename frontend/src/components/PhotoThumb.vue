<script setup lang="ts">
import { ref } from 'vue'
import { thumbnailSrc } from '../composables/useCurrentUser'

const props = defineProps<{
  /** null when the server has no cover photo (e.g. MapPinVisit.coverThumbnailUrl). */
  url: string | null
  alt: string
  size?: 'sm' | 'md' | 'lg'
}>()

const failed = ref(false)
</script>

<template>
  <span class="thumb" :data-size="props.size ?? 'md'">
    <img v-if="props.url && !failed" :src="thumbnailSrc(props.url)" :alt="props.alt" loading="lazy" decoding="async" @error="failed = true" />
    <span v-else class="thumb-fallback" role="img" :aria-label="`${props.alt} (불러오지 못함)`">사진 없음</span>
  </span>
</template>
