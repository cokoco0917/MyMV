<template>
  <div
    :data-video-id="video.id"
    class="group flex flex-col rounded-xl bg-zinc-900/70 border transition-all duration-200 overflow-hidden select-none"
    :class="[
      selected ? 'border-indigo-500 ring-2 ring-indigo-500/40' : 'border-zinc-800/80 hover:border-zinc-700',
      batchMode ? 'cursor-pointer' : 'cursor-pointer',
    ]"
    @click.stop
    @pointerdown="onPointerDown"
    @pointerup="onPointerUp"
    @pointercancel="clearLongPress"
    @pointerleave="clearLongPress"
    @contextmenu.prevent
  >
    <!-- 1. 上层：纯净无遮挡封面区 / 原地简略预览区 -->
    <div class="relative aspect-video w-full bg-zinc-950 overflow-hidden">
      <img
        v-if="video.has_cover && !imgError"
        :src="coverUrl(video.id, coverBust)"
        :alt="video.title"
        loading="lazy"
        @error="imgError = true"
        class="w-full h-full object-cover transition-transform duration-300 group-hover:scale-[1.02]"
      />
      <div
        v-else
        class="w-full h-full flex items-center justify-center text-zinc-700"
      >
        <Film class="w-10 h-10" />
      </div>

      <!-- 原地静音循环简略预览 -->
      <div v-if="isPreviewing" class="absolute inset-0">
        <video
          v-for="(slot, i) in players"
          :key="i"
          :ref="el => { slot.el = el }"
          muted
          playsinline
          preload="auto"
          class="absolute inset-0 w-full h-full object-cover bg-black pointer-events-none transition-opacity duration-150 ease-linear"
          :style="{ opacity: visiblePlayer === i ? 1 : 0 }"
        ></video>
      </div>

      <!-- 角落信息：右上时长、右下分辨率，预览时也保留 -->
      <span
        v-if="playerSettings.showCardBadges && video.duration > 0"
        class="absolute top-1.5 right-1.5 px-1.5 py-0.5 rounded bg-black/65 text-[10px] font-mono text-white pointer-events-none"
      >
        {{ formatTime(video.duration) }}
      </span>
      <span
        v-if="playerSettings.showCardBadges && video.width > 0 && video.height > 0"
        class="absolute bottom-1.5 right-1.5 px-1.5 py-0.5 rounded bg-black/65 text-[10px] font-mono text-white pointer-events-none"
      >
        {{ resolutionLabel(video.width, video.height) }}
      </span>

      <!-- 仅在批量整理模式下显示勾选框 -->
      <div
        v-if="batchMode"
        class="absolute top-2 left-2 w-6 h-6 rounded-md flex items-center justify-center border transition"
        :class="selected ? 'bg-indigo-600 border-indigo-400 text-white' : 'bg-black/60 border-zinc-500 text-transparent'"
      >
        <Check class="w-4 h-4" />
      </div>

      <!-- 属于系列时标出集号，单集视图下也能看出归属 -->
      <span
        v-else-if="video.series_id"
        class="absolute top-2 left-2 px-1.5 py-0.5 rounded bg-black/75 border border-zinc-700 text-[10px] font-medium text-zinc-200"
      >
        {{ video.episode_number != null ? `第 ${video.episode_number} 集` : '系列' }}
      </span>
    </div>

    <!-- 2. 中层：视频标题区 -->
    <div class="px-3 pt-2.5 pb-1">
      <h3
        class="text-sm font-medium text-zinc-100 truncate"
        :title="video.title"
      >
        {{ video.title }}
      </h3>
    </div>

    <!-- 3. 下层：彩色标签胶囊区 -->
    <div class="px-3 pb-3 pt-1 flex flex-wrap gap-1.5 min-h-[28px]">
      <span
        v-for="tag in video.tags"
        :key="tag.id"
        class="inline-flex items-center px-2 py-0.5 rounded-full text-[11px] font-medium text-white/95"
        :style="{ backgroundColor: tag.color || '#3b82f6' }"
      >
        {{ tag.name }}
      </span>
      <span
        v-if="!video.tags || video.tags.length === 0"
        class="text-[11px] text-zinc-600 italic"
      >
        未打标签
      </span>
    </div>
  </div>
</template>

<script>
import { api, getToken, hlsUrl, newViewerLease } from '../api/client'

// 海报墙全局只保留一个 HLS 预览会话，避免会话堆积导致 429 或 CPU 打满。
const PREVIEW_QUALITY = '480p'
const sessions = new Map()
let previewRequest = 0

function stopSession(session) {
  if (!session.stopping) {
    // Closing during startup must not send DELETE ahead of the playlist GET
    // that creates the server-side transcode.
    session.stopping = session.opening
      .then(() => api.stopHls(session.id, PREVIEW_QUALITY, session.start, session.lease))
      .then(() => {
        sessions.delete(session.key)
        return true
      }, () => {
        session.stopping = null
        return false
      })
    // 先停掉播放器的 HLS 请求，避免删除后被旧播放器的 playlist 刷新重新创建。
    session.users.forEach(stopLoading => stopLoading())
    session.users.clear()
  }
  return session.stopping
}

function stopPreviewSessions() {
  return Promise.all([...sessions.values()].map(stopSession))
    .then(results => results.every(Boolean))
}

export function stopAllPreviews() {
  previewRequest++
  return stopPreviewSessions()
}

function openSession(key, id, start) {
  // Open the backend session once. Both native HLS and hls.js can then read
  // its existing playlist, even when two sampled clips share an integer offset.
  const token = getToken()
  const lease = newViewerLease()
  const url = hlsUrl(id, PREVIEW_QUALITY, start, lease)
  const opening = fetch(url, { headers: token ? { Authorization: `Bearer ${token}` } : {} })
    .then(response => response.ok, () => false)
  const session = { key, id, start, url, lease, users: new Set(), opening, stopping: null }
  sessions.set(key, session)
  return session
}
</script>

<script setup>
import { nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { Check, Film } from 'lucide-vue-next'
import { coverUrl, loadHls, streamUrl } from '../api/client'
import { formatTime, resolutionLabel } from '../mediaFormat'
import { playerSettings } from '../settings/player'
import { buildPreviewClips } from '../settings/preview'

const props = defineProps({
  video: { type: Object, required: true },
  isPreviewing: { type: Boolean, default: false },
  batchMode: { type: Boolean, default: false },
  selected: { type: Boolean, default: false },
  coverBust: { type: [String, Number], default: '' },
})

const emit = defineEmits(['toggle-preview', 'open-detail', 'toggle-select'])

const imgError = ref(false)

const players = [{ el: null, clip: null }, { el: null, clip: null }]
const visiblePlayer = ref(null)
let clickTimer = null
let longPressTimer = null
let longPressTriggered = false
const PREVIEW_DEBOUNCE = 350
const PRELOAD_LEAD = 2000
const FADE_MS = 150
const STARTUP_TIMEOUT = 10000
let clips = []
let previewTimer = null
let clipTimer = null
let generation = 0
let preloadTimer = null
let deadlineTimer = null
let switchDue = false

function clearClipTimers() {
  clearTimeout(preloadTimer)
  clearTimeout(clipTimer)
  clearTimeout(deadlineTimer)
  switchDue = false
}

function releasePlayer(slot) {
  const clip = slot.clip
  if (!clip) return
  slot.clip = null
  clip.listeners.abort()
  clearTimeout(clip.fadeTimer)
  const { el, hls, session, stopLoading } = clip
  // Also hide synchronously on close, timeout or unmount, before Hls.destroy()
  // detaches the media. A normal handoff already finished its CSS transition.
  el.style.transition = 'none'
  el.style.opacity = '0'
  hls?.destroy()
  el.pause()
  el.removeAttribute('src')
  el.load()
  if (session?.users.delete(stopLoading) && session.users.size === 0) stopSession(session)
}

function clearPreview() {
  generation++
  clearTimeout(previewTimer)
  clearClipTimers()
  visiblePlayer.value = null
  players.forEach(releasePlayer)
}

function isCurrent(run) {
  return run === generation && props.isPreviewing
}

function isLive(slot, clip) {
  return isCurrent(clip.run) && slot.clip === clip && !clip.retiring
}

function finishFade(slot) {
  const clip = slot.clip
  clip.retiring = true
  const finish = () => {
    if (slot.clip === clip) releasePlayer(slot)
  }
  clip.el.addEventListener('transitionend', event => {
    if (event.propertyName === 'opacity' && getComputedStyle(clip.el).opacity === '0') finish()
  }, { signal: clip.listeners.signal })
  nextTick(() => {
    if (slot.clip !== clip) return
    // Flush Vue's opacity change before timing the CSS transition. Background
    // tabs and disabled transitions don't always dispatch transitionend.
    if (getComputedStyle(clip.el).opacity === '0') finish()
    else clip.fadeTimer = setTimeout(finish, FADE_MS)
  })
}

function restartAt(index, original) {
  clearPreview()
  const run = generation
  nextTick(() => {
    if (!isCurrent(run)) return
    if (!original) {
      deadlineTimer = setTimeout(() => {
        if (isCurrent(run)) restartAt(index, true)
      }, STARTUP_TIMEOUT)
    }
    preparePlayer(0, index, run, original)
  })
}

function handleFailure(slot, clip) {
  if (!isLive(slot, clip)) return
  if (clip.original) return clearPreview()
  if (visiblePlayer.value !== null && players[visiblePlayer.value] !== slot) {
    // The current clip can finish playing while the hidden slot tries the original.
    releasePlayer(slot)
    preparePlayer(1 - visiblePlayer.value, clip.index, clip.run, true)
  } else {
    restartAt(clip.index, true)
  }
}

function seekToClip(clip) {
  const { el } = clip
  const start = clips[clip.index].start
  const first = el.seekable.length ? el.seekable.start(0) : 0
  const target = clip.original ? start : first + (start - Math.floor(start))
  clip.startTime = target < el.duration ? target : (clip.original ? 0 : first)
  if (el.currentTime !== clip.startTime) el.currentTime = clip.startTime
}

function showPlayer(i) {
  const slot = players[i]
  const clip = slot.clip
  const previous = visiblePlayer.value
  const clipMs = clips[clip.index].duration * 1000
  clearClipTimers()
  visiblePlayer.value = i
  const play = () => clip.el.play().catch(() => handleFailure(slot, clip))
  if (clip.el.paused) play()
  if (previous !== null) finishFade(players[previous])

  if (clip.original) {
    const advance = () => {
      if (!isLive(slot, clip)) return
      clip.index = (clip.index + 1) % clips.length
      seekToClip(clip)
      play()
      clipTimer = setTimeout(advance, clipMs)
    }
    clipTimer = setTimeout(advance, clipMs)
    return
  }

  const next = (clip.index + 1) % clips.length
  const standby = 1 - i
  preloadTimer = setTimeout(() => {
    if (isLive(slot, clip)) preparePlayer(standby, next, clip.run, false)
  }, clipMs - Math.min(PRELOAD_LEAD, clipMs / 2))
  clipTimer = setTimeout(() => {
    if (!isLive(slot, clip)) return
    switchDue = true
    clip.el.pause() // Hold the last frame if the standby is still buffering.
    if (players[standby].clip?.ready) showPlayer(standby)
  }, clipMs)
  deadlineTimer = setTimeout(() => {
    if (isLive(slot, clip)) restartAt(next, !!players[standby].clip?.original)
  }, clipMs + 1700)
}

async function preparePlayer(i, index, run, original) {
  const slot = players[i]
  const el = slot.el
  if (!el || slot.clip || !isCurrent(run)) return
  const Hls = original ? null : await loadHls().catch(() => null)
  if (slot.el !== el || slot.clip || !isCurrent(run)) return
  const hlsJs = Hls?.isSupported()
  const clip = {
    el, index, run, listeners: new AbortController(), hls: null, session: null,
    original: original || (!hlsJs && !el.canPlayType('application/vnd.apple.mpegurl')),
    ready: false, retiring: false, startTime: 0, fadeTimer: null,
  }
  slot.clip = clip
  el.style.removeProperty('transition')
  const options = { signal: clip.listeners.signal }
  const fail = () => {
    if (!options.signal.aborted) handleFailure(slot, clip)
  }
  let playingAtStart = false

  function holdFirstFrame() {
    // loadeddata + HAVE_CURRENT_DATA also work for an opacity-zero player
    // where the compositor may defer requestVideoFrameCallback.
    if (!isLive(slot, clip) || clip.ready || !playingAtStart || el.seeking
      || el.readyState < el.HAVE_CURRENT_DATA) return
    clip.ready = true
    if (visiblePlayer.value === null || switchDue) showPlayer(i)
    else el.pause()
  }

  el.addEventListener('loadedmetadata', () => {
    if (!isLive(slot, clip)) return
    seekToClip(clip)
    el.play().then(() => {
      playingAtStart = true
      holdFirstFrame()
    }, fail)
  }, { ...options, once: true })
  for (const event of ['loadeddata', 'seeked']) {
    el.addEventListener(event, holdFirstFrame, options)
  }
  el.addEventListener('ended', () => {
    if (!isLive(slot, clip) || visiblePlayer.value !== i || switchDue) return
    el.currentTime = clip.startTime
    el.play().catch(fail)
  }, options)
  el.addEventListener('error', fail, options)

  const id = props.video.id
  if (clip.original) {
    el.src = streamUrl(id)
    return
  }

  const start = Math.floor(clips[index].start)
  const key = JSON.stringify([id, PREVIEW_QUALITY, start])
  const request = ++previewRequest
  let session = sessions.get(key)
  if (!session?.users.size) {
    const stopped = await stopPreviewSessions()
    if (!isLive(slot, clip) || request !== previewRequest) return
    if (!stopped) return fail()
    session = openSession(key, id, start)
  }

  clip.session = session
  const src = session.url
  clip.stopLoading = () => {
    clip.listeners.abort()
    if (clip.hls) {
      clip.hls.stopLoad()
    } else if (el.hasAttribute('src')) {
      el.pause()
      el.removeAttribute('src')
      el.load()
    }
  }
  session.users.add(clip.stopLoading)
  const opened = await session.opening
  if (!isLive(slot, clip) || options.signal.aborted) return
  if (!opened) return fail()

  if (hlsJs) {
    clip.hls = new Hls({
      startPosition: 0,
      maxBufferLength: Math.max(6, clips[index].duration),
      xhrSetup: xhr => {
        const token = getToken()
        if (token) xhr.setRequestHeader('Authorization', `Bearer ${token}`)
      },
    })
    clip.hls.on(Hls.Events.ERROR, (_event, data) => {
      if (data?.fatal || data?.response?.code === 429) fail()
    })
    clip.hls.loadSource(src)
    clip.hls.attachMedia(el)
  } else {
    el.src = src
  }
}

watch(() => props.isPreviewing, active => {
  clearPreview()
  if (!active) return
  const run = generation
  previewTimer = setTimeout(() => {
    if (!isCurrent(run)) return
    clips = buildPreviewClips(props.video, playerSettings)
    restartAt(0, false)
  }, PREVIEW_DEBOUNCE)
}, { immediate: true })

function clearLongPress() {
  if (longPressTimer) {
    clearTimeout(longPressTimer)
    longPressTimer = null
  }
}

function onPointerDown(e) {
  longPressTriggered = false
  if (playerSettings.cardPreviewEnabled && e.pointerType === 'touch' && !props.batchMode) {
    longPressTimer = setTimeout(() => {
      longPressTriggered = true
      emit('toggle-preview', props.video.id)
    }, 450)
  }
}

function onPointerUp(e) {
  clearLongPress()
  if (longPressTriggered) {
    longPressTriggered = false
    return
  }

  if (props.batchMode) {
    emit('toggle-select', props.video.id)
    return
  }

  // 移动端：单击直接进入详情页
  if (!playerSettings.cardPreviewEnabled || e.pointerType === 'touch') {
    emit('open-detail', props.video.id)
    return
  }

  // 桌面端：250ms 防抖隔离单击（预览）与双击（详情页）
  if (clickTimer) {
    clearTimeout(clickTimer)
    clickTimer = null
    emit('open-detail', props.video.id)
  } else {
    clickTimer = setTimeout(() => {
      clickTimer = null
      emit('toggle-preview', props.video.id)
    }, 250)
  }
}

onBeforeUnmount(() => {
  clearPreview()
  if (clickTimer) clearTimeout(clickTimer)
  clearLongPress()
})
</script>
