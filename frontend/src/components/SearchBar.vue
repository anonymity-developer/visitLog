<script setup lang="ts">
import { Search, X } from 'lucide-vue-next'
import { computed, nextTick, ref, watch } from 'vue'
import { interpretSearch } from '../api/ai'
import { SEARCH_MAX_LENGTH, useSearchQuery } from '../composables/useSearchQuery'
import { KEYWORDS, type KeywordCode } from '../types/keywords'
import KeywordChips from './KeywordChips.vue'

/**
 * Toolbar row of a list tab. Normally: the default slot (main action, order toggle) on the left and a
 * round search button on the right. In search mode the row becomes a search field with a cancel button.
 * The committed query is the route's `?q=`; the list view reads it with useSearchQuery.
 */
defineProps<{ placeholder?: string }>()

const { q, setQuery } = useSearchQuery()
const searching = ref(q.value !== '')
const text = ref(q.value)
const input = ref<HTMLInputElement | null>(null)
const searchButton = ref<HTMLButtonElement | null>(null)
const interpreted = ref<{ q: string; keywords: KeywordCode[] }>({ q: '', keywords: [] })

const showChips = computed(() => searching.value && !text.value.trim())
const summaryKeywords = computed(() =>
  interpreted.value.q === q.value ? interpreted.value.keywords.map((code) => ({ code })) : [],
)

// Follows the route when the query changes from outside (refresh, links).
watch(q, (value) => {
  text.value = value
  if (value) searching.value = true
})

watch(q, async (value, _, onCleanup) => {
  if (!value) return
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  try {
    const result = await interpretSearch(value, controller.signal)
    if (!controller.signal.aborted) interpreted.value = { q: value, keywords: result.keywords ?? [] }
  } catch {
    // Interpretation only explains the result; the list is searched on the server anyway.
    if (!controller.signal.aborted) interpreted.value = { q: value, keywords: [] }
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
          :placeholder="placeholder ?? '장소, 메모, 키워드로 찾기'"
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

  <div v-if="showChips" class="search-chips" aria-label="키워드로 찾기">
    <button v-for="keyword in KEYWORDS" :key="keyword.code" type="button" class="chip" @click="commit(keyword.label)">
      <span aria-hidden="true">{{ keyword.icon }}</span> {{ keyword.label }}
    </button>
  </div>

  <p v-if="q" class="search-summary" role="status">
    <template v-if="summaryKeywords.length">
      <KeywordChips :items="summaryKeywords" />
      <span>키워드와 ‘{{ q }}’ 글자로 찾았어요</span>
    </template>
    <span v-else>‘{{ q }}’ 글자로 찾았어요</span>
  </p>
</template>
