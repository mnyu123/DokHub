import { reactive } from 'vue'
import api from '@/api'

export const liveStatus = reactive({
  liveOn: false,
  title: null,
  category: null,
  viewerCount: null,
  startedAt: null,
  followerCount: null,
  checkedAt: 0,
  initialized: false,
  loading: false
})

let requestInFlight = null

export async function refreshLiveStatus() {
  if (requestInFlight) return requestInFlight

  liveStatus.loading = true
  requestInFlight = api.get('/api/live/status', { timeout: 5000 })
    .then(({ data }) => {
      const previous = liveStatus.liveOn
      liveStatus.liveOn = data?.livestatus === 'on'
      liveStatus.title = data?.title ?? null
      liveStatus.category = data?.category ?? null
      liveStatus.viewerCount = data?.viewerCount ?? null
      liveStatus.startedAt = data?.startedAt ?? null
      liveStatus.followerCount = data?.followerCount ?? null
      liveStatus.checkedAt = Date.now()
      liveStatus.initialized = true
      return { liveOn: liveStatus.liveOn, started: !previous && liveStatus.liveOn }
    })
    .catch((error) => {
      console.error('refreshLiveStatus error:', error)
      return { liveOn: liveStatus.liveOn, started: false }
    })
    .finally(() => {
      liveStatus.loading = false
      requestInFlight = null
    })

  return requestInFlight
}
