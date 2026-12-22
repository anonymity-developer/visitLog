import { createKakaoMap, loadKakaoMaps } from './kakaoMap'
import type { MapHandle, MapOptions } from './types'

export * from './types'

let warned = false

/**
 * Kakao Map when VISITLOG_KAKAO_MAP_JS_KEY is set and the SDK loads for this domain;
 * otherwise Leaflet + OpenStreetMap so the map keeps working without a key.
 */
export async function createMap(container: HTMLElement, options: MapOptions): Promise<MapHandle> {
  const maps = await loadKakaoMaps()
  if (maps) return createKakaoMap(maps, container, options)
  if (__KAKAO_MAP_JS_KEY__ && !warned) {
    warned = true
    console.warn('Kakao Map SDK did not load; using OpenStreetMap. Check the JavaScript key and the registered site domain.')
  }
  const { createLeafletMap } = await import('./leafletMap')
  return createLeafletMap(container, options)
}
