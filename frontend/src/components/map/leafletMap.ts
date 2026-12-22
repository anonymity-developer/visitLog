import * as L from 'leaflet'
import 'leaflet/dist/leaflet.css'
import { pinElement, type LatLng, type MapHandle, type MapOptions, type PinMarker } from './types'

const toLeaflet = (p: LatLng): L.LatLngTuple => [p.latitude, p.longitude]

export function createLeafletMap(container: HTMLElement, options: MapOptions): MapHandle {
  const map = L.map(container, { center: toLeaflet(options.center), zoom: options.zoom })
  L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 19,
    attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors',
  }).addTo(map)
  const pinLayer = L.layerGroup().addTo(map)
  let point: L.CircleMarker | null = null
  let ring: L.CircleMarker | null = null

  return {
    provider: 'leaflet',
    setPins(pins: PinMarker[]) {
      pinLayer.clearLayers()
      for (const pin of pins) {
        const icon = L.divIcon({ className: 'map-pin-icon', html: pinElement(pin), iconSize: [36, 44], iconAnchor: [18, 42] })
        L.marker(toLeaflet(pin.position), { icon, keyboard: false }).addTo(pinLayer)
      }
    },
    setPoint(position) {
      if (!position) {
        point?.remove()
        point = null
      } else if (point) {
        point.setLatLng(toLeaflet(position))
      } else {
        point = L.circleMarker(toLeaflet(position), { radius: 9, color: '#1f5a3a', weight: 3, fillColor: '#3f8d5d',
          fillOpacity: 0.85 }).addTo(map)
      }
    },
    setRing(position) {
      ring?.remove()
      ring = position
        ? L.circleMarker(toLeaflet(position), { radius: 10, color: '#634098', dashArray: '3 3', fill: false,
          interactive: false }).addTo(map)
        : null
    },
    setView(position, zoom) {
      map.setView(toLeaflet(position), zoom)
    },
    fitTo(positions, maxZoom) {
      map.fitBounds(positions.map(toLeaflet), { padding: [40, 40], maxZoom })
    },
    getZoom: () => map.getZoom(),
    onClick(handler) {
      map.on('click', (event: L.LeafletMouseEvent) => {
        const { lat, lng } = event.latlng.wrap()
        handler({ latitude: lat, longitude: lng })
      })
    },
    relayout: () => map.invalidateSize(),
    destroy: () => map.remove(),
  }
}
