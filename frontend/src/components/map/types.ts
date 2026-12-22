export interface LatLng {
  latitude: number
  longitude: number
}

export interface PinMarker {
  position: LatLng
  count: number
  selected: boolean
  /** User-entered place name. Only ever written with textContent / attributes. */
  label: string
  onClick: () => void
}

export interface MapOptions {
  center: LatLng
  /** Leaflet-style zoom (bigger is closer). Kakao levels are converted inside the adapter. */
  zoom: number
  cursor?: string
}

/** The small surface both map providers implement, so views do not depend on either SDK. */
export interface MapHandle {
  readonly provider: 'kakao' | 'leaflet'
  setPins(pins: PinMarker[]): void
  /** Solid dot for a chosen location; null removes it. */
  setPoint(position: LatLng | null): void
  /** Dashed ring for a preview location; null removes it. */
  setRing(position: LatLng | null): void
  setView(position: LatLng, zoom: number): void
  fitTo(positions: LatLng[], maxZoom: number): void
  getZoom(): number
  onClick(handler: (position: LatLng) => void): void
  /** Call after the container changes size (e.g. shown inside a dialog). */
  relayout(): void
  destroy(): void
}

export const DEFAULT_CENTER: LatLng = { latitude: 36.5, longitude: 127.8 } // South Korea overview
export const DEFAULT_ZOOM = 6

export function pinElement(pin: PinMarker): HTMLButtonElement {
  // Only the count goes into markup; the place name is set as an attribute (user input).
  const button = document.createElement('button')
  button.type = 'button'
  button.className = 'map-pin'
  button.title = `${pin.label} · 방문 ${pin.count}번`
  button.setAttribute('aria-label', button.title)
  const body = document.createElement('span')
  body.className = pin.selected ? 'map-pin-body is-selected' : 'map-pin-body'
  const count = document.createElement('span')
  count.className = 'map-pin-count'
  count.textContent = String(Number(pin.count))
  body.append(count)
  button.append(body)
  button.addEventListener('click', (event) => {
    event.stopPropagation()
    pin.onClick()
  })
  return button
}
