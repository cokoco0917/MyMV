<template>
  <dialog
    ref="dialog" aria-labelledby="video-info-heading"
    class="m-auto max-h-[86dvh] w-[min(28rem,92vw)] rounded-2xl border border-white/10 bg-zinc-900 p-0 text-zinc-100 shadow-2xl backdrop:bg-black/60"
    @click.self="dialog.close()" @close="emit('close')" @keydown.stop @keyup.stop
  >
    <section class="p-5 space-y-4">
      <div class="flex items-center justify-between">
        <h2 id="video-info-heading" class="font-semibold text-lg">视频详情</h2>
        <button type="button" autofocus aria-label="关闭视频详情" @click="dialog.close()" class="rounded-full p-2 hover:bg-white/10">
          <X class="size-5" />
        </button>
      </div>
      <p class="font-medium break-all">{{ video.title }}</p>
      <dl class="grid grid-cols-[auto_1fr] gap-x-4 gap-y-2 border-y border-white/10 py-4 text-sm">
        <template v-for="[label, value] in rows" :key="label">
          <dt class="text-zinc-400">{{ label }}</dt>
          <dd class="text-right break-all">{{ value || '—' }}</dd>
        </template>
      </dl>
      <div class="space-y-2">
        <div class="flex items-center justify-between gap-2">
          <span class="text-sm text-zinc-400">服务器文件路径</span>
          <button v-if="video.video_path" type="button" @click="copyPath" class="text-sm text-indigo-300 hover:text-indigo-200">
            {{ copyLabel }}
          </button>
        </div>
        <p ref="pathText" class="select-text break-all rounded-lg bg-black/25 p-3 font-mono text-xs leading-5">{{ video.video_path || '未提供' }}</p>
      </div>
    </section>
  </dialog>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { X } from 'lucide-vue-next'

const props = defineProps({ video: Object, durationText: String, quality: String, sizeText: String })
const emit = defineEmits(['close'])
const dialog = ref(null)
const pathText = ref(null)
const copyLabel = ref('复制路径')
const rows = computed(() => {
  const v = props.video
  return [
    ['当前画质', props.quality], ['时长', props.durationText],
    ['片源分辨率', v.width && v.height ? `${v.width} × ${v.height}` : '—'],
    ['视频编码', v.video_codec], ['音频编码', v.audio_codec],
    ['文件大小', props.sizeText], ['发行日期', v.release_date],
  ]
})

async function copyPath() {
  try {
    await navigator.clipboard.writeText(props.video.video_path)
    copyLabel.value = '已复制'
  } catch {
    // LAN HTTP may lack the Clipboard API. Keep a manual copy option.
    if (!pathText.value) return
    window.getSelection()?.selectAllChildren(pathText.value)
    copyLabel.value = '已选中，请手动复制'
  }
}

onMounted(() => dialog.value.showModal())
</script>
