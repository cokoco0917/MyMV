<template>
  <div class="min-h-screen flex flex-col" @click="onBackgroundClick">
    <!-- 顶部导航与多维检索栏 -->
    <header class="sticky top-0 z-30 bg-zinc-950/90 backdrop-blur border-b border-zinc-800/80">
      <div class="max-w-[1600px] mx-auto px-4 py-[3.5px] flex flex-wrap items-center gap-3">
        <div class="flex items-center mr-2">
          <img
            :src="logoUrl"
            alt="MyMV"
            class="h-[49px] w-auto max-w-[170px] object-contain"
          />
        </div>

        <!-- 关键词实时搜索 -->
        <div class="relative flex-1 min-w-[200px] max-w-md" @click.stop>
          <Search class="w-4 h-4 text-zinc-500 absolute left-3 top-1/2 -translate-y-1/2" />
          <input
            v-model="searchQuery"
            type="text"
            placeholder="搜索视频名称..."
            class="w-full pl-9 pr-8 py-1.5 rounded-lg bg-zinc-900 border border-zinc-800 focus:border-indigo-500 focus:outline-none text-sm text-zinc-100 placeholder:text-zinc-500"
          />
          <button
            v-if="searchQuery"
            @click="searchQuery = ''"
            class="absolute right-2.5 top-1/2 -translate-y-1/2 text-zinc-500 hover:text-zinc-300"
          >
            <X class="w-3.5 h-3.5" />
          </button>
        </div>

        <!-- 视图 / 排序 / 标签在下方分组显示 -->
        <!-- 右侧功能按钮区 -->
        <div class="flex items-center gap-2 ml-auto translate-y-[5px]" @click.stop>
          <button
            v-if="uiModules.show_random_pick !== false"
            @click="pickRandom"
            class="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-zinc-900 hover:bg-zinc-800 border border-zinc-800 text-xs font-medium text-zinc-200 transition"
            title="从当前筛选结果中盲盒随机推荐"
          >
            <Dices class="w-4 h-4 text-amber-400" />
            <span class="hidden sm:inline">随机推荐</span>
          </button>

          <button
            v-if="uiModules.show_batch_mode !== false && viewMode === 'videos'"
            @click="toggleBatchMode"
            :class="batchMode ? 'bg-indigo-600 border-indigo-500 text-white' : 'bg-zinc-900 hover:bg-zinc-800 border-zinc-800 text-zinc-200'"
            class="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg border text-xs font-medium transition"
          >
            <CheckSquare class="w-4 h-4" />
            <span class="hidden sm:inline">{{ batchMode ? '退出批量' : '批量整理' }}</span>
          </button>

          <button
            @click="startScan"
            :disabled="scanStatus.running"
            class="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-zinc-900 hover:bg-zinc-800 border border-zinc-800 text-xs font-medium text-zinc-200 transition disabled:opacity-60"
            title="扫描媒体目录"
          >
            <RefreshCw class="w-4 h-4" :class="{ 'animate-spin text-indigo-400': scanStatus.running }" />
            <span class="hidden sm:inline">{{ scanStatus.running ? '扫描中' : '重新扫描' }}</span>
          </button>

          <span v-if="scanStatus.running" class="text-[11px] text-indigo-300 font-mono">
            {{ scanStatus.processed || 0 }}/{{ scanStatus.total_scanned || 0 }}
          </span>

          <router-link
            to="/settings"
            class="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-zinc-900 hover:bg-zinc-800 border border-zinc-800 text-xs font-medium text-zinc-200 transition"
          >
            <Settings class="w-4 h-4" />
            <span class="hidden sm:inline">设置</span>
          </router-link>
        </div>
      </div>

      <!-- 视图组 -->
      <div class="max-w-[1600px] mx-auto px-4 flex items-center gap-2" @click.stop>
        <span class="w-11 shrink-0 text-[11px] text-zinc-500">视图</span>
        <div class="flex min-w-0 flex-1 items-center gap-1.5 overflow-x-auto">
          <button
            @click="setViewMode('videos')"
            :class="viewMode === 'videos' ? 'bg-zinc-700 text-white border-zinc-600' : 'text-zinc-400 hover:text-zinc-200 border-zinc-800'"
            class="px-2.5 py-1 rounded-full border text-xs font-medium transition shrink-0"
          >
            单集
          </button>
          <button
            @click="setViewMode('series')"
            :class="viewMode === 'series' ? 'bg-zinc-700 text-white border-zinc-600' : 'text-zinc-400 hover:text-zinc-200 border-zinc-800'"
            class="px-2.5 py-1 rounded-full border text-xs font-medium transition shrink-0"
          >
            系列<span v-if="seriesList.length"> {{ seriesList.length }}</span>
          </button>
        </div>
        <button
          @click="toggleColumns"
          class="shrink-0 px-2 py-1 rounded-lg bg-zinc-900 hover:bg-zinc-800 border border-zinc-800 text-xs text-zinc-300"
          :title="columns === 2 ? '当前双列，点击单列' : '当前单列，点击双列'"
        >
          {{ columns === 2 ? '▣' : '▤' }}
        </button>
      </div>

      <!-- 排序组 -->
      <div v-if="viewMode === 'videos'" class="max-w-[1600px] mx-auto px-4 flex items-center gap-2 mt-1" @click.stop>
        <span class="w-11 shrink-0 text-[11px] text-zinc-500">排序</span>
        <div class="flex min-w-0 flex-1 items-center gap-1.5 overflow-x-auto">
          <button
            v-for="item in [
              { key: 'recent', label: '最近' },
              { key: 'title', label: '标题' },
              { key: 'release_date', label: '日期' },
              { key: 'random', label: '乱序' },
            ]"
            :key="item.key"
            @click="sortKey = item.key; onSortKeyChange()"
            :class="sortKey === item.key ? 'bg-zinc-700 text-white border-zinc-600' : 'text-zinc-400 hover:text-zinc-200 border-zinc-800'"
            class="px-2.5 py-1 rounded-full border text-xs font-medium transition shrink-0"
          >
            {{ item.label }}
          </button>
        </div>
        <button
          v-if="sortKey !== 'random'"
          @click="toggleDirection"
          class="shrink-0 px-2 py-1 rounded-lg bg-zinc-900 hover:bg-zinc-800 border border-zinc-800 text-xs text-zinc-300"
          :title="sortDirection === 'asc' ? '当前升序，点击改为降序' : '当前降序，点击改为升序'"
        >
          {{ sortDirection === 'asc' ? '↑' : '↓' }}
        </button>
        <button
          v-else
          @click="reshuffle"
          class="shrink-0 px-2 py-1 rounded-lg bg-zinc-900 hover:bg-zinc-800 border border-zinc-800 text-xs text-zinc-300"
          title="换一组乱序"
        >
          ⟳
        </button>
      </div>

      <!-- 标签组：默认折叠，展开后才显示自建标签 -->
      <div class="max-w-[1600px] mx-auto px-4 pb-2 flex items-center gap-2 mt-1" @click.stop>
        <span class="w-11 shrink-0 text-[11px] text-zinc-500">标签</span>
        <template v-if="tagsExpanded">
          <div class="flex min-w-0 flex-1 items-center gap-1.5 overflow-x-auto">
            <button
              @click="toggleUntagged"
              :class="untaggedOnly ? 'bg-amber-500/20 border-amber-500 text-amber-300' : 'bg-zinc-900 border-zinc-800 text-zinc-400 hover:text-zinc-200'"
              class="px-2.5 py-1 rounded-full border text-xs font-medium transition shrink-0"
            >
              未打标签
            </button>
            <router-link
              to="/settings"
              class="px-2.5 py-1 rounded-full bg-zinc-900 border border-zinc-800 text-xs text-zinc-300 hover:text-white shrink-0"
            >
              + 新建标签
            </router-link>
            <button
              v-if="selectedTagIds.length > 1"
              @click="matchMode = matchMode === 'and' ? 'or' : 'and'"
              class="px-2.5 py-1 rounded-full bg-zinc-800 border border-zinc-700 text-xs font-medium text-indigo-300 hover:bg-zinc-700 transition shrink-0"
              title="切换多标签交集(AND)/并集(OR)"
            >
              {{ matchMode === 'and' ? 'AND' : 'OR' }}
            </button>
            <button
              v-for="tag in tags"
              :key="tag.id"
              @click="toggleTagFilter(tag.id)"
              class="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-medium transition border shrink-0"
              :style="
                selectedTagIds.includes(tag.id)
                  ? { backgroundColor: tag.color, borderColor: tag.color, color: '#fff' }
                  : { backgroundColor: 'transparent', borderColor: '#27272a', color: '#a1a1aa' }
              "
            >
              <span
                v-if="!selectedTagIds.includes(tag.id)"
                class="w-2 h-2 rounded-full"
                :style="{ backgroundColor: tag.color }"
              ></span>
              {{ tag.name }}
            </button>
          </div>
          <button
            @click="tagsExpanded = false"
            class="shrink-0 px-2 py-1 rounded-lg bg-zinc-900 border border-zinc-800 text-xs text-zinc-300"
            title="收起标签"
          >
            ▴
          </button>
        </template>
        <template v-else>
          <button
            @click="tagsExpanded = true"
            class="px-2 py-1 rounded-lg bg-zinc-900 border border-zinc-800 text-xs text-zinc-300"
          >
            {{ untaggedOnly ? '未打标签' : selectedTagIds.length ? `已选 ${selectedTagIds.length} 个` : '选择标签' }} ▾
          </button>
          <button
            v-if="selectedTagIds.length > 0 || untaggedOnly || searchQuery"
            @click="resetFilters"
            class="ml-auto text-xs text-zinc-400 hover:text-zinc-200 underline"
          >
            重置筛选 ({{ activeTotal }})
          </button>
        </template>
      </div>
    </header>

    <!-- 批量整理悬浮工具条 -->
    <div
      v-if="batchMode"
      class="sticky top-[184px] z-20 bg-indigo-950/90 backdrop-blur border-b border-indigo-800/60 px-4 py-2.5"
      @click.stop
    >
      <div class="max-w-[1600px] mx-auto flex flex-wrap items-center gap-3 text-xs">
        <span class="font-medium text-indigo-200">已选 {{ selectedVideoIds.length }} 部视频</span>
        <button @click="selectAll" class="px-2 py-1 rounded bg-indigo-900/70 hover:bg-indigo-800 text-indigo-100">
          全选当前
        </button>
        <button @click="selectedVideoIds = []" class="px-2 py-1 rounded bg-zinc-900/70 hover:bg-zinc-800 text-zinc-300">
          清空
        </button>

        <div class="flex items-center gap-2 ml-auto flex-wrap">
          <select
            v-model="batchTargetTagId"
            class="px-2.5 py-1 rounded bg-zinc-900 border border-zinc-700 text-zinc-100"
          >
            <option :value="null" disabled>选择目标标签...</option>
            <option v-for="t in tags" :key="t.id" :value="t.id">{{ t.name }}</option>
          </select>
          <button
            @click="applyBatchTag('add')"
            :disabled="!batchTargetTagId || selectedVideoIds.length === 0"
            class="px-3 py-1 rounded bg-emerald-600 hover:bg-emerald-500 disabled:opacity-40 text-white font-medium"
          >
            批量添加
          </button>
          <button
            @click="applyBatchTag('remove')"
            :disabled="!batchTargetTagId || selectedVideoIds.length === 0"
            class="px-3 py-1 rounded bg-rose-600 hover:bg-rose-500 disabled:opacity-40 text-white font-medium"
          >
            批量移除
          </button>
        </div>

        <!-- 系列：加入已有系列或输入新名称 -->
        <div class="w-full flex flex-wrap items-center gap-2 pt-2 mt-1 border-t border-indigo-800/50">
          <span class="font-medium text-indigo-200">系列</span>
          <select
            v-model="batchSeriesId"
            class="px-2.5 py-1 rounded bg-zinc-900 border border-zinc-700 text-zinc-100 max-w-[220px]"
            title="把选中影片加入已有系列"
          >
            <option :value="null" disabled>选择已有系列...</option>
            <option v-for="s in seriesList" :key="s.id" :value="s.id">{{ s.name }}（{{ s.episode_count }} 集）</option>
          </select>
          <input
            v-model="batchSeriesName"
            type="text"
            placeholder="或输入新系列名称"
            class="px-2.5 py-1 rounded bg-zinc-900 border border-zinc-700 text-zinc-100 w-44 focus:border-indigo-500 focus:outline-none"
            @keyup.enter="applySeriesAssign"
          />
          <button
            @click="applySeriesAssign"
            :disabled="selectedVideoIds.length === 0 || (!batchSeriesId && !batchSeriesName.trim())"
            class="px-3 py-1 rounded bg-indigo-600 hover:bg-indigo-500 disabled:opacity-40 text-white font-medium"
          >
            加入系列
          </button>
          <button
            @click="applySeriesDetach"
            :disabled="selectedVideoIds.length === 0"
            class="px-3 py-1 rounded bg-zinc-800 hover:bg-zinc-700 border border-zinc-700 disabled:opacity-40 text-zinc-200"
            title="只解除归属，不删除文件"
          >
            移出系列
          </button>
          <span v-if="seriesMessage" :class="seriesError ? 'text-rose-300' : 'text-indigo-200/90'">{{ seriesMessage }}</span>
          <span v-else class="text-indigo-300/50">集号从文件名或标题自动识别，可在系列页人工修正</span>
        </div>
      </div>
    </div>

    <!-- 主内容海报墙 -->
    <main
      ref="mainGridAreaRef"
      class="flex-1 max-w-[1600px] w-full mx-auto px-4 py-5 relative select-none"
      @pointerdown="onGridAreaPointerDown"
    >
      <div v-if="loading" class="py-20 text-center text-zinc-500 text-sm">
        正在加载影视库...
      </div>

      <!-- 系列视图：海报墙换成分集系列卡片 -->
      <div v-else-if="viewMode === 'series'">
        <p v-if="playedSeries !== null" class="mb-3 text-sm text-zinc-400">
          共 {{ activeTotal }} 个系列 · 已点播 {{ playedSeries }} 个
        </p>
        <div v-if="pagedSeries.length === 0" class="py-20 text-center space-y-3">
          <Layers class="w-12 h-12 text-zinc-700 mx-auto" />
          <p class="text-zinc-400 text-sm">还没有系列</p>
          <p class="text-zinc-600 text-xs">
            用「批量整理」选中同一部作品的多集，再输入系列名称「加入系列」
          </p>
        </div>
        <div v-else class="grid gap-4" :class="gridClass">
          <SeriesCard
            v-for="s in pagedSeries"
            :key="s.id"
            :series="s"
            @open="openSeries"
          />
        </div>
      </div>

      <div v-else-if="videos.length === 0" class="py-20 text-center space-y-3">
        <FolderOpen class="w-12 h-12 text-zinc-700 mx-auto" />
        <p class="text-zinc-400 text-sm">暂无符合条件的视频</p>
        <p class="text-zinc-600 text-xs">
          请前往「设置」选择媒体根目录并点击「重新扫描」
        </p>
      </div>

      <div
        v-else
        class="grid gap-4"
        :class="gridClass"
      >
        <VideoCard
          v-for="v in videos"
          :key="v.id"
          :video="v"
          :is-previewing="activePreviewId === v.id"
          :batch-mode="batchMode"
          :selected="selectedVideoIds.includes(v.id)"
          @toggle-preview="onTogglePreview"
          @open-detail="onOpenDetail"
          @toggle-select="onToggleSelect"
        />
      </div>

      <Pager
        :current-page="currentPage"
        :total-pages="totalPages"
        :total-items="activeTotal"
        @change="changePage"
      />

      <!-- 批量整理矩形拖框选区 -->
      <div
        v-if="dragBox.active"
        class="fixed pointer-events-none z-40 border border-indigo-400 bg-indigo-500/20 rounded"
        :style="dragBoxStyle"
      ></div>
    </main>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import {
  CheckSquare,
  Dices,
  FolderOpen,
  Layers,
  RefreshCw,
  Search,
  Settings,
  X,
} from 'lucide-vue-next'
import { api } from '../api/client'
import logoUrl from '../assets/mymv-logo.png'
import Pager from '../components/Pager.vue'
import VideoCard from '../components/VideoCard.vue'
import SeriesCard from '../components/SeriesCard.vue'
import { pageSize } from '../settings/ui'

const router = useRouter()

const videos = ref([])
const tags = ref([])
const uiModules = ref({})
const loading = ref(true)

const searchQuery = ref('')
const selectedTagIds = ref([])
const matchMode = ref('and')
const untaggedOnly = ref(false)
const tagsExpanded = ref(localStorage.getItem('mv_tags_expanded') === '1')
watch(tagsExpanded, (value) => localStorage.setItem('mv_tags_expanded', value ? '1' : '0'))

const SORT_STORAGE_KEY = 'mv_sort_state'
const COLUMNS_STORAGE_KEY = 'mv_grid_columns'
const GRID_SCROLL_KEY = 'mv_grid_scroll'

function readSortState() {
  try {
    return JSON.parse(localStorage.getItem(SORT_STORAGE_KEY) || '{}')
  } catch {
    return {}
  }
}
const savedSort = readSortState()
const sortKey = ref(savedSort.key || 'recent')
const sortDirection = ref(savedSort.direction || 'desc')
const sortSeed = ref(
  Number.isFinite(Number(savedSort.seed)) && Number(savedSort.seed) > 0
    ? Number(savedSort.seed)
    : Math.floor(Math.random() * 1_000_000_000)
)
// 手机默认双列；桌面始终用响应式断点，这个值只作用于 <640px。
const columns = ref(Number(localStorage.getItem(COLUMNS_STORAGE_KEY)) === 1 ? 1 : 2)
const gridClass = computed(() => [
  columns.value === 2 ? 'grid-cols-2' : 'grid-cols-1',
  'sm:grid-cols-2 md:grid-cols-3 lg:grid-cols-4 xl:grid-cols-5',
])

function persistSortState() {
  localStorage.setItem(
    SORT_STORAGE_KEY,
    JSON.stringify({ key: sortKey.value, direction: sortDirection.value, seed: sortSeed.value })
  )
}

function toggleDirection() {
  sortDirection.value = sortDirection.value === 'asc' ? 'desc' : 'asc'
}

function reshuffle() {
  sortSeed.value = Math.floor(Math.random() * 1_000_000_000)
}

function toggleColumns() {
  columns.value = columns.value === 2 ? 1 : 2
  localStorage.setItem(COLUMNS_STORAGE_KEY, String(columns.value))
}

const activePreviewId = ref(null)
const batchMode = ref(false)
const selectedVideoIds = ref([])
const batchTargetTagId = ref(null)

// 系列视图：单集仍是默认，切到系列后只看系列海报。
const VIEW_MODE_KEY = 'mv_view_mode'
const viewMode = ref(localStorage.getItem(VIEW_MODE_KEY) === 'series' ? 'series' : 'videos')
const seriesList = ref([])
const batchSeriesId = ref(null)
const batchSeriesName = ref('')
const seriesMessage = ref('')
const seriesError = ref(false)

const pagedSeries = ref([])
const scanStatus = ref({ running: false })
const currentPage = ref(1)
const activeTotal = ref(0)
const playedSeries = ref(null)
const totalPages = computed(() => Math.max(1, Math.ceil(activeTotal.value / pageSize.value)))

function scrollToTop() {
  window.scrollTo({ top: 0, behavior: 'auto' })
}

function resetPageAndTop() {
  currentPage.value = 1
  scrollToTop()
}

function changePage(page) {
  currentPage.value = Math.min(Math.max(1, page), totalPages.value)
  scrollToTop()
}

watch(totalPages, (value) => {
  if (currentPage.value > value) currentPage.value = value
})
watch([pageSize, viewMode], resetPageAndTop)

const mainGridAreaRef = ref(null)
const dragBox = reactive({
  tracking: false,
  active: false,
  startX: 0,
  startY: 0,
  curX: 0,
  curY: 0,
})

const dragBoxStyle = computed(() => {
  const left = Math.min(dragBox.startX, dragBox.curX)
  const top = Math.min(dragBox.startY, dragBox.curY)
  const width = Math.abs(dragBox.curX - dragBox.startX)
  const height = Math.abs(dragBox.curY - dragBox.startY)
  return { left: `${left}px`, top: `${top}px`, width: `${width}px`, height: `${height}px` }
})

let dragBaseSelection = []
let justFinishedDragBox = false
let searchDebounce = null
let scanPollTimer = null

function onGridAreaPointerDown(e) {
  if (!batchMode.value || e.pointerType !== 'mouse' || e.button !== 0) return
  if (['INPUT', 'SELECT', 'BUTTON'].includes(e.target.tagName)) return
  dragBox.tracking = true
  dragBox.active = false
  dragBox.startX = e.clientX
  dragBox.startY = e.clientY
  dragBox.curX = e.clientX
  dragBox.curY = e.clientY
  dragBaseSelection = e.shiftKey || e.ctrlKey ? [...selectedVideoIds.value] : []
  window.addEventListener('pointermove', onWindowPointerMove)
  window.addEventListener('pointerup', onWindowPointerUp)
}

function onWindowPointerMove(e) {
  if (!dragBox.tracking) return
  dragBox.curX = e.clientX
  dragBox.curY = e.clientY
  if (!dragBox.active && (Math.abs(dragBox.curX - dragBox.startX) > 6 || Math.abs(dragBox.curY - dragBox.startY) > 6)) {
    dragBox.active = true
  }
  if (dragBox.active && mainGridAreaRef.value) {
    const selLeft = Math.min(dragBox.startX, dragBox.curX)
    const selRight = Math.max(dragBox.startX, dragBox.curX)
    const selTop = Math.min(dragBox.startY, dragBox.curY)
    const selBottom = Math.max(dragBox.startY, dragBox.curY)
    const nextIds = new Set(dragBaseSelection)
    const cards = mainGridAreaRef.value.querySelectorAll('[data-video-id]')
    cards.forEach((el) => {
      const r = el.getBoundingClientRect()
      const intersects = !(r.right < selLeft || r.left > selRight || r.bottom < selTop || r.top > selBottom)
      if (intersects) {
        nextIds.add(Number(el.dataset.videoId))
      }
    })
    selectedVideoIds.value = Array.from(nextIds)
  }
}

function onWindowPointerUp() {
  if (dragBox.active) {
    justFinishedDragBox = true
    setTimeout(() => {
      justFinishedDragBox = false
    }, 100)
  }
  dragBox.tracking = false
  dragBox.active = false
  window.removeEventListener('pointermove', onWindowPointerMove)
  window.removeEventListener('pointerup', onWindowPointerUp)
}

function filters() {
  return { q: searchQuery.value, tag_ids: [...selectedTagIds.value],
    match_mode: matchMode.value, untagged: untaggedOnly.value }
}

let pageRequest = 0
async function fetchPage() {
  const request = ++pageRequest
  const params = { ...filters(), limit: pageSize.value, offset: (currentPage.value - 1) * pageSize.value }
  try {
    const series = viewMode.value === 'series'
    const res = series ? await api.listSeries(params) : await api.listVideos({
      ...params, sort: sortKey.value, direction: sortDirection.value, sort_tier: 'initials', seed: sortSeed.value,
    })
    if (request !== pageRequest) return
    activeTotal.value = res.total
    if (series) {
      pagedSeries.value = res.items
      playedSeries.value = res.played_series_count ?? null
    }
    else videos.value = res.items
  } catch (err) {
    if (request === pageRequest) console.error(err)
  } finally {
    if (request === pageRequest) loading.value = false
  }
}

async function fetchSeries() {
  try {
    const res = await api.listSeries({ compact: true })
    seriesList.value = res.items || []
    if (batchSeriesId.value && !seriesList.value.some((s) => s.id === batchSeriesId.value)) {
      batchSeriesId.value = null
    }
  } catch (err) {
    console.error(err)
  }
}

function setViewMode(mode) {
  viewMode.value = mode
  localStorage.setItem(VIEW_MODE_KEY, mode)
  activePreviewId.value = null
  if (mode === 'series') {
    batchMode.value = false
    selectedVideoIds.value = []
  }
}

function openSeries(seriesId) {
  sessionStorage.setItem(GRID_SCROLL_KEY, String(window.scrollY))
  const query = {
    sort: sortKey.value,
    direction: sortDirection.value,
    seed: String(sortSeed.value),
  }
  if (selectedTagIds.value.length) query.tag_ids = selectedTagIds.value.join(',')
  if (matchMode.value !== 'and') query.match_mode = matchMode.value
  if (untaggedOnly.value) query.untagged = '1'
  router.push({ path: `/series/${seriesId}`, query })
}

async function applySeriesAssign() {
  const ids = selectedVideoIds.value
  if (ids.length === 0) return
  const name = batchSeriesName.value.trim()
  if (!batchSeriesId.value && !name) return
  try {
    // 新名称优先于下拉选择，避免两者同时填时把影片加错系列。
    const payload = name
      ? { video_ids: ids, name }
      : { video_ids: ids, series_id: batchSeriesId.value }
    const res = await api.assignSeries(payload)
    seriesMessage.value = `已加入《${res.series_name}》，共 ${res.affected} 集`
    seriesError.value = false
    batchSeriesName.value = ''
    batchSeriesId.value = res.series_id
    await Promise.all([fetchPage(), fetchSeries()])
  } catch (err) {
    seriesMessage.value = `加入失败：${err.message || err}`
    seriesError.value = true
  }
}

async function applySeriesDetach() {
  const ids = selectedVideoIds.value
  if (ids.length === 0) return
  try {
    const res = await api.assignSeries({ video_ids: ids, action: 'detach' })
    seriesMessage.value = `已移出 ${res.affected} 部`
    seriesError.value = false
    await Promise.all([fetchPage(), fetchSeries()])
  } catch (err) {
    seriesMessage.value = `移出失败：${err.message || err}`
    seriesError.value = true
  }
}

async function fetchInitial() {
  loading.value = true
  try {
    const [tagRes, setRes] = await Promise.all([api.listTags(), api.getSettings()])
    tags.value = tagRes.items || []
    uiModules.value = setRes.ui_modules || {}
    if (tags.value.length > 0 && !batchTargetTagId.value) {
      batchTargetTagId.value = tags.value[0].id
    }
  } catch (err) {
    console.error(err)
  }
  await fetchPage()
  await fetchSeries()
  const savedScroll = Number(sessionStorage.getItem(GRID_SCROLL_KEY) || 0)
  if (savedScroll > 0) {
    sessionStorage.removeItem(GRID_SCROLL_KEY)
    await nextTick()
    window.scrollTo({ top: savedScroll })
  }
}

watch([searchQuery, selectedTagIds, matchMode, untaggedOnly, sortKey, sortDirection, sortSeed], () => {
  resetPageAndTop()
  selectedVideoIds.value = []
  persistSortState()
}, { deep: true })
watch([currentPage, pageSize, viewMode, searchQuery, selectedTagIds, matchMode, untaggedOnly,
  sortKey, sortDirection, sortSeed], () => {
  ++pageRequest
  activePreviewId.value = null
  clearTimeout(searchDebounce)
  searchDebounce = setTimeout(fetchPage, 100)
}, { deep: true })

function onSortKeyChange() {
  if (sortKey.value === 'title') sortDirection.value = 'asc'
  else if (sortKey.value === 'random') sortSeed.value = Math.floor(Math.random() * 1_000_000_000)
  else sortDirection.value = 'desc'
}

function toggleTagFilter(tagId) {
  untaggedOnly.value = false
  const idx = selectedTagIds.value.indexOf(tagId)
  if (idx >= 0) {
    selectedTagIds.value.splice(idx, 1)
  } else {
    selectedTagIds.value.push(tagId)
  }
}

function toggleUntagged() {
  untaggedOnly.value = !untaggedOnly.value
  if (untaggedOnly.value) {
    selectedTagIds.value = []
  }
}

function resetFilters() {
  searchQuery.value = ''
  selectedTagIds.value = []
  untaggedOnly.value = false
}

function onBackgroundClick() {
  activePreviewId.value = null
}

function onTogglePreview(videoId) {
  activePreviewId.value = activePreviewId.value === videoId ? null : videoId
}

function onOpenDetail(videoId) {
  activePreviewId.value = null
  sessionStorage.setItem(GRID_SCROLL_KEY, String(window.scrollY))
  router.push(`/video/${videoId}`)
}

function toggleBatchMode() {
  batchMode.value = !batchMode.value
  activePreviewId.value = null
  if (!batchMode.value) {
    selectedVideoIds.value = []
  }
}

function onToggleSelect(videoId) {
  if (dragBox.active || justFinishedDragBox) return
  const idx = selectedVideoIds.value.indexOf(videoId)
  if (idx >= 0) selectedVideoIds.value.splice(idx, 1)
  else selectedVideoIds.value.push(videoId)
}

async function selectAll() {
  const query = filters()
  try {
    const ids = await api.videoIds(query)
    if (batchMode.value && JSON.stringify(filters()) === JSON.stringify(query)) selectedVideoIds.value = ids
  } catch (err) {
    alert(err.message || '全选失败，请重试')
  }
}

async function applyBatchTag(action) {
  if (!batchTargetTagId.value || selectedVideoIds.value.length === 0) return
  await api.batchTags({
    video_ids: selectedVideoIds.value,
    tag_ids: [batchTargetTagId.value],
    action,
  })
  await fetchPage()
}

async function pickRandom() {
  try {
    if (viewMode.value === 'series') {
      if (!activeTotal.value) return
      const res = await api.listSeries({ ...filters(), limit: 1, offset: Math.floor(Math.random() * activeTotal.value) })
      if (res.items.length) openSeries(res.items[0].id)
      return
    }
    const v = await api.randomVideo({
      q: searchQuery.value,
      tag_ids: selectedTagIds.value,
      match_mode: matchMode.value,
      untagged: untaggedOnly.value,
    })
    router.push(`/video/${v.id}`)
  } catch {
    // No matching video
  }
}

async function startScan() {
  const res = await api.triggerScan()
  scanStatus.value = res.status || { running: true }
  if (res.started === false) {
    if (res.reason === 'no_scan_roots') {
      alert('请先在「设置 → 媒体目录与扫描」添加扫描根目录')
    }
    return
  }
  pollScan()
}

function pollScan() {
  clearInterval(scanPollTimer)
  scanPollTimer = setInterval(async () => {
    const st = await api.getScanStatus()
    scanStatus.value = st
    if (!st.running) {
      clearInterval(scanPollTimer)
      await fetchPage()
    }
  }, 1200)
}

onMounted(() => {
  fetchInitial()
  window.addEventListener('mv:bosskey', onBackgroundClick)
})

onBeforeUnmount(() => {
  clearTimeout(searchDebounce)
  clearInterval(scanPollTimer)
  onWindowPointerUp()
  window.removeEventListener('mv:bosskey', onBackgroundClick)
})
</script>
