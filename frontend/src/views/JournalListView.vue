<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ChevronRight } from 'lucide-vue-next'
import { RouterLink } from 'vue-router'
import { listJournalPage, moodFor, type Journal } from '../api/journals'
import FeedFooter from '../components/FeedFooter.vue'
import DateFilterBar from '../components/DateFilterBar.vue'
import ListOrderToggle from '../components/ListOrderToggle.vue'
import StateMessage from '../components/StateMessage.vue'
import { useCursorFeed } from '../composables/useCursorFeed'
import { formatLocalDate, formatMonthHeading, useDateFilter } from '../composables/useDateFilter'

const order = ref<'newest' | 'oldest'>('newest')
// Same date filter as the timeline and the map.
const filter = useDateFilter()
const { items, initialLoading, loadingMore, error, hasMore, sentinel, reset, loadMore } = useCursorFeed<Journal>({
  load: (cursor, signal) => filter.isValid.value
    ? listJournalPage({ order: order.value, cursor, limit: 20, ...filter.query.value }, signal)
    : Promise.resolve({ items: [], nextCursor: null }),
  key: ({ localDate }) => localDate,
})

/** Entries grouped by month (YYYY-MM), in the order the feed returns them. */
const months = computed(() => {
  const groups: { month: string; items: Journal[] }[] = []
  for (const entry of items.value) {
    const month = entry.localDate.slice(0, 7)
    const last = groups[groups.length - 1]
    if (last?.month === month) last.items.push(entry)
    else groups.push({ month, items: [entry] })
  }
  return groups
})

watch([order, filter.from, filter.to], () => void reset(), { immediate: true })
</script>

<template>
  <!-- The tab bar names the screen, so the title is for screen readers only. -->
  <h1 class="sr-only">일기</h1>
  <DateFilterBar class="list-filter" />
  <div class="list-toolbar">
    <ListOrderToggle v-model="order" aria-label="일기 정렬" />
    <RouterLink to="/journal/write" class="button button-small button-primary">일기 쓰기</RouterLink>
  </div>

  <StateMessage v-if="initialLoading" kind="loading" title="일기를 불러오는 중이에요" />
  <StateMessage v-else-if="error && !items.length" kind="error"
    title="일기를 불러오지 못했어요" :description="error" @retry="reset" />
  <StateMessage v-else-if="!items.length" kind="empty"
    :title="filter.from.value || filter.to.value ? '이 기간에 쓴 일기가 없어요' : '아직 작성한 일기가 없어요'"
    description="기억하고 싶은 하루를 남겨 보세요." />

  <ol v-if="items.length" class="journal-months">
    <li v-for="group in months" :key="group.month">
      <header class="group-header">
        <h2 class="tnum">{{ formatMonthHeading(`${group.month}-01`) }}</h2>
      </header>
      <ol class="journal-list">
        <li v-for="entry in group.items" :key="entry.localDate">
          <RouterLink :to="{ name: 'day', params: { localDate: entry.localDate } }" class="diary-card press">
            <span class="diary-card-mood" aria-hidden="true">{{ moodFor(entry.mood)?.icon ?? '📔' }}</span>
            <span class="cell-main">
              <span class="cell-title">{{ entry.title || (moodFor(entry.mood) ? `${moodFor(entry.mood)?.label} 하루` : '제목 없는 일기') }}</span>
              <span class="cell-sub tnum">
                <time :datetime="entry.localDate">{{ formatLocalDate(entry.localDate) }}</time>
                <template v-if="moodFor(entry.mood)"> · {{ moodFor(entry.mood)?.label }}</template>
              </span>
              <span v-if="entry.body" class="diary-card-body">{{ entry.body }}</span>
            </span>
            <ChevronRight class="cell-chevron" :size="20" aria-hidden="true" />
          </RouterLink>
        </li>
      </ol>
    </li>
  </ol>

  <div v-if="hasMore && items.length" ref="sentinel">
    <FeedFooter :loading="loadingMore" :error="error" @load="loadMore" />
  </div>
</template>

<style scoped>
.journal-months { margin: 0; padding: 0; list-style: none; }
.journal-months > li { margin-top: 4px; }
.journal-list { display: grid; gap: 10px; margin: 0; padding: 0; list-style: none; }
</style>
