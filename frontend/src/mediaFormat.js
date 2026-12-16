// Player labels and card badges use mm:ss until the first hour.
// A-B inputs and timestamps always include the hours field.
export function formatTime(seconds, fixedHours = false) {
  const total = Number.isFinite(Number(seconds)) ? Math.max(0, Math.floor(seconds)) : 0
  const hours = Math.floor(total / 3600)
  const minutes = String(Math.floor(total / 60) % 60).padStart(2, '0')
  const remainder = String(total % 60).padStart(2, '0')
  const prefix = fixedHours ? String(hours).padStart(2, '0') + ':' : hours ? hours + ':' : ''
  return prefix + minutes + ':' + remainder
}

export const formatHms = seconds => formatTime(seconds, true)

export function resolutionLabel(width, height) {
  const short = Math.min(Number(width) || 0, Number(height) || 0)
  if (short >= 2000) return '2160p'
  if (short >= 1000) return '1080p'
  if (short >= 700) return '720p'
  if (short >= 400) return '480p'
  return '360p'
}
