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

export function useVisitWeather(visitIds: WatchSource<number[]>) {
  const weather = ref<Record<number, VisitWeather>>({})
  watch(visitIds, async (ids, _, invalidate) => {
    const controller = new AbortController()
    let poll: number | undefined
    const { signal } = controller
    invalidate(() => {
      controller.abort()
      window.clearTimeout(poll)
    })
    weather.value = {}
    async function load(requested: number[]) {
      for (let start = 0; start < requested.length; start += 50) {
        const list = await apiRequest<Record<number, VisitWeather>>('GET', '/visits/weather', {
          query: { visitIds: requested.slice(start, start + 50).join(',') },
          signal,
        })
        if (signal.aborted) return
        weather.value = { ...weather.value, ...list }
      }
    }
    function schedule(remaining: number) {
      const missing = ids.filter((id) => !weather.value[id]).slice(0, 50)
      if (remaining === 0 || !missing.length || signal.aborted) return
      poll = window.setTimeout(async () => {
        try {
          await load(missing)
          schedule(remaining - 1)
        } catch {
          // The visit remains usable when a weather lookup is unavailable.
        }
      }, 4500)
    }
    if (!ids.length) return
    try {
      await load(ids)
      if (signal.aborted || ids.every((id) => weather.value[id])) return
      const { weatherLookup } = await apiRequest<{ weatherLookup: boolean }>('GET', '/visits/weather/capabilities', { signal })
      if (weatherLookup) schedule(4)
    } catch {
      // The visit remains usable when a weather lookup is unavailable.
    }
  }, { immediate: true })
  return weather
}
