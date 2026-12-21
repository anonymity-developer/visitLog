import * as L from 'leaflet'

export const DEFAULT_CENTER: L.LatLngTuple = [36.5, 127.8] // South Korea overview
export const DEFAULT_ZOOM = 6

export function createTileLayer(): L.TileLayer {
  return L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 19,
    attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors',
  })
}
