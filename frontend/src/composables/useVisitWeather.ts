import { ref, watch, type WatchSource } from 'vue'
import { apiRequest } from '../api/client'

export interface VisitWeather {
  code: number
  lowC: number
  highC: number
  timeZone: string
  provisional: boolean
}

export function useVisitWeather(visitIds: WatchSource<number[]>) {
  const weather = ref<Record<number, VisitWeather>>({})
  watch(visitIds, async (ids, _, invalidate) => {
    const controller = new AbortController()
    invalidate(() => controller.abort())
    weather.value = {}
    for (let start = 0; start < ids.length; start += 50) {
      try {
        const list = await apiRequest<Record<number, VisitWeather>>('GET', '/visits/weather', {
          query: { visitIds: ids.slice(start, start + 50).join(',') },
          signal: controller.signal,
        })
        if (controller.signal.aborted) return
        weather.value = { ...weather.value, ...list }
      } catch {
        return
      }
    }
  }, { immediate: true })
  return weather
}
