// Minimal declarations for the parts of the Kakao Maps JavaScript SDK this app uses.
// https://apis.map.kakao.com/web/documentation/

declare const __KAKAO_MAP_JS_KEY__: string

declare namespace kakao.maps {
  function load(callback: () => void): void

  class LatLng {
    constructor(latitude: number, longitude: number)
    getLat(): number
    getLng(): number
  }

  class LatLngBounds {
    constructor()
    extend(latlng: LatLng): void
  }

  interface MapOptions {
    center: LatLng
    level?: number
  }

  class Map {
    constructor(container: HTMLElement, options: MapOptions)
    setCenter(latlng: LatLng): void
    getCenter(): LatLng
    setLevel(level: number): void
    getLevel(): number
    setBounds(bounds: LatLngBounds, paddingTop?: number, paddingRight?: number, paddingBottom?: number, paddingLeft?: number): void
    setCursor(style: string): void
    relayout(): void
  }

  interface CustomOverlayOptions {
    position: LatLng
    content: HTMLElement
    map?: Map
    clickable?: boolean
    xAnchor?: number
    yAnchor?: number
    zIndex?: number
  }

  class CustomOverlay {
    constructor(options: CustomOverlayOptions)
    setMap(map: Map | null): void
    setPosition(latlng: LatLng): void
  }

  interface MouseEvent {
    latLng: LatLng
  }

  namespace event {
    function addListener(target: Map, type: 'click', handler: (event: MouseEvent) => void): void
  }
}

interface Window {
  kakao?: { maps: typeof kakao.maps }
}
