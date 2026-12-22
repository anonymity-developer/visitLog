<script setup lang="ts">
defineProps<{ loading: boolean; error?: string }>()
defineEmits<{ load: [] }>()
</script>

<template>
  <div class="feed-footer">
    <p v-if="error" class="small text-error" role="alert">{{ error }}</p>
    <button type="button" class="button button-small" :disabled="loading" @click="$emit('load')">
      {{ loading ? '불러오는 중…' : error ? '다시 시도' : '더 보기' }}
    </button>
    <span v-if="loading" class="sr-only" role="status">다음 기록을 불러오는 중이에요.</span>
  </div>
</template>

<style scoped>
.feed-footer {
  display: grid;
  justify-items: center;
  gap: 0.4rem;
  padding-block: 0.85rem 1.1rem;
}

.feed-footer p {
  margin: 0;
  text-align: center;
}
</style>
