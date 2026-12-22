<script setup lang="ts">
import { ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { listJournalPage, moodFor, type Journal } from '../api/journals'
import FeedFooter from '../components/FeedFooter.vue'
import ListOrderToggle from '../components/ListOrderToggle.vue'
import StateMessage from '../components/StateMessage.vue'
import { useCursorFeed } from '../composables/useCursorFeed'
import { formatLocalDate } from '../composables/useDateFilter'

const order = ref<'newest' | 'oldest'>('newest')
const { items, initialLoading, loadingMore, error, hasMore, sentinel, reset, loadMore } = useCursorFeed<Journal>({
  load: (cursor, signal) => listJournalPage({ order: order.value, cursor, limit: 20 }, signal),
  key: ({ localDate }) => localDate,
})

watch(order, () => void reset(), { immediate: true })
</script>

<template>
  <header class="page-head journal-head">
    <h1>하루 일기</h1>
    <RouterLink to="/journal/write" class="button button-primary">새 일기 쓰기</RouterLink>
  </header>

  <div class="journal-sort">
    <ListOrderToggle v-model="order" />
  </div>

  <StateMessage v-if="initialLoading" kind="loading" title="일기를 불러오는 중이에요" />
  <StateMessage v-else-if="error && !items.length" kind="error"
    title="일기를 불러오지 못했어요" :description="error" @retry="reset" />
  <StateMessage v-else-if="!items.length" kind="empty"
    title="아직 작성한 일기가 없어요" description="기억하고 싶은 하루를 남겨 보세요.">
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
.journal-head,
.journal-entry-date {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: .75rem;
}

.journal-sort {
  display: flex;
  justify-content: flex-end;
  margin-bottom: .75rem;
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
  padding: 1rem 1.125rem;
  border: 1px solid var(--line);
  border-radius: .8rem;
  background: var(--surface);
  color: var(--ink);
  text-decoration: none;
  overflow-wrap: anywhere;
}

.journal-entry:hover {
  border-color: var(--line-strong);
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
