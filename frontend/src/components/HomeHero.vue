<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { headerReveal } from '../composables/useHeaderReveal'
import { useScrollProgress } from '../composables/useScrollProgress'

/*
 * Scroll story of the home page, driven by how far the tall hero has been scrolled:
 *   0.00-0.10  cream logo on the dark brand colour (inverted)
 *   0.10-0.36  the tagline rises in under the logo
 *   0.42-0.86  colours turn back, the logo flies into the header wordmark,
 *              the tagline settles as the page title and the carousel rises in
 *   0.86-1.00  header, title and carousel hold before the page scrolls on
 * Reduced motion or a short viewport shows only the final state.
 */
const MORPH_START = 0.42
const MORPH_END = 0.86

const CREAM = [247, 244, 237]
const BRAND = [40, 82, 58]
const BRAND_STRONG = [33, 74, 52]
const DOT_ON_DARK = [240, 150, 112]
const DOT = [177, 78, 50]

const root = ref<HTMLElement>()
const stage = ref<HTMLElement>()
const backdrop = ref<HTMLElement>()
const logo = ref<HTMLElement>()
const title = ref<HTMLElement>()
const panel = ref<HTMLElement>()
const cue = ref<HTMLElement>()
const animated = ref(false)

const geometry = {
  logo: { x: 0, y: 0, scale: 1 },
  title: { x: 0, y: 0 },
}
let progress = 0
let motionQuery: MediaQueryList | undefined
let observer: ResizeObserver | undefined

const segment = (value: number, start: number, end: number) =>
  Math.min(1, Math.max(0, (value - start) / (end - start)))
const ease = (t: number) => t * t * (3 - 2 * t)
const mix = (from: number[], to: number[], t: number) =>
  `rgb(${from.map((channel, i) => Math.round(channel + (to[i] - channel) * t)).join(' ')})`

const elements = () => [backdrop.value, logo.value, title.value, panel.value, cue.value]

function clearStyles() {
  for (const el of elements()) el?.removeAttribute('style')
  panel.value?.classList.remove('is-idle')
}

function render(value: number) {
  progress = value
  const [back, mark, heading, content, hint] = elements()
  if (!animated.value || !back || !mark || !heading || !content || !hint) {
    headerReveal.value = 1
    return
  }
  const rise = ease(segment(value, 0.1, 0.36))
  const morph = segment(value, MORPH_START, MORPH_END)
  const tone = ease(segment(morph, 0, 0.7))
  const fly = ease(segment(morph, 0, 0.8))
  const handOff = segment(morph, 0.8, 1)
  const settle = ease(segment(morph, 0, 0.75))
  const show = segment(morph, 0.45, 1)

  back.style.opacity = String(1 - tone)

  const { x, y, scale } = geometry.logo
  mark.style.transform = `translate(${x * fly}px, ${y * fly}px) scale(${1 + (scale - 1) * fly})`
  mark.style.color = mix(CREAM, BRAND, tone)
  mark.style.setProperty('--dot', mix(DOT_ON_DARK, DOT, tone))
  mark.style.opacity = String(1 - handOff)

  const away = 1 - settle
  heading.style.transform = `translate(${geometry.title.x * away}px, ${(geometry.title.y + 40 * (1 - rise)) * away}px)`
  heading.style.opacity = String(rise)
  heading.style.color = mix(CREAM, BRAND_STRONG, tone)

  content.style.opacity = String(show)
  content.style.transform = `translateY(${(1 - ease(show)) * 48}px)`
  content.classList.toggle('is-idle', show < 0.5)

  hint.style.opacity = String(1 - segment(value, 0, 0.08))
  headerReveal.value = handOff
}

/** Measures untransformed boxes relative to the stuck stage, whose top is then the viewport top. */
function measure() {
  const box = stage.value
  const mark = logo.value
  const heading = title.value
  const wordmark = document.querySelector('.site-header .wordmark')
  if (!animated.value || !box || !mark || !heading || !wordmark) return
  mark.style.transform = 'none'
  heading.style.transform = 'none'
  const s = box.getBoundingClientRect()
  const l = mark.getBoundingClientRect()
  const t = heading.getBoundingClientRect()
  const w = wordmark.getBoundingClientRect()
  if (l.width) {
    const scale = w.width / l.width
    geometry.logo = {
      scale,
      x: w.left - l.left,
      y: w.top + (w.height - l.height * scale) / 2 - (l.top - s.top),
    }
  }
  geometry.title = {
    x: s.left + s.width / 2 - (t.left + t.width / 2),
    y: l.bottom + 20 - t.top,
  }
  render(progress)
}

const { refresh } = useScrollProgress(root, render)

function updateMode() {
  const next = !!motionQuery && !motionQuery.matches
  if (next === animated.value) return
  animated.value = next
  if (!next) clearStyles()
  requestAnimationFrame(() => {
    measure()
    refresh()
  })
}

/** Keyboard focus inside the carousel jumps to the settled state so nothing focused is hidden. */
function revealPanel() {
  const el = root.value
  if (!animated.value || !el || progress >= MORPH_END) return
  const top = el.getBoundingClientRect().top + window.scrollY
  window.scrollTo({ top: top + (el.offsetHeight - window.innerHeight) * (MORPH_END + 0.04), behavior: 'auto' })
}

onMounted(() => {
  motionQuery = window.matchMedia('(prefers-reduced-motion: reduce), (max-height: 599px)')
  motionQuery.addEventListener('change', updateMode)
  updateMode()
  observer = new ResizeObserver(measure)
  if (stage.value) observer.observe(stage.value)
  const header = document.querySelector('.site-header')
  if (header) observer.observe(header)
  void document.fonts?.ready.then(measure)
})
onBeforeUnmount(() => {
  motionQuery?.removeEventListener('change', updateMode)
  observer?.disconnect()
  headerReveal.value = 1
})
</script>

<template>
  <section ref="root" class="hero" :class="{ 'is-animated': animated }" aria-labelledby="hero-title">
    <div ref="stage" class="hero-stage">
      <div ref="backdrop" class="hero-backdrop" aria-hidden="true"></div>
      <p ref="logo" class="hero-logo" aria-hidden="true">VisitLog<span>.</span></p>
      <p ref="cue" class="hero-cue" aria-hidden="true">스크롤해서 펼쳐 보기 <span>↓</span></p>

      <div class="hero-content">
        <h1 id="hero-title" ref="title" class="hero-title">사진으로 기록하는 그날의 순간</h1>
        <div ref="panel" class="hero-panel" @focusin="revealPanel">
          <slot />
        </div>
      </div>
    </div>
  </section>
</template>
