<template>
  <nav v-if="totalPages > 1" class="flex flex-wrap items-center justify-center gap-2 py-6 select-none">
    <button
      class="px-3 py-1.5 rounded-lg border border-zinc-800 bg-zinc-900 text-xs text-zinc-300 disabled:opacity-40 disabled:cursor-not-allowed hover:bg-zinc-800"
      :disabled="currentPage <= 1"
      @click="$emit('change', currentPage - 1)"
    >
      上一页
    </button>

    <button
      v-for="page in pageItems"
      :key="page.key"
      :disabled="page.ellipsis"
      class="min-w-8 px-2 py-1.5 rounded-lg border text-xs transition"
      :class="page.value === currentPage
        ? 'bg-indigo-600 border-indigo-500 text-white'
        : 'bg-zinc-900 border-zinc-800 text-zinc-300 hover:bg-zinc-800'"
      @click="!page.ellipsis && $emit('change', page.value)"
    >
      {{ page.ellipsis ? '…' : page.value }}
    </button>

    <button
      class="px-3 py-1.5 rounded-lg border border-zinc-800 bg-zinc-900 text-xs text-zinc-300 disabled:opacity-40 disabled:cursor-not-allowed hover:bg-zinc-800"
      :disabled="currentPage >= totalPages"
      @click="$emit('change', currentPage + 1)"
    >
      下一页
    </button>

    <span class="text-[11px] text-zinc-500 ml-1">
      第 {{ currentPage }}/{{ totalPages }} 页 · 共 {{ totalItems }} 项
    </span>
  </nav>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  currentPage: { type: Number, required: true },
  totalPages: { type: Number, required: true },
  totalItems: { type: Number, required: true },
})
defineEmits(['change'])

const pageItems = computed(() => {
  const total = props.totalPages
  const current = props.currentPage
  if (total <= 7) {
    return Array.from({ length: total }, (_, i) => ({ key: `p${i + 1}`, value: i + 1, ellipsis: false }))
  }
  const pages = new Set([1, total, current - 1, current, current + 1])
  if (current <= 3) [2, 3, 4].forEach((p) => pages.add(p))
  if (current >= total - 2) [total - 3, total - 2, total - 1].forEach((p) => pages.add(p))
  const sorted = [...pages].filter((p) => p >= 1 && p <= total).sort((a, b) => a - b)
  const out = []
  let prev = 0
  for (const p of sorted) {
    if (p - prev > 1) out.push({ key: `gap-${p}`, value: p, ellipsis: true })
    out.push({ key: `p${p}`, value: p, ellipsis: false })
    prev = p
  }
  return out
})
</script>
