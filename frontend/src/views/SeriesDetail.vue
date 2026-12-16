<template>
  <div class="min-h-screen bg-zinc-950 text-zinc-100">
    <header class="border-b border-zinc-800/80 bg-zinc-950/90 sticky top-0 z-20 backdrop-blur">
      <div class="max-w-7xl mx-auto px-4 py-3 flex items-center gap-3">
        <router-link to="/" class="p-1.5 rounded-lg hover:bg-zinc-800 text-zinc-300 transition" title="返回海报墙">
          <ArrowLeft class="w-5 h-5" />
        </router-link>
        <div class="min-w-0 flex-1">
          <h1 class="text-base sm:text-lg font-semibold truncate">{{ series?.name || '加载中...' }}</h1>
          <p v-if="series" class="text-[11px] text-zinc-500">
            共 {{ series.episode_count }} 集 · 已点播 {{ series.watched_count }} 集
          </p>
        </div>
        <button
          v-if="series"
          @click="pickRandomEpisode"
          class="p-1.5 rounded-lg hover:bg-zinc-800 text-zinc-400 transition"
          title="随机打开一个分集"
        >
          <Dices class="w-4 h-4" />
        </button>
        <button
          v-if="series"
          @click="startEdit"
          class="p-1.5 rounded-lg hover:bg-zinc-800 text-zinc-400 transition"
          title="重命名系列"
        >
          <Pencil class="w-4 h-4" />
        </button>
        <button
          v-if="series"
          @click="removeSeries"
          class="p-1.5 rounded-lg hover:bg-rose-950/60 text-zinc-400 hover:text-rose-300 transition"
          title="删除系列（只解除归属，不删文件）"
        >
          <Trash2 class="w-4 h-4" />
        </button>
      </div>

      <!-- 重命名行内编辑 -->
      <div v-if="editing" class="max-w-7xl mx-auto px-4 pb-3 flex items-center gap-2" @click.stop>
        <input
          v-model="editName"
          class="flex-1 px-2.5 py-1.5 rounded-lg bg-zinc-900 border border-zinc-700 text-sm focus:border-indigo-500 focus:outline-none"
          placeholder="系列名称"
          @keyup.enter="saveEdit"
          @keyup.esc="editing = false"
        />
        <button @click="saveEdit" class="px-3 py-1.5 rounded-lg bg-indigo-600 hover:bg-indigo-500 text-xs font-medium">保存</button>
        <button @click="editing = false" class="px-3 py-1.5 rounded-lg bg-zinc-900 border border-zinc-800 text-xs">取消</button>
      </div>
    </header>

    <main class="max-w-7xl mx-auto px-4 py-5 space-y-5">
      <p v-if="error" class="text-sm text-rose-400">{{ error }}</p>

      <div v-if="series" class="flex flex-wrap items-center gap-3">
        <button
          v-if="series.continue_episode_id"
          @click="openEpisode(series.continue_episode_id, true)"
          class="inline-flex items-center gap-2 px-4 py-2 rounded-lg bg-indigo-600 hover:bg-indigo-500 text-sm font-medium"
        >
          <Play class="w-4 h-4" />
          {{ series.watched_count ? '继续观看' : '开始观看' }}
          <span v-if="continueItem && series.watched_count" class="text-xs text-indigo-100">
            {{ episodeLabel(continueItem) }} · {{ formatTime(continueItem.watch_progress) }}
          </span>
        </button>
        <span v-if="series.note" class="text-xs text-zinc-500">{{ series.note }}</span>
        <span class="ml-auto text-xs text-zinc-500">点分集海报直接播放</span>
      </div>

      <!-- 与单集视图一致的排序/标签筛选，进入时从总览带过来 -->
      <div v-if="series" class="flex flex-wrap items-center gap-2 text-xs" @click.stop>
        <div class="flex items-center gap-1">
          <button
            v-for="item in [
              { key: 'recent', label: '最近' },
              { key: 'title', label: '标题' },
              { key: 'release_date', label: '日期' },
              { key: 'random', label: '乱序' },
            ]"
            :key="item.key"
            @click="setSort(item.key)"
            class="px-2 py-1 rounded border transition"
            :class="sortKey === item.key ? 'bg-zinc-700 text-white border-zinc-600' : 'bg-zinc-900 text-zinc-400 border-zinc-800 hover:text-zinc-200'"
          >
            {{ item.label }}
          </button>
          <button
            v-if="sortKey !== 'random'"
            @click="toggleSortDirection"
            class="px-2 py-1 rounded border border-zinc-800 bg-zinc-900 text-zinc-400 hover:text-zinc-200"
            :title="sortDirection === 'asc' ? '当前升序，点击降序' : '当前降序，点击升序'"
          >
            {{ sortDirection === 'asc' ? '↑' : '↓' }}
          </button>
        </div>
        <span class="text-zinc-700">|</span>
        <button
          v-for="tag in series.tags || []"
          :key="tag.id"
          @click="toggleTag(tag.id)"
          class="px-2 py-1 rounded-full border transition"
          :style="tagIds.includes(tag.id)
            ? { borderColor: tag.color, color: tag.color, backgroundColor: tag.color + '22' }
            : { borderColor: '#3f3f46', color: '#a1a1aa' }"
        >
          {{ tag.name }}
        </button>
        <button
          v-if="tagIds.length > 1"
          @click="matchMode = matchMode === 'and' ? 'or' : 'and'; syncFiltersToQuery()"
          class="px-2 py-1 rounded border border-zinc-700 text-zinc-300"
          title="切换多标签交集(AND)/并集(OR)"
        >
          {{ matchMode === 'and' ? 'AND' : 'OR' }}
        </button>
        <button
          @click="toggleUntagged"
          class="px-2 py-1 rounded border transition"
          :class="untaggedOnly ? 'bg-amber-500/20 border-amber-500 text-amber-300' : 'bg-zinc-900 border-zinc-800 text-zinc-400 hover:text-zinc-200'"
        >
          未打标签
        </button>
        <span v-if="tagIds.length || untaggedOnly" class="text-zinc-500">
          筛选中
        </span>
      </div>

      <p v-if="series && series.episodes.length === 0" class="py-16 text-center text-sm text-zinc-500">
        这个系列还没有分集。回到海报墙「批量整理」把影片加入本系列。
      </p>
      <p v-else-if="series && filteredEpisodes.length === 0" class="py-16 text-center text-sm text-zinc-500">
        没有符合当前标签筛选的分集。
      </p>

      <section v-for="group in seasonGroups" :key="group.season" class="space-y-2">
        <h2 v-if="group.label" class="text-xs font-medium text-zinc-400">{{ group.label }}</h2>
        <div class="grid gap-3 grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5">
          <div
            v-for="ep in group.items"
            :key="ep.id"
            class="group rounded-xl bg-zinc-900/70 border border-zinc-800/80 hover:border-indigo-500/70 overflow-hidden transition"
          >
            <button class="block w-full text-left" @click="openEpisode(ep.id)">
              <div class="relative aspect-video bg-zinc-950">
                <img
                  v-if="ep.has_cover"
                  :src="coverUrl(ep.id)"
                  :alt="ep.title"
                  loading="lazy"
                  class="w-full h-full object-cover"
                />
                <div v-else class="w-full h-full flex items-center justify-center text-zinc-700">
                  <Film class="w-8 h-8" />
                </div>
                <span class="absolute top-1.5 left-1.5 px-1.5 py-0.5 rounded bg-black/75 text-[11px] font-medium text-zinc-100">
                  {{ episodeLabel(ep) }}
                </span>
                <span
                  v-if="playerSettings.showCardBadges && ep.duration > 0"
                  class="absolute top-1.5 right-1.5 px-1.5 py-0.5 rounded bg-black/65 text-[10px] font-mono text-white pointer-events-none"
                >
                  {{ formatTime(ep.duration) }}
                </span>
                <span
                  v-if="playerSettings.showCardBadges && ep.width > 0 && ep.height > 0"
                  class="absolute bottom-2 right-1.5 px-1.5 py-0.5 rounded bg-black/65 text-[10px] font-mono text-white pointer-events-none"
                >
                  {{ resolutionLabel(ep.width, ep.height) }}
                </span>
                <span
                  v-if="wasPlayed(ep)"
                  class="absolute bottom-0 left-0 right-0 h-1 bg-black/60"
                >
                  <span
                    class="block h-full bg-indigo-500"
                    :style="{ width: progressPercent(ep) }"
                  ></span>
                </span>
              </div>
              <div class="px-2.5 py-2">
                <p class="text-xs text-zinc-200 truncate" :title="ep.title">{{ ep.title }}</p>
                <div v-if="ep.tags?.length" class="flex flex-wrap gap-1 mt-1">
                  <span
                    v-for="tag in ep.tags.slice(0, 3)"
                    :key="tag.id"
                    class="px-1.5 py-0.5 rounded text-[10px] border"
                    :style="{ borderColor: tag.color + '88', color: tag.color, backgroundColor: tag.color + '18' }"
                  >
                    {{ tag.name }}
                  </span>
                  <span v-if="ep.tags.length > 3" class="text-[10px] text-zinc-500">
                    +{{ ep.tags.length - 3 }}
                  </span>
                </div>
                <p class="text-[11px] text-zinc-500 mt-0.5">
                  {{ wasPlayed(ep) ? `已看 ${formatTime(ep.watch_progress)}` : '未看' }}
                </p>
              </div>
            </button>
            <div class="px-2.5 pb-2 -mt-1 text-right">
              <button
                @click.stop="detachEpisode(ep)"
                class="text-[11px] text-zinc-500 hover:text-rose-300 underline"
                title="只解除归属，不删除文件"
              >
                移出系列
              </button>
            </div>
          </div>
        </div>
      </section>
    </main>
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, Dices, Film, Pencil, Play, Trash2 } from 'lucide-vue-next'
import { api, coverUrl } from '../api/client'
import { formatTime, resolutionLabel } from '../mediaFormat'
import { playerSettings } from '../settings/player'

const route = useRoute()
const router = useRouter()

const series = ref(null)
const error = ref('')
const editing = ref(false)
const editName = ref('')

const tagIds = ref([])
const matchMode = ref('and')
const untaggedOnly = ref(false)
const sortKey = ref('recent')
const sortDirection = ref('desc')
const sortSeed = ref(Math.floor(Math.random() * 1_000_000_000))

function parseTagIds(value) {
  return String(value || '')
    .split(',')
    .map((x) => Number(x))
    .filter((x) => Number.isInteger(x) && x > 0)
}

function readFilters() {
  tagIds.value = parseTagIds(route.query.tag_ids)
  matchMode.value = route.query.match_mode === 'or' ? 'or' : 'and'
  untaggedOnly.value = route.query.untagged === '1'
  sortKey.value = ['recent', 'title', 'release_date', 'random'].includes(String(route.query.sort))
    ? String(route.query.sort)
    : 'recent'
  sortDirection.value = route.query.direction === 'asc' ? 'asc' : 'desc'
  sortSeed.value = Number(route.query.seed) || sortSeed.value
}

function filterEpisodes(eps) {
  const selected = new Set(tagIds.value)
  return eps.filter((ep) => {
    const ids = new Set((ep.tags || []).map((t) => t.id))
    if (untaggedOnly.value) return ids.size === 0
    if (selected.size === 0) return true
    if (matchMode.value === 'or') return [...selected].some((id) => ids.has(id))
    return [...selected].every((id) => ids.has(id))
  })
}

function sortEpisodes(eps) {
  const list = [...eps]
  const desc = sortDirection.value === 'desc'
  if (sortKey.value === 'random') {
    return list.sort((a, b) => {
      const ha = `${sortSeed.value}:${a.id}`
      const hb = `${sortSeed.value}:${b.id}`
      return ha.localeCompare(hb)
    })
  }
  if (sortKey.value === 'title') {
    return list.sort((a, b) => {
      const av = a.sort_pinyin || a.sort_initials || a.title || ''
      const bv = b.sort_pinyin || b.sort_initials || b.title || ''
      return desc ? bv.localeCompare(av) : av.localeCompare(bv)
    })
  }
  if (sortKey.value === 'release_date') {
    const dated = list.filter((e) => e.release_date)
    const undated = list.filter((e) => !e.release_date)
    dated.sort((a, b) => desc
      ? String(b.release_date).localeCompare(String(a.release_date))
      : String(a.release_date).localeCompare(String(b.release_date)))
    return dated.concat(undated)
  }
  return list.sort((a, b) => {
    const av = a.last_watched_at || ''
    const bv = b.last_watched_at || ''
    const cmp = av.localeCompare(bv)
    return desc ? -cmp : cmp
  })
}

const filteredEpisodes = computed(() => sortEpisodes(filterEpisodes(series.value?.episodes || [])))

const seasonGroups = computed(() => {
  const eps = filteredEpisodes.value
  const seasons = new Set(eps.map((e) => e.season_number ?? 1))
  return [...seasons]
    .sort((a, b) => a - b)
    .map((season) => ({
      season,
      label: seasons.size > 1 || season > 1 ? `第 ${season} 季` : '',
      items: eps.filter((e) => (e.season_number ?? 1) === season),
    }))
})

function syncFiltersToQuery() {
  window.scrollTo({ top: 0, behavior: 'auto' })
  const query = { ...route.query }
  if (tagIds.value.length) query.tag_ids = tagIds.value.join(',')
  else delete query.tag_ids
  if (matchMode.value === 'or') query.match_mode = 'or'
  else delete query.match_mode
  if (untaggedOnly.value) query.untagged = '1'
  else delete query.untagged
  query.sort = sortKey.value
  query.direction = sortDirection.value
  query.seed = String(sortSeed.value)
  router.replace({ query })
}

function toggleTag(id) {
  if (untaggedOnly.value) untaggedOnly.value = false
  tagIds.value = tagIds.value.includes(id)
    ? tagIds.value.filter((x) => x !== id)
    : [...tagIds.value, id]
  syncFiltersToQuery()
}

function toggleUntagged() {
  untaggedOnly.value = !untaggedOnly.value
  if (untaggedOnly.value) tagIds.value = []
  syncFiltersToQuery()
}

function setSort(key) {
  sortKey.value = key
  if (key === 'title') sortDirection.value = 'asc'
  else if (key === 'random') sortSeed.value = Math.floor(Math.random() * 1_000_000_000)
  syncFiltersToQuery()
}

function toggleSortDirection() {
  if (sortKey.value === 'random') return
  sortDirection.value = sortDirection.value === 'asc' ? 'desc' : 'asc'
  syncFiltersToQuery()
}

function pickRandomEpisode() {
  const list = filteredEpisodes.value
  if (list.length === 0) return
  openEpisode(list[Math.floor(Math.random() * list.length)].id)
}

function wasPlayed(ep) {
  return ep.played ?? (ep.watch_progress > 5)
}

function episodeLabel(ep) {
  if (ep.episode_number != null) return `第 ${ep.episode_number} 集`
  return '特别篇'
}

function progressPercent(ep) {
  const total = Number(ep.duration) || 0
  if (total <= 0) return '0%'
  return `${Math.min(100, (Number(ep.watch_progress) / total) * 100)}%`
}

async function loadSeries() {
  const id = Number(route.params.id)
  if (!Number.isInteger(id) || id <= 0) {
    error.value = '系列 ID 无效'
    return
  }
  error.value = ''
  try {
    series.value = await api.getSeries(id)
  } catch (err) {
    series.value = null
    error.value = `系列加载失败：${err.message || err}`
  }
}

const continueItem = computed(() => series.value?.episodes?.find(ep => ep.id === series.value.continue_episode_id))

function openEpisode(videoId, resume = false) {
  router.push({
    path: `/video/${videoId}`,
    query: {
      from: 'series',
      ...(resume ? { resume: '1' } : {}),
      sid: String(series.value?.id ?? route.params.id),
      ...(tagIds.value.length ? { tag_ids: tagIds.value.join(',') } : {}),
      ...(matchMode.value === 'or' ? { match_mode: 'or' } : {}),
      ...(untaggedOnly.value ? { untagged: '1' } : {}),
      sort: sortKey.value,
      direction: sortDirection.value,
      seed: String(sortSeed.value),
    },
  })
}

function startEdit() {
  editName.value = series.value?.name || ''
  editing.value = true
}

async function saveEdit() {
  const name = editName.value.trim()
  if (!name || !series.value) return
  try {
    await api.updateSeries(series.value.id, { name })
    editing.value = false
    await loadSeries()
  } catch (err) {
    error.value = `改名失败：${err.message || err}`
  }
}

async function removeSeries() {
  if (!series.value) return
  if (!window.confirm(`删除系列「${series.value.name}」？只会解除归属，不删除任何影片文件。`)) return
  try {
    await api.deleteSeries(series.value.id)
    router.push('/')
  } catch (err) {
    error.value = `删除失败：${err.message || err}`
  }
}

async function detachEpisode(ep) {
  try {
    await api.assignSeries({ video_ids: [ep.id], action: 'detach' })
    await loadSeries()
  } catch (err) {
    error.value = `移出失败：${err.message || err}`
  }
}

watch(() => route.params.id, () => {
  readFilters()
  loadSeries()
}, { immediate: true })
</script>
