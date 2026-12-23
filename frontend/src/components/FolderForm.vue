<script setup lang="ts">
import { ref, watch } from 'vue'
import { LIST_COLORS, type ListColor } from '../api/lists'

/** Name and colour of a saved list (찜 폴더): one row for the name and its button, swatches below. */
const props = defineProps<{ name?: string; color?: ListColor; submitLabel: string; busy?: boolean; autofocus?: boolean }>()
const emit = defineEmits<{ submit: [name: string, color: ListColor] }>()

const name = ref(props.name ?? '')
const color = ref<ListColor>(props.color ?? 'red')
watch(() => [props.name, props.color], () => {
  name.value = props.name ?? ''
  color.value = props.color ?? 'red'
})

function submit() {
  const trimmed = name.value.trim()
  if (trimmed && !props.busy) emit('submit', trimmed, color.value)
}
</script>

<template>
  <form class="folder-form" @submit.prevent="submit">
    <div class="folder-form-row">
      <label class="sr-only" for="folder-name">폴더 이름</label>
      <input id="folder-name" v-model="name" maxlength="30" placeholder="폴더 이름 (예: 데이트, 빵 투어)" :autofocus="autofocus" required />
      <button type="submit" class="button button-primary" :disabled="!name.trim() || busy">{{ submitLabel }}</button>
    </div>
    <div class="swatches" role="radiogroup" aria-label="폴더 색">
      <label v-for="item in LIST_COLORS" :key="item.value" class="swatch">
        <input v-model="color" type="radio" name="folder-color" :value="item.value" :aria-label="item.label" />
        <span :style="{ background: item.hex }"></span>
      </label>
    </div>
  </form>
</template>

<style scoped>
.folder-form { display: grid; gap: 12px; }
.folder-form-row { display: flex; gap: 8px; }
.folder-form-row input { flex: 1; min-width: 0; }
.folder-form-row .button { flex: none; min-height: 48px; padding: 0 16px; }
.swatches { display: flex; flex-wrap: wrap; gap: 10px; padding: 0 2px; }
.swatch { position: relative; }
.swatch input { position: absolute; opacity: 0; }
.swatch span { display: block; width: 28px; height: 28px; border: 3px solid transparent; border-radius: 50%; cursor: pointer; }
.swatch input:checked + span { border-color: var(--card); box-shadow: 0 0 0 2px var(--text); }
.swatch input:focus-visible + span { outline: 2px solid var(--primary); outline-offset: 2px; }
</style>
