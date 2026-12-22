import { ref, watch, type WatchSource } from 'vue'
import { apiRequest } from '../api/client'

export interface VisitWeather {
  code: number
  lowC: number
  highC: number
  timeZone: string
  provisional: boolean
  areaKey: string
}

export function useVisitWeather(visitIds: WatchSource<number[]>, options: { appendOnly?: boolean } = {}) {
  const weather = ref<Record<number, VisitWeather>>({})
  const checked = new Set<number>()
  watch(visitIds, async (ids, previous, invalidate) => {
    const controller = new AbortController()
    let poll: number | undefined
    const { signal } = controller
    invalidate(() => {
      controller.abort()
      window.clearTimeout(poll)
    })
    const appending = options.appendOnly && previous && ids.length > previous.length
      && previous.every((id, index) => ids[index] === id)
    if (!appending) {
      checked.clear()
      weather.value = {}
    }
    async function load(requested: number[]) {
      for (let start = 0; start < requested.length; start += 50) {
        const batch = requested.slice(start, start + 50)
        const list = await apiRequest<Record<number, VisitWeather>>('GET', '/visits/weather', {
          query: { visitIds: batch.join(',') },
          signal,
        })
        if (signal.aborted) return
        weather.value = { ...weather.value, ...list }
        for (const id of batch) checked.add(id)
      }
    }
    function schedule(requested: number[], remaining: number) {
      const missing = requested.filter((id) => !weather.value[id]).slice(0, 50)
      if (remaining === 0 || !missing.length || signal.aborted) return
      poll = window.setTimeout(async () => {
        try {
          await load(missing)
          schedule(requested, remaining - 1)
        } catch {
          // The visit remains usable when a weather lookup is unavailable.
        }
      }, 4500)
    }
    if (!ids.length) return
    try {
      const requested = ids.filter((id) => !checked.has(id))
      await load(requested)
      if (signal.aborted || ids.every((id) => weather.value[id])) return
      const { weatherLookup } = await apiRequest<{ weatherLookup: boolean }>('GET', '/visits/weather/capabilities', { signal })
      if (weatherLookup) {
        // Give newly appended visits first turn without abandoning older pending lookups.
        schedule([...new Set([...requested, ...ids])], 4)
      }
    } catch {
      // The visit remains usable when a weather lookup is unavailable.
    }
  }, { immediate: true })
  return weather
}
