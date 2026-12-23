import type { Photo, Place, Visit } from '../types/api'

/** One place with every confirmed visit there, newest first. */
export interface PlaceSummary {
  place: Place
  visits: Visit[]
  /** Latest known visit date, or null when every visit there has no date. */
  latestDate: string | null
  /** Average of the owner's own ratings; null when none were given. */
  rating: number | null
  /** Up to `limit` photos across visits, newest visit first. */
  photos: Photo[]
  /** Most recent non-empty note. */
  latestNote: string | null
  hasCoordinates: boolean
  category: PlaceCategory
  region: string
}

export type PlaceSort = 'recent' | 'frequent' | 'rating'

export const PLACE_SORTS: { value: PlaceSort; label: string }[] = [
  { value: 'recent', label: '최근 간 곳' },
  { value: 'frequent', label: '자주 간 곳' },
  { value: 'rating', label: '별점 높은 곳' },
]

/** Newest first; unknown dates last, then by time and id. */
export function compareVisitsNewest(a: Visit, b: Visit): number {
  if (a.localDate !== b.localDate) {
    if (a.localDate === null) return 1
    if (b.localDate === null) return -1
    return a.localDate < b.localDate ? 1 : -1
  }
  if (a.localTime !== b.localTime) {
    if (a.localTime === null) return 1
    if (b.localTime === null) return -1
    return a.localTime < b.localTime ? 1 : -1
  }
  return b.id - a.id
}

export function summarizePlace(place: Place, visits: Visit[], photoLimit = 3): PlaceSummary {
  const sorted = [...visits].sort(compareVisitsNewest)
  const scores = sorted.map((visit) => visit.rating).filter((rating): rating is number => typeof rating === 'number')
  return {
    place,
    visits: sorted,
    latestDate: sorted.find((visit) => visit.localDate)?.localDate ?? null,
    rating: scores.length ? scores.reduce((sum, score) => sum + score, 0) / scores.length : null,
    photos: sorted.flatMap((visit) => visit.photos).slice(0, photoLimit),
    latestNote: sorted.find((visit) => visit.note?.trim())?.note?.trim() ?? null,
    hasCoordinates: place.latitude !== null && place.longitude !== null,
    category: placeCategory(place),
    region: placeRegion(place),
  }
}

/** Groups confirmed visits by place. Visits without a place are returned separately. */
export function groupByPlace(visits: Visit[]): { places: PlaceSummary[]; unplaced: Visit[] } {
  const byPlace = new Map<number, { place: Place; visits: Visit[] }>()
  const unplaced: Visit[] = []
  for (const visit of visits) {
    if (!visit.place) {
      unplaced.push(visit)
      continue
    }
    const entry = byPlace.get(visit.place.id)
    if (entry) entry.visits.push(visit)
    else byPlace.set(visit.place.id, { place: visit.place, visits: [visit] })
  }
  return {
    places: [...byPlace.values()].map(({ place, visits: list }) => summarizePlace(place, list)),
    unplaced: unplaced.sort(compareVisitsNewest),
  }
}

function byLatest(a: PlaceSummary, b: PlaceSummary): number {
  if (a.latestDate === b.latestDate) return a.place.name.localeCompare(b.place.name, 'ko')
  if (a.latestDate === null) return 1
  if (b.latestDate === null) return -1
  return a.latestDate < b.latestDate ? 1 : -1
}

export function sortPlaces(places: PlaceSummary[], sort: PlaceSort): PlaceSummary[] {
  const list = [...places]
  if (sort === 'frequent') return list.sort((a, b) => b.visits.length - a.visits.length || byLatest(a, b))
  if (sort === 'rating') {
    return list.sort((a, b) => {
      if (a.rating === b.rating) return byLatest(a, b)
      if (a.rating === null) return 1
      if (b.rating === null) return -1
      return b.rating - a.rating
    })
  }
  return list.sort(byLatest)
}

// ---------------------------------------------------------------- Kakao category and region

/** Kakao Local category group codes, named as Kakao names them. */
const KAKAO_GROUPS: Record<string, string> = {
  MT1: '대형마트', CS2: '편의점', PS3: '어린이집·유치원', SC4: '학교', AC5: '학원', PK6: '주차장',
  OL7: '주유소·충전소', SW8: '지하철역', BK9: '은행', CT1: '문화시설', AG2: '중개업소', PO3: '공공기관',
  AT4: '관광명소', AD5: '숙박', FD6: '음식점', CE7: '카페', HP8: '병원', PM9: '약국',
}

export const UNCATEGORIZED = '분류 없음'

export interface PlaceCategory {
  /** Filter chip label: Kakao's group name, else the first step of its category path. */
  label: string
  /** The next step under the label, e.g. 한식 under 음식점; null when there is none. */
  detail: string | null
}

export function placeCategory(place: Place): PlaceCategory {
  // Kakao writes some steps as "교육,학문"; show them as "교육·학문".
  const path = (place.categoryName ?? '').split('>').map((part) => part.trim().replace(/\s*,\s*/g, '·')).filter(Boolean)
  const group = place.categoryCode ? KAKAO_GROUPS[place.categoryCode] : undefined
  const label = group ?? path[0] ?? UNCATEGORIZED
  const index = path.indexOf(label)
  const detail = index >= 0 ? path[index + 1] ?? null : group ? path[path.length - 1] ?? null : path[1] ?? null
  return { label, detail: detail && detail !== label ? detail : null }
}

export const UNKNOWN_REGION = '지역 미정'

/** "서울 강남구" from a Kakao address; the first two words are the province and the city or district. */
export function placeRegion(place: Place): string {
  const words = (place.address ?? '').trim().split(/\s+/).filter(Boolean)
  return words.length >= 2 ? `${words[0]} ${words[1]}` : UNKNOWN_REGION
}

/** Places grouped by region, regions in the order their first place appears in `places`; unknown last. */
export function groupByRegion(places: PlaceSummary[]): { region: string; places: PlaceSummary[] }[] {
  const groups = new Map<string, PlaceSummary[]>()
  for (const summary of places) {
    const list = groups.get(summary.region)
    if (list) list.push(summary)
    else groups.set(summary.region, [summary])
  }
  const result = [...groups].map(([region, list]) => ({ region, places: list }))
  return [...result.filter((group) => group.region !== UNKNOWN_REGION), ...result.filter((group) => group.region === UNKNOWN_REGION)]
}

/** Category chips with counts, most places first; 분류 없음 last. */
export function categoryCounts(places: PlaceSummary[]): { label: string; count: number }[] {
  const counts = new Map<string, number>()
  for (const summary of places) counts.set(summary.category.label, (counts.get(summary.category.label) ?? 0) + 1)
  return [...counts].map(([label, count]) => ({ label, count }))
    .sort((a, b) => Number(a.label === UNCATEGORIZED) - Number(b.label === UNCATEGORIZED) || b.count - a.count || a.label.localeCompare(b.label, 'ko'))
}
