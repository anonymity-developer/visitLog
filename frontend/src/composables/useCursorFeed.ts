import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { errorMessage } from '../api/client'

export interface CursorPage<T> {
  items: T[]
  nextCursor: string | null
}

export function useCursorFeed<T>({ load, key }: {
  load(cursor: string | null, signal: AbortSignal): Promise<CursorPage<T>>
  key(item: T): string | number
}) {
  const items = shallowRef<T[]>([])
  const nextCursor = ref<string | null>(null)
  const hasMore = computed(() => nextCursor.value !== null)
  const initialLoading = ref(true)
  const loadingMore = ref(false)
  const error = ref('')
  const sentinel = ref<HTMLElement | null>(null)
  const seen = new Set<string | number>()
  let controller: AbortController | undefined

  async function request(cursor: string | null, signal: AbortSignal) {
    error.value = ''
    try {
      const page = await load(cursor, signal)
      if (signal.aborted) return
      const added: T[] = []
      for (const item of page.items) {
        const id = key(item)
        if (!seen.has(id)) {
          seen.add(id)
          added.push(item)
        }
      }
      if (added.length) items.value = [...items.value, ...added]
      nextCursor.value = page.nextCursor
    } catch (caught) {
      if (!signal.aborted) error.value = errorMessage(caught)
    } finally {
      if (!signal.aborted) {
        initialLoading.value = false
        loadingMore.value = false
      }
    }
  }

  async function reset() {
    controller?.abort()
    controller = new AbortController()
    seen.clear()
    items.value = []
    nextCursor.value = null
    initialLoading.value = true
    loadingMore.value = false
    await request(null, controller.signal)
  }

  async function loadMore() {
    if (!controller || initialLoading.value || loadingMore.value || nextCursor.value === null) return
    loadingMore.value = true
    await request(nextCursor.value, controller.signal)
  }

  watch([sentinel, hasMore, loadingMore, error], ([element, more, loading, issue], _, invalidate) => {
    if (!element || !more || loading || issue || typeof IntersectionObserver === 'undefined') return
    const observer = new IntersectionObserver((entries) => {
      if (entries.some((entry) => entry.isIntersecting)) void loadMore()
    }, { rootMargin: '160px 0px' })
    observer.observe(element)
    invalidate(() => observer.disconnect())
  }, { flush: 'post' })

  onBeforeUnmount(() => controller?.abort())
  return { items, initialLoading, loadingMore, error, hasMore, sentinel, reset, loadMore }
}
