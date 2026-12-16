export function playbackOptions(settings) {
  const remember = settings.rememberParameters
  const speed = Number(settings.lastSpeed)
  return {
    quality: (remember && settings.lastQuality) || settings.defaultQuality,
    speed: remember && speed >= 0.5 && speed <= 3 ? speed : settings.defaultSpeed,
    aspect: remember && ['cover', '16:9', '4:3', '21:9'].includes(settings.lastAspect)
      ? settings.lastAspect : 'contain',
  }
}

export function resumePosition(watched, total, enabled) {
  return enabled && watched > 0 && (!total || watched < total) ? watched : 0
}

export function swipeTarget(start, portion, duration) {
  return Math.max(0, Math.min(duration, start + portion * Math.min(120, duration)))
}
