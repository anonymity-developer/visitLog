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
.rating { margin: 0 0 1rem; padding: 0; border: 0; }
.rating legend { padding: 0; font-weight: 600; }
.choices { display: flex; align-items: center; flex-wrap: wrap; gap: .25rem; }
.choice { display: grid; place-items: center; position: relative; cursor: pointer; min-width: 2.75rem; min-height: 2.75rem; }
.choice input { position: absolute; opacity: 0; }
.choice span { font-size: 1.65rem; color: #85786a; }
.choice .filled { color: #a75520; }
.choice:focus-within { outline: 2px solid currentColor; outline-offset: 2px; border-radius: 6px; }
.rating:disabled { opacity: .65; }
</style>
