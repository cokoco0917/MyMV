<template>
  <div
    class="group flex flex-col rounded-xl bg-zinc-900/70 border border-zinc-800/80 hover:border-indigo-500/70 transition-all duration-200 overflow-hidden cursor-pointer"
    @click.stop="$emit('open', series.id)"
  >
    <!-- 封面沿用系列内第一张有封面的分集海报 -->
    <div class="relative aspect-video w-full bg-zinc-950 overflow-hidden">
      <img
        v-if="series.has_cover && !imgError"
        :src="seriesCoverUrl(series.id)"
        :alt="series.name"
        loading="lazy"
        class="w-full h-full object-cover transition-transform duration-300 group-hover:scale-[1.02]"
        @error="imgError = true"
      />
      <div v-else class="w-full h-full flex items-center justify-center text-zinc-700">
        <Layers class="w-10 h-10" />
      </div>

      <span
        class="absolute top-2 right-2 px-2 py-0.5 rounded-full text-[11px] font-medium bg-black/70 text-zinc-100 border border-zinc-700/80"
      >
        共 {{ series.episode_count }} 集
      </span>
    </div>

    <div class="px-3 pt-2.5 pb-1">
      <h3 class="text-sm font-medium text-zinc-100 truncate" :title="series.name">
        {{ series.name }}
      </h3>
      <div v-if="series.tags?.length" class="flex flex-wrap gap-1 mt-1.5">
        <span
          v-for="tag in series.tags.slice(0, 3)"
          :key="tag.id"
          class="px-1.5 py-0.5 rounded text-[10px] border"
          :style="{ borderColor: tag.color + '88', color: tag.color, backgroundColor: tag.color + '18' }"
        >
          {{ tag.name }}
        </span>
        <span v-if="series.tags.length > 3" class="text-[10px] text-zinc-500">
          +{{ series.tags.length - 3 }}
        </span>
      </div>
    </div>

    <div class="px-3 pb-3 pt-1 flex items-center justify-between min-h-[24px]">
      <span class="text-[11px] text-zinc-500">
        已点播 {{ series.watched_count || 0 }}/{{ series.episode_count }}
      </span>
      <span
        v-if="series.episode_count > 0 && (series.watched_count || 0) >= series.episode_count"
        class="text-[11px] text-emerald-400"
      >
        全部点播过
      </span>
    </div>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { Layers } from 'lucide-vue-next'
import { seriesCoverUrl } from '../api/client'

defineProps({
  series: { type: Object, required: true },
})
defineEmits(['open'])

const imgError = ref(false)
</script>
