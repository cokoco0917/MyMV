export function buildPreviewClips(video, settings, random = Math.random) {
  const { previewCount: slots, previewSeconds: seconds, preferHotspots } = settings
  const maxStart = Math.max(0, Math.floor((video.duration || 0) - seconds))
  const markers = preferHotspots ? (video.hotspots || []) : []
  const hotspots = [...new Set(markers.map(h => Number(h.timestamp_sec))
    .filter(Number.isFinite)
    .map(t => Math.max(0, Math.min(t, maxStart))))].sort((a, b) => a - b)
  const selected = hotspots.slice()
  if (selected.length > slots) {
    // Partial Fisher–Yates shuffle samples distinct markers with equal probability.
    for (let i = 0; i < slots; i++) {
      const j = i + Math.floor(random() * (selected.length - i))
      ;[selected[i], selected[j]] = [selected[j], selected[i]]
    }
    selected.length = slots
    selected.sort((a, b) => a - b)
  }

  const randomStarts = []
  while (selected.length + randomStarts.length < slots) {
    let start
    for (let attempt = 0; attempt < 20; attempt++) {
      start = Math.floor(random() * (maxStart + 1))
      if (hotspots.every(t => Math.abs(t - start) >= Math.max(6, seconds))
        && randomStarts.every(t => Math.abs(t - start) >= Math.max(8, seconds))) break
    }
    randomStarts.push(start)
  }
  return [...selected, ...randomStarts].map(start => ({ start, duration: seconds }))
}
