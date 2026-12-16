// Per-player counters, independent of preview cards and other browser traffic.
export function observeSegment(xhr, transfer) {
  let previous = 0
  const update = ({ loaded }) => {
    if (loaded > previous) {
      transfer.bytes += loaded - previous
      previous = loaded
    }
  }
  xhr.addEventListener('progress', update)
  xhr.addEventListener('load', update, { once: true })
}

export function trafficSample(transfer, media, fileSize, now) {
  if (transfer.mode === 'hls') return { transfer, now, bytes: transfer.bytes }
  // Native <video> does not expose a running download byte counter.
  // Approximate direct play only: the original bitrate is not valid for HLS.
  if (transfer.mode !== 'direct' || !(fileSize > 0) ||
      !Number.isFinite(media.duration) || media.duration <= 0 || media.seeking) return null
  const ranges = media.buffered
  let seconds = 0
  for (let i = 0; i < ranges.length; i++) seconds += ranges.end(i) - ranges.start(i)
  return { transfer, now, bytes: seconds * fileSize / media.duration, estimate: true }
}

export function formatTraffic(before, after) {
  if (!before || !after || before.transfer !== after.transfer ||
      after.now <= before.now || after.bytes < before.bytes) return '—'
  const rate = (after.bytes - before.bytes) * 1000 / (after.now - before.now)
  const value = rate >= 1e6 ? `${(rate / 1e6).toFixed(2)} MB/s` : `${(rate / 1e3).toFixed(1)} KB/s`
  return (after.estimate ? '≈ ' : '') + value
}
