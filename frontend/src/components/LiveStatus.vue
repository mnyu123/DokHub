<template>
  <div class="alert flex min-h-0 flex-row items-center gap-2 rounded-xl px-4 py-3 text-left text-sm sm:text-base" :class="liveStatus.liveOn ? 'alert-success' : 'alert-error'">
    <span class="shrink-0" aria-hidden="true">{{ liveStatus.liveOn ? '📡' : '●' }}</span>
    <div class="min-w-0">
      <p class="break-words" :class="{ 'font-semibold': liveStatus.title }">{{ headline }}</p>
      <p v-if="details" class="break-words text-xs sm:text-sm">{{ details }}</p>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { liveStatus } from '@/state/liveStatus'

const headline = computed(() => {
  if (!liveStatus.liveOn) return '지금은 오프라인입니다'
  return liveStatus.title || '방송 중 (On Air)'
})

const details = computed(() => {
  const parts = []
  if (liveStatus.liveOn) {
    if (liveStatus.category) parts.push(liveStatus.category)
    if (liveStatus.viewerCount !== null) parts.push(`${liveStatus.viewerCount.toLocaleString('ko-KR')}명 시청 중`)
    const elapsed = formatElapsed(liveStatus.startedAt, liveStatus.checkedAt)
    if (elapsed) parts.push(elapsed)
  }
  if (liveStatus.followerCount !== null) parts.push(`팔로워 ${liveStatus.followerCount.toLocaleString('ko-KR')}명`)
  return parts.join(' · ')
})

// 치지직 시각에 시간대가 없으면 한국 시간으로 해석합니다.
function formatElapsed(startedAt, now) {
  if (!startedAt) return ''
  const iso = startedAt.replace(' ', 'T')
  const start = Date.parse(/(Z|[+-]\d{2}:?\d{2})$/.test(iso) ? iso : `${iso}+09:00`)
  const minutes = Math.floor((now - start) / 60000)
  if (!Number.isFinite(minutes) || minutes < 0) return ''
  return minutes < 60 ? `${minutes}분째 방송` : `${Math.floor(minutes / 60)}시간째 방송`
}
</script>
