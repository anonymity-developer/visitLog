/**
 * "다녀왔어요": a place the user chose before uploading, remembered per upload batch on this device so
 * the drafts screen can offer it. It is only a suggestion; a batch may hold photos from several places.
 */
export interface PlannedPlace {
  id: number
  name: string
}

const KEY = 'visitlog.batchPlaces'
const LIMIT = 20

function read(): Record<string, PlannedPlace> {
  try {
    const value = JSON.parse(localStorage.getItem(KEY) ?? '{}')
    return value && typeof value === 'object' ? value : {}
  } catch {
    return {}
  }
}

export function rememberBatchPlace(batchId: number, place: PlannedPlace) {
  const entries = Object.entries(read()).filter(([id]) => id !== String(batchId)).slice(-(LIMIT - 1))
  entries.push([String(batchId), { id: place.id, name: place.name }])
  localStorage.setItem(KEY, JSON.stringify(Object.fromEntries(entries)))
}

export function batchPlace(batchId: number): PlannedPlace | null {
  const place = read()[String(batchId)]
  return place && Number.isInteger(place.id) && typeof place.name === 'string' ? place : null
}
