export const qualityChoices = { direct: '原画', '2160p': '4K', '1080p': '1080p', '720p': '720p', '480p': '480p' }

export function playbackQuality(video, preferred) {
  const source = video.needs_remux ? 'remux' : 'direct'
  if (!Object.hasOwn(qualityChoices, preferred) || preferred === 'direct') return source
  const shortSide = Math.min(Number(video.width), Number(video.height))
  return shortSide >= parseInt(preferred, 10) ? preferred : source
}
