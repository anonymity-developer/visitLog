<script setup lang="ts">
import { Search, X } from 'lucide-vue-next'
import { computed, nextTick, ref, watch } from 'vue'
import { interpretSearch } from '../api/ai'
import { SEARCH_MAX_LENGTH, useSearchQuery } from '../composables/useSearchQuery'

/**
 * Toolbar row of a list tab. Normally: the default slot (main action, order toggle) on the left and a
 * round search button on the right. In search mode the row becomes a search field with a cancel button.
 * The committed query is the route's `?q=`; the list view reads it with useSearchQuery.
 * With `ai`, the summary line says which related terms the AI added to the search.
 */
const props = defineProps<{ placeholder?: string; ai?: boolean }>()

const { q, setQuery } = useSearchQuery()
const searching = ref(q.value !== '')
const text = ref(q.value)
const input = ref<HTMLInputElement | null>(null)
const searchButton = ref<HTMLButtonElement | null>(null)
const interpreted = ref<{ q: string; terms: string[]; vector: boolean }>({ q: '', terms: [], vector: false })

const related = computed(() => {
  if (interpreted.value.q !== q.value) return { terms: [], vector: false }
  const own = q.value.toLowerCase()
  return { terms: interpreted.value.terms.filter((term) => term !== own).slice(0, 5), vector: interpreted.value.vector }
})

// Follows the route when the query changes from outside (refresh, links).
watch(q, (value) => {
  text.value = value
  if (value) searching.value = true
})

watch(q, async (value, _, onCleanup) => {
  if (!value || !props.ai) return
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  try {
    const result = await interpretSearch(value, controller.signal)
    if (!controller.signal.aborted) interpreted.value = { q: value, terms: result.terms ?? [], vector: result.vector }
  } catch {
    // The summary only explains the result; the list is searched on the server anyway.
    if (!controller.signal.aborted) interpreted.value = { q: value, terms: [], vector: false }
  }
}, { immediate: true })

async function open() {
  searching.value = true
  await nextTick()
  input.value?.focus()
}

function commit(value = text.value) {
  const trimmed = value.trim().slice(0, SEARCH_MAX_LENGTH)
  if (!trimmed) return
  text.value = trimmed
  input.value?.blur()
  void setQuery(trimmed)
}

function onEnter(event: KeyboardEvent) {
  // Korean IME: the Enter that ends composition must not submit a half-typed word.
  if (event.isComposing || event.keyCode === 229) return
  event.preventDefault()
  commit()
}

function clear() {
  text.value = ''
  void setQuery('')
  input.value?.focus()
}

async function cancel() {
  text.value = ''
  searching.value = false
  await setQuery('')
  await nextTick()
  searchButton.value?.focus()
}
</script>

<template>
  <div class="list-toolbar" :class="{ 'is-searching': searching }">
    <template v-if="!searching">
      <div class="list-toolbar-start">
        <slot />
      </div>
      <button ref="searchButton" type="button" class="icon-button-round" aria-label="검색" @click="open">
        <Search :size="18" aria-hidden="true" />
      </button>
    </template>
    <template v-else>
      <div class="search-field" role="search">
        <Search class="search-field-icon" :size="18" aria-hidden="true" />
        <input
          ref="input"
          v-model="text"
          type="search"
          enterkeyhint="search"
          autocomplete="off"
          :maxlength="SEARCH_MAX_LENGTH"
          :placeholder="placeholder ?? '장소, 메모로 찾기'"
          aria-label="검색어"
          @keydown.enter="onEnter"
          @keydown.esc.prevent="cancel"
        />
        <button v-if="text" type="button" class="search-field-clear" aria-label="검색어 지우기" @click="clear">
          <X :size="16" aria-hidden="true" />
        </button>
      </div>
      <button type="button" class="link-button search-cancel" @click="cancel">취소</button>
    </template>
  </div>

  <p v-if="q" class="search-summary" role="status">
    <template v-if="related.terms.length">
      <span>AI가 ‘{{ related.terms.join(', ') }}’까지 넓혀 찾았어요</span>
    </template>
    <span v-else-if="related.vector">‘{{ q }}’와 비슷한 기록도 AI가 함께 찾았어요</span>
    <span v-else>‘{{ q }}’ 글자로 찾았어요</span>
  </p>
</template>
