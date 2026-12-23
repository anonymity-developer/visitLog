import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'

/** Server limit for `q` after trimming. */
export const SEARCH_MAX_LENGTH = 50

const normalize = (value: unknown) => (typeof value === 'string' ? value.trim().slice(0, SEARCH_MAX_LENGTH) : '')

/**
 * The committed list search lives in the route query `?q=` so refresh and links keep it.
 * Other query keys (`unknown`) and the hash are preserved.
 */
export function useSearchQuery() {
  const route = useRoute()
  const router = useRouter()
  const q = computed(() => normalize(route.query.q))

  function setQuery(text: string) {
    const next = normalize(text)
    if (next === q.value) return Promise.resolve()
    const query = { ...route.query }
    if (next) query.q = next
    else delete query.q
    return router.replace({ query, hash: route.hash }).then(() => undefined)
  }

  return { q, setQuery }
}
