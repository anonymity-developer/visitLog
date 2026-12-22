import { onBeforeUnmount, ref, watch, type Ref } from 'vue'

/**
 * Makes a horizontal scroll-snap rail feel like a carousel: it advances one tile every few seconds,
 * wraps at the end, pauses while the user hovers, touches or focuses it, and can be dragged with a mouse.
 * Auto-advance is off for prefers-reduced-motion.
 */
export function useAutoRail(rail: Ref<HTMLElement | null | undefined>, intervalMs = 3500) {
  const atStart = ref(true)
  const atEnd = ref(false)
  let timer: number | undefined
  let paused = false
  const reduced = window.matchMedia('(prefers-reduced-motion: reduce)')

  function tileStep(el: HTMLElement) {
    const first = el.firstElementChild as HTMLElement | null
    if (!first) return el.clientWidth
    const gap = parseFloat(getComputedStyle(el).columnGap) || 0
    return first.offsetWidth + gap
  }

  function updateEdges() {
    const el = rail.value
    if (!el) return
    atStart.value = el.scrollLeft <= 2
    atEnd.value = el.scrollLeft + el.clientWidth >= el.scrollWidth - 2
  }

  function step(direction: 1 | -1) {
    const el = rail.value
    if (!el) return
    if (direction === 1 && atEnd.value) el.scrollTo({ left: 0, behavior: 'smooth' })
    else if (direction === -1 && atStart.value) el.scrollTo({ left: el.scrollWidth, behavior: 'smooth' })
    else el.scrollBy({ left: direction * tileStep(el), behavior: 'smooth' })
  }

  function schedule() {
    window.clearInterval(timer)
    if (reduced.matches) return
    timer = window.setInterval(() => {
      const el = rail.value
      if (!paused && el && el.scrollWidth > el.clientWidth + 2 && document.visibilityState === 'visible') step(1)
    }, intervalMs)
  }

  const pause = () => { paused = true }
  const resume = () => { paused = false }

  // Mouse drag; touch already scrolls natively.
  let drag: { x: number; left: number; moved: boolean } | null = null
  function onPointerDown(event: PointerEvent) {
    const el = rail.value
    if (!el || event.pointerType !== 'mouse' || event.button !== 0) return
    drag = { x: event.clientX, left: el.scrollLeft, moved: false }
    el.style.scrollSnapType = 'none'
  }
  function onPointerMove(event: PointerEvent) {
    const el = rail.value
    if (!el || !drag) return
    const dx = event.clientX - drag.x
    if (Math.abs(dx) > 4) drag.moved = true
    el.scrollLeft = drag.left - dx
  }
  function onPointerUp() {
    const el = rail.value
    if (!el || !drag) return
    el.style.scrollSnapType = ''
    // Swallow the click that ends a drag so it does not open a tile.
    if (drag.moved) el.addEventListener('click', (e) => { e.preventDefault(); e.stopPropagation() }, { capture: true, once: true })
    drag = null
  }

  const listeners: Array<[string, EventListener]> = [
    ['scroll', updateEdges as EventListener],
    ['pointerenter', pause], ['pointerleave', () => { resume(); onPointerUp() }],
    ['touchstart', pause], ['touchend', () => window.setTimeout(resume, 4000)],
    ['focusin', pause], ['focusout', resume],
    ['pointerdown', onPointerDown as EventListener], ['pointermove', onPointerMove as EventListener],
    ['pointerup', onPointerUp],
  ]

  watch(rail, (el, previous) => {
    for (const [name, fn] of listeners) previous?.removeEventListener(name, fn)
    if (!el) return
    for (const [name, fn] of listeners) el.addEventListener(name, fn, { passive: true })
    updateEdges()
    schedule()
  }, { flush: 'post' })

  onBeforeUnmount(() => {
    window.clearInterval(timer)
    for (const [name, fn] of listeners) rail.value?.removeEventListener(name, fn)
  })

  return { atStart, atEnd, step }
}
