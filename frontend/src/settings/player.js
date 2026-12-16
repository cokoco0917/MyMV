import { reactive, watch } from 'vue'

import { qualityChoices } from './quality'

const KEY = 'mv_player_settings'

const DEFAULTS = {
  previewCount: 3,
  previewSeconds: 4,
  cardPreviewEnabled: true,
  preferHotspots: true,
  showThumbnails: true,
  defaultQuality: 'direct',
  defaultSpeed: 1,
  longPressSpeed: 2.5,
  rememberPosition: true,
  rememberParameters: false,
  backgroundPlayback: false,
  swipeControls: true,
  lastQuality: '',
  lastSpeed: 0,
  lastAspect: '',
  autoPlayNext: false,
  showPauseIndicator: true,
  showBuffering: true,
  showPlaybackStats: false,
  showCardBadges: true,
  controlsHideSeconds: 6,
}

function load() {
  try {
    const raw = JSON.parse(localStorage.getItem(KEY) || '{}')
    const value = { ...DEFAULTS }
    for (const key of Object.keys(DEFAULTS)) {
      if (key in raw && typeof raw[key] === typeof DEFAULTS[key]) value[key] = raw[key]
    }
    if (!Object.hasOwn(qualityChoices, value.defaultQuality)) value.defaultQuality = DEFAULTS.defaultQuality
    const { previewCount, previewSeconds } = value
    if (!Number.isInteger(previewCount) || previewCount < 1 || previewCount > 6) value.previewCount = DEFAULTS.previewCount
    if (!Number.isInteger(previewSeconds) || previewSeconds < 2 || previewSeconds > 10) value.previewSeconds = DEFAULTS.previewSeconds
    return value
  } catch {
    return { ...DEFAULTS }
  }
}

export const playerSettings = reactive(load())

watch(
  playerSettings,
  (value) => localStorage.setItem(KEY, JSON.stringify(value)),
  { deep: true }
)

watch(() => playerSettings.rememberParameters, enabled => {
  if (!enabled) Object.assign(playerSettings, { lastQuality: '', lastSpeed: 0, lastAspect: '' })
})
watch(() => playerSettings.defaultQuality, () => { playerSettings.lastQuality = '' })
watch(() => playerSettings.defaultSpeed, () => { playerSettings.lastSpeed = 0 })

export function resetPlayerSettings() {
  Object.assign(playerSettings, DEFAULTS)
}
