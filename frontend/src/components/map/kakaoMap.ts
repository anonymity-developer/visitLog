import { pinElement, type LatLng, type MapHandle, type MapOptions, type PinMarker } from './types'

// Kakao uses levels 1 (closest) to 14 (widest); Leaflet zoom z is roughly level 20 - z.
const MIN_LEVEL = 1
const MAX_LEVEL = 14
const toLevel = (zoom: number) => Math.min(MAX_LEVEL, Math.max(MIN_LEVEL, Math.round(20 - zoom)))
const toZoom = (level: number) => 20 - level

const SDK_TIMEOUT_MS = 8000
let sdk: Promise<typeof kakao.maps | null> | null = null

/** Resolves to the SDK, or null when no key is set or the SDK cannot load (unregistered domain, offline). */
export function loadKakaoMaps(): Promise<typeof kakao.maps | null> {
  const key = __KAKAO_MAP_JS_KEY__
  if (!key) return Promise.resolve(null)
  sdk ??= new Promise((resolve) => {
    if (window.kakao?.maps) {
      window.kakao.maps.load(() => resolve(window.kakao!.maps))
      return
    }
    const timer = window.setTimeout(() => resolve(null), SDK_TIMEOUT_MS)
    const done = (value: typeof kakao.maps | null) => {
      window.clearTimeout(timer)
      resolve(value)
    }
    const script = document.createElement('script')
    script.src = `https://dapi.kakao.com/v2/maps/sdk.js?appkey=${encodeURIComponent(key)}&autoload=false`
    script.async = true
    script.onerror = () => done(null)
    script.onload = () => {
      const maps = window.kakao?.maps
      if (!maps) done(null)
      else maps.load(() => done(maps))
    }
    document.head.append(script)
  })
  return sdk
}

function overlayElement(className: string): HTMLDivElement {
  const element = document.createElement('div')
  element.className = className
  return element
}

export function createKakaoMap(maps: typeof kakao.maps, container: HTMLElement, options: MapOptions): MapHandle {
  const toKakao = (p: LatLng) => new maps.LatLng(p.latitude, p.longitude)
  const map = new maps.Map(container, { center: toKakao(options.center), level: toLevel(options.zoom) })
  if (options.cursor) map.setCursor(options.cursor)
  let pins: kakao.maps.CustomOverlay[] = []
  let point: kakao.maps.CustomOverlay | null = null
  let ring: kakao.maps.CustomOverlay | null = null

  return {
    provider: 'kakao',
    setPins(next: PinMarker[]) {
      for (const overlay of pins) overlay.setMap(null)
      pins = next.map((pin) => new maps.CustomOverlay({
        map,
        position: toKakao(pin.position),
        content: pinElement(pin),
        clickable: true,
        xAnchor: 0.5,
        yAnchor: 42 / 44,
        zIndex: pin.selected ? 2 : 1,
      }))
    },
    setPoint(position) {
      if (!position) {
        point?.setMap(null)
        point = null
      } else if (point) {
        point.setPosition(toKakao(position))
      } else {
        point = new maps.CustomOverlay({ map, position: toKakao(position), content: overlayElement('map-dot'), zIndex: 3 })
      }
    },
    setRing(position) {
      ring?.setMap(null)
      ring = position
        ? new maps.CustomOverlay({ map, position: toKakao(position), content: overlayElement('map-ring'), zIndex: 2 })
        : null
    },
    setView(position, zoom) {
      map.setLevel(toLevel(zoom))
      map.setCenter(toKakao(position))
    },
    fitTo(positions, maxZoom) {
      const bounds = new maps.LatLngBounds()
      for (const position of positions) bounds.extend(toKakao(position))
      map.setBounds(bounds, 40, 40, 40, 40)
      const minLevel = toLevel(maxZoom)
      if (map.getLevel() < minLevel) map.setLevel(minLevel)
    },
    getZoom: () => toZoom(map.getLevel()),
    onClick(handler) {
      maps.event.addListener(map, 'click', (event) => {
        handler({ latitude: event.latLng.getLat(), longitude: event.latLng.getLng() })
      })
    },
    relayout() {
      const center = map.getCenter()
      map.relayout()
      map.setCenter(center)
    },
    destroy() {
      for (const overlay of pins) overlay.setMap(null)
      point?.setMap(null)
      ring?.setMap(null)
      pins = []
      container.replaceChildren()
    },
  }
}
