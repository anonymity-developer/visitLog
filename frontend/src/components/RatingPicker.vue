<script setup lang="ts">
defineProps<{ name: string; disabled: boolean }>()
const rating = defineModel<number | null>({ required: true })
</script>

<template>
  <fieldset class="rating" :disabled="disabled">
    <legend>내 별점 <em class="optional">선택</em></legend>
    <div class="choices">
      <label v-for="score in 5" :key="score" class="choice">
        <input v-model="rating" :name="name" type="radio" :value="score" :aria-label="`${score}점`" />
        <span aria-hidden="true" :class="{ filled: score <= (rating ?? 0) }">★</span>
      </label>
      <button v-if="rating !== null" type="button" class="link-button" @click="rating = null">별점 지우기</button>
    </div>
  </fieldset>
</template>

<style scoped>
.rating { margin: 20px 0 0; padding: 0; border: 0; }
.rating legend { padding: 0; margin-bottom: 6px; color: var(--text-2); font-size: 14px; font-weight: 600; }
.choices { display: flex; align-items: center; flex-wrap: wrap; gap: 2px; }
.choice { display: grid; place-items: center; position: relative; cursor: pointer; min-width: 44px; min-height: 44px; }
.choice input { position: absolute; opacity: 0; }
.choice span { font-size: 34px; line-height: 1; color: var(--fill-strong); transition: transform .12s, color .12s; }
.choice .filled { color: var(--star); }
.choice:active span { transform: scale(.88); }
.choice:focus-within { outline: 3px solid color-mix(in srgb, var(--primary) 55%, transparent); outline-offset: 2px; border-radius: 10px; }
.choices .link-button { margin-left: 8px; color: var(--text-3); }
.rating:disabled { opacity: .55; }
</style>
