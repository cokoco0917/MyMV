<template>
  <div
    class="absolute left-2 pointer-events-none rounded-md bg-black/75 px-2 py-1 text-[11px] leading-4 tabular-nums text-cyan-100"
    aria-label="实时播放数据"
  >
    <div>{{ quality }} · {{ stats.state }} · {{ stats.speed }}×</div>
    <div>{{ stats.size }} · 掉帧 {{ stats.dropped }}</div>
    <div>缓冲 {{ stats.buffer }} 秒</div>
    <div>网速 {{ stats.traffic }}</div>
    <div>JS 堆 {{ stats.heap }}</div>
  </div>
</template>

<script setup>
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { trafficSample, formatTraffic } from './playbackTraffic'

const props = defineProps({ media: { type: Object, required: true }, quality: String, transfer: Object, fileSize: Number })
const stats = ref({})
let timer
let previous

function sample() {
  const el = props.media
  const ranges = el.buffered
  let ahead = 0
  for (let i = 0; i < ranges.length; i++) {
    if (ranges.start(i) <= el.currentTime && el.currentTime <= ranges.end(i)) {
      ahead = ranges.end(i) - el.currentTime
      break
    }
  }
  const dropped = el.getVideoPlaybackQuality?.().droppedVideoFrames ?? el.webkitDroppedFrameCount
  const current = trafficSample(props.transfer, el, props.fileSize, performance.now())
  stats.value = {
    heap: performance.memory?.usedJSHeapSize ? (performance.memory.usedJSHeapSize / 1048576).toFixed(1) + ' MiB' : '—',
    traffic: formatTraffic(previous, current),
    size: el.videoWidth && el.videoHeight ? `${el.videoWidth}×${el.videoHeight}` : '—',
    speed: el.playbackRate,
    dropped: Number.isFinite(dropped) ? dropped : '—',
    buffer: ahead.toFixed(1),
    state: el.error ? '错误' : el.ended ? '结束' : el.paused ? '暂停' : el.readyState < 3 ? '加载' : '播放',
  }
  previous = current
}

function refresh() {
  previous = null
  clearInterval(timer)
  if (!document.hidden) {
    sample()
    timer = setInterval(sample, 1000)
  }
}

onMounted(() => {
  document.addEventListener('visibilitychange', refresh)
  refresh()
})
onBeforeUnmount(() => {
  document.removeEventListener('visibilitychange', refresh)
  clearInterval(timer)
})
</script>
