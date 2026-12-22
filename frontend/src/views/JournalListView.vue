<script setup lang="ts">
import { ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { listJournalPage, moodFor, type Journal } from '../api/journals'
import FeedFooter from '../components/FeedFooter.vue'
import DateFilterBar from '../components/DateFilterBar.vue'
import ListOrderToggle from '../components/ListOrderToggle.vue'
import SearchBar from '../components/SearchBar.vue'
import StateMessage from '../components/StateMessage.vue'
import { useCursorFeed } from '../composables/useCursorFeed'
import { formatLocalDate, useDateFilter } from '../composables/useDateFilter'
import { useSearchQuery } from '../composables/useSearchQuery'

const order = ref<'newest' | 'oldest'>('newest')
// Same date filter as the timeline and the map.
const filter = useDateFilter()
const { q } = useSearchQuery()
const { items, initialLoading, loadingMore, error, hasMore, sentinel, reset, loadMore } = useCursorFeed<Journal>({
  load: (cursor, signal) => filter.isValid.value
    ? listJournalPage({ order: order.value, cursor, limit: 20, ...filter.query.value, q: q.value || undefined }, signal)
    : Promise.resolve({ items: [], nextCursor: null }),
  key: ({ localDate }) => localDate,
})

watch([order, filter.from, filter.to, q], () => void reset(), { immediate: true })
</script>

<template>
  <!-- The tab bar names the screen, so the title is for screen readers only. -->
  <h1 class="sr-only">일기</h1>
  <DateFilterBar class="list-filter" />
  <SearchBar placeholder="제목, 내용, 키워드로 찾기">
    <RouterLink to="/journal/write" class="button button-small button-primary">일기 쓰기</RouterLink>
    <ListOrderToggle v-model="order" aria-label="일기 정렬" />
  </SearchBar>

  <StateMessage v-if="initialLoading" kind="loading" title="일기를 불러오는 중이에요" />
  <StateMessage v-else-if="error && !items.length" kind="error"
    title="일기를 불러오지 못했어요" :description="error" @retry="reset" />
  <StateMessage v-else-if="!items.length && q" kind="empty"
    :title="`‘${q}’에 맞는 기록이 없어요`" description="다른 단어나 키워드로 찾아 보세요." />
  <StateMessage v-else-if="!items.length" kind="empty"
    :title="filter.from.value || filter.to.value ? '이 기간에 쓴 일기가 없어요' : '아직 작성한 일기가 없어요'"
    description="기억하고 싶은 하루를 남겨 보세요.">
    <RouterLink to="/journal/write" class="button">첫 일기 쓰기</RouterLink>
  </StateMessage>

  <ol v-if="items.length" class="journal-list">
    <li v-for="entry in items" :key="entry.localDate">
      <RouterLink :to="{ name: 'day', params: { localDate: entry.localDate } }" class="journal-entry">
        <div class="journal-entry-date">
          <time :datetime="entry.localDate">{{ formatLocalDate(entry.localDate) }}</time>
          <span v-if="entry.mood" class="journal-entry-mood">
            <span aria-hidden="true">{{ moodFor(entry.mood)?.icon }}</span> {{ moodFor(entry.mood)?.label }}
          </span>
        </div>
        <h2>{{ entry.title || '하루 일기' }}</h2>
        <p v-if="entry.body">{{ entry.body }}</p>
      </RouterLink>
    </li>
  </ol>

  <div v-if="hasMore && items.length" ref="sentinel">
    <FeedFooter :loading="loadingMore" :error="error" @load="loadMore" />
  </div>
</template>

<style scoped>
.journal-entry-date {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: .75rem;
}

.journal-list {
  display: grid;
  gap: .65rem;
  margin: 0;
  padding: 0;
  list-style: none;
}

.journal-entry {
  display: block;
  min-width: 0;
  padding: 18px 20px;
  border: 0;
  border-radius: var(--r-card, 20px);
  background: var(--surface);
  color: var(--ink);
  text-decoration: none;
  overflow-wrap: anywhere;
}

.journal-entry:active {
  transform: scale(.98);
}

.journal-entry-date {
  color: var(--muted);
  gap: .35rem;
  font-size: .875rem;
}

.journal-entry-mood {
  padding: .125rem .45rem;
  background: var(--soft);
  border-radius: 999px;
}

.journal-entry h2 {
  margin: .5rem 0 0;
  color: var(--brand-strong);
  font-size: 1.15rem;
}

.journal-entry p {
  margin: .3rem 0 0;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
  color: var(--ink-soft);
}

</style>
