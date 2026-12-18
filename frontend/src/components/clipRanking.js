export const CHANNEL_BATCH_SIZE = 12

function isDokClip(video) {
  const title = (video.videoTitle || '').normalize('NFKC').replace(/[\s._-]+/g, '')
  return /독케익|독케이크|독케잌|do[kg]cake|ドッ?クケーキ/i.test(title)
}

export function newestFirst(a, b) {
  return new Date(b.publishedAt) - new Date(a.publishedAt)
}

export function dokFirst(a, b) {
  return Number(isDokClip(b)) - Number(isDokClip(a)) || newestFirst(a, b)
}

// 신규 클립은 채널마다 대표 영상 한 편씩 보여줍니다.
export function selectHighlights(channels) {
  const picks = new Map()
  for (const channel of channels) {
    const videos = (channel.recentVideos || []).filter(video => video?.videoId)
    const video = videos.sort(dokFirst).find(item => !picks.has(item.videoId))
    if (video) {
      picks.set(video.videoId, { ...video, channelName: channel.channelName, channelId: channel.channelId })
    }
  }
  return [...picks.values()].sort(dokFirst).slice(0, 7)
}
