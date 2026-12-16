<template>
  <div class="min-h-screen bg-zinc-950 text-zinc-100">
    <header class="border-b border-zinc-800 bg-zinc-950/90 sticky top-0 z-20 backdrop-blur">
      <div class="max-w-4xl mx-auto px-4 py-3 flex items-center gap-3">
        <router-link
          to="/"
          class="p-1.5 rounded-lg hover:bg-zinc-800 text-zinc-300 transition"
        >
          <ArrowLeft class="w-5 h-5" />
        </router-link>
        <h1 class="text-lg font-semibold">系统设置与整理工具</h1>
      </div>
    </header>

    <main class="max-w-4xl mx-auto px-4 py-6 space-y-8">
      <!-- 0. 后台任务进度 -->
      <section class="bg-zinc-900/60 border border-zinc-800 rounded-2xl p-5 space-y-3">
        <div class="flex items-center justify-between">
          <h2 class="text-base font-semibold">后台任务</h2>
          <span class="text-[11px] text-zinc-500">每 3 秒刷新</span>
        </div>
        <div class="grid sm:grid-cols-2 gap-3 text-xs">
          <div class="rounded-lg bg-zinc-950 border border-zinc-800 p-3">
            <div class="text-zinc-400">媒体扫描</div>
            <div class="mt-1 text-zinc-100" v-if="jobStatus.scan">
              {{ jobStatus.scan.running ? '进行中' : '空闲' }}
              <span v-if="jobStatus.scan.running">
                · {{ jobStatus.scan.processed }}/{{ jobStatus.scan.total_scanned }}
              </span>
              <span v-if="jobStatus.scan.last_scan_at" class="text-zinc-500">
                · 上次 {{ jobStatus.scan.last_scan_at }}
              </span>
            </div>
            <div v-else class="mt-1 text-zinc-500">读取中…</div>
          </div>
          <div class="rounded-lg bg-zinc-950 border border-zinc-800 p-3">
            <div class="text-zinc-400">缩略图生成</div>
            <div class="mt-1 text-zinc-100" v-if="jobStatus.thumbs">
              {{ jobStatus.thumbs.running ? '进行中' : '空闲' }}
              <span v-if="jobStatus.thumbs.total">
                · {{ jobStatus.thumbs.processed }}/{{ jobStatus.thumbs.total }}
              </span>
              <span class="text-zinc-500">
                · 已缓存 {{ jobStatus.thumbs.cached }}/{{ jobStatus.thumbs.total_videos }}
              </span>
            </div>
            <div v-else class="mt-1 text-zinc-500">读取中…</div>
          </div>
        </div>
        <p v-if="jobStatus.scan?.error || jobStatus.thumbs?.last_error" class="text-xs text-rose-400">
          {{ jobStatus.scan?.error || jobStatus.thumbs?.last_error }}
        </p>
      </section>

      <!-- 1. 媒体目录扫描设置 -->
      <section class="bg-zinc-900/60 border border-zinc-800 rounded-2xl p-5 space-y-4">
        <div class="flex items-center justify-between">
          <div>
            <h2 class="text-base font-semibold">媒体目录与扫描</h2>
            <p class="text-xs text-zinc-400 mt-0.5">
              严格只读访问（映射路径：{{ settings.media_dir || '/media' }}）
            </p>
          </div>
          <button
            @click="triggerScan"
            :disabled="!settings.scan_roots?.length"
            :title="settings.scan_roots?.length ? '扫描已添加的目录' : '请先添加扫描根目录'"
            class="px-3.5 py-1.5 rounded-lg bg-indigo-600 hover:bg-indigo-500 disabled:opacity-40 disabled:cursor-not-allowed text-xs font-medium text-white transition"
          >
            立即扫描入库
          </button>
        </div>

        <!-- 已选根目录 -->
        <div class="space-y-2">
          <div class="text-xs font-medium text-zinc-400">已启用的扫描根目录（未添加时不会扫描任何目录）：</div>
          <div class="flex flex-wrap gap-2">
            <span
              v-for="root in settings.scan_roots"
              :key="root"
              class="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-lg bg-zinc-800 text-xs text-zinc-200"
            >
              {{ root }}
              <button @click="removeRoot(root)" class="text-zinc-400 hover:text-rose-400">
                <X class="w-3.5 h-3.5" />
              </button>
            </span>
            <span v-if="!settings.scan_roots?.length" class="text-xs text-zinc-500 italic">
              尚未添加扫描根目录，请从下方目录树添加
            </span>
          </div>
        </div>

        <!-- 目录浏览器 -->
        <div class="bg-zinc-950 border border-zinc-800 rounded-xl p-3 space-y-2">
          <div class="flex items-center justify-between text-xs text-zinc-400">
            <span>浏览目录: <code class="text-zinc-200">{{ fsBrowser.current_path }}</code></span>
            <div class="flex gap-2">
              <button
                v-if="fsBrowser.parent_path"
                @click="browseDir(fsBrowser.parent_path)"
                class="px-2 py-1 rounded bg-zinc-800 hover:bg-zinc-700 text-zinc-200"
              >
                返回上级
              </button>
              <button
                v-if="fsBrowser.exists"
                @click="addRoot(fsBrowser.current_path)"
                class="px-2 py-1 rounded bg-indigo-600/80 hover:bg-indigo-600 text-white"
              >
                添加当前目录
              </button>
            </div>
          </div>
          <div class="max-h-40 overflow-y-auto divide-y divide-zinc-900">
            <div
              v-for="d in fsBrowser.directories"
              :key="d.path"
              class="flex items-center justify-between py-1.5 px-2 hover:bg-zinc-900 rounded text-xs cursor-pointer"
              @click="browseDir(d.path)"
            >
              <span class="flex items-center gap-2 text-zinc-200">
                <Folder class="w-3.5 h-3.5 text-amber-400" />
                {{ d.name }}
              </span>
              <button
                @click.stop="addRoot(d.path)"
                class="text-indigo-400 hover:text-indigo-300"
              >
                + 设为扫描根
              </button>
            </div>
            <div v-if="!fsBrowser.directories?.length" class="py-3 text-center text-xs text-zinc-600">
              {{ fsBrowser.exists ? '当前目录下无子文件夹' : '媒体目录尚未挂载或不存在' }}
            </div>
          </div>
        </div>

        <div class="flex items-center gap-3 text-xs">
          <label class="text-zinc-400">定时增量扫描间隔（分钟，0 为关闭）：</label>
          <input
            v-model.number="settings.auto_scan_interval_min"
            type="number"
            min="0"
            max="1440"
            @change="saveSettings"
            class="w-24 px-2.5 py-1 rounded bg-zinc-950 border border-zinc-800 text-zinc-100"
          />
        </div>
      </section>

      <!-- 2. 全局预设标签库管理 -->
      <section class="bg-zinc-900/60 border border-zinc-800 rounded-2xl p-5 space-y-4">
        <h2 class="text-base font-semibold">全局预设标签库</h2>

        <form @submit.prevent="addTag" class="flex flex-wrap items-center gap-2">
          <input
            v-model="newTag.name"
            type="text"
            placeholder="新标签名称"
            required
            class="px-3 py-1.5 rounded-lg bg-zinc-950 border border-zinc-800 text-sm text-zinc-100 flex-1 min-w-[140px]"
          />
          <input
            v-model="newTag.color"
            type="color"
            class="w-10 h-8 rounded bg-transparent border border-zinc-700 cursor-pointer"
          />
          <input
            v-model.number="newTag.sort_order"
            type="number"
            placeholder="排序权重"
            class="w-24 px-2.5 py-1.5 rounded-lg bg-zinc-950 border border-zinc-800 text-sm text-zinc-100"
          />
          <button
            type="submit"
            class="px-4 py-1.5 rounded-lg bg-indigo-600 hover:bg-indigo-500 text-sm font-medium text-white"
          >
            添加标签
          </button>
        </form>

        <div class="divide-y divide-zinc-800/70">
          <div
            v-for="tag in tags"
            :key="tag.id"
            class="py-2.5 flex flex-wrap items-center gap-3"
          >
            <input
              v-model="tag.color"
              type="color"
              @change="updateTag(tag)"
              class="w-7 h-7 rounded bg-transparent border border-zinc-700 cursor-pointer"
            />
            <input
              v-model="tag.name"
              @blur="updateTag(tag)"
              class="px-2.5 py-1 rounded bg-zinc-950 border border-zinc-800 text-sm text-zinc-100 flex-1 min-w-[120px]"
            />
            <input
              v-model.number="tag.sort_order"
              type="number"
              @change="updateTag(tag)"
              class="w-20 px-2 py-1 rounded bg-zinc-950 border border-zinc-800 text-xs text-zinc-300"
              title="排序权重（越小越靠前）"
            />
            <span class="text-xs text-zinc-500 w-16 text-right">{{ tag.video_count }} 部</span>
            <button
              @click="deleteTag(tag.id)"
              class="p-1.5 text-zinc-500 hover:text-rose-400 transition"
              title="删除标签"
            >
              <Trash2 class="w-4 h-4" />
            </button>
          </div>
          <div v-if="tags.length === 0" class="py-4 text-center text-xs text-zinc-500">
            暂无预设标签
          </div>
        </div>
      </section>

      <!-- 3. 安全锁屏与鉴权 -->
      <section class="bg-zinc-900/60 border border-zinc-800 rounded-2xl p-5 space-y-4">
        <div class="flex items-center justify-between">
          <div>
            <h2 class="text-base font-semibold">访问密码 / PIN 锁屏</h2>
            <p class="text-xs text-zinc-400 mt-0.5">开启后适用于公网 DDNS 访问及 Android 端 JWT 鉴权</p>
          </div>
          <label class="inline-flex items-center gap-2 cursor-pointer text-sm">
            <input type="checkbox" v-model="authForm.enabled" class="accent-indigo-500 w-4 h-4" />
            <span>{{ authForm.enabled ? '已开启' : '已关闭' }}</span>
          </label>
        </div>

        <div class="grid sm:grid-cols-2 gap-3">
          <input
            v-model="authForm.password"
            type="password"
            placeholder="设置/修改访问密码（留空不改）"
            class="px-3 py-2 rounded-lg bg-zinc-950 border border-zinc-800 text-sm"
          />
          <input
            v-model="authForm.pin"
            type="password"
            inputmode="numeric"
            placeholder="设置/修改数字 PIN 码（留空不改）"
            class="px-3 py-2 rounded-lg bg-zinc-950 border border-zinc-800 text-sm"
          />
        </div>
        <div class="flex items-center gap-3">
          <button
            @click="saveAuth"
            class="px-4 py-1.5 rounded-lg bg-indigo-600 hover:bg-indigo-500 text-xs font-medium text-white"
          >
            保存安全设置
          </button>
          <span v-if="authMsg" class="text-xs text-emerald-400">{{ authMsg }}</span>
        </div>
      </section>

      <!-- 4. 前端模块显示开关 -->
      <section class="bg-zinc-900/60 border border-zinc-800 rounded-2xl p-5 space-y-3">
        <h2 class="text-base font-semibold">界面功能模块开关</h2>
        <div class="grid sm:grid-cols-2 gap-3 text-sm" v-if="settings.ui_modules">
          <label class="flex items-center gap-2 cursor-pointer">
            <input type="checkbox" v-model="settings.ui_modules.show_random_pick" @change="saveSettings" class="accent-indigo-500" />
            <span>显示「盲盒随机推荐」按钮</span>
          </label>
          <label class="flex items-center gap-2 cursor-pointer">
            <input type="checkbox" v-model="settings.ui_modules.show_batch_mode" @change="saveSettings" class="accent-indigo-500" />
            <span>显示「批量整理」按钮</span>
          </label>
          <label class="flex items-center gap-2 cursor-pointer">
            <input type="checkbox" v-model="settings.ui_modules.show_backup" @change="saveSettings" class="accent-indigo-500" />
            <span>启用「备份与恢复」功能</span>
          </label>
        </div>
      </section>

      <!-- 4b. 播放器设置（本机保存） -->
      <section class="bg-zinc-900/60 border border-zinc-800 rounded-2xl p-5 space-y-3">
        <div>
          <h2 class="text-base font-semibold">播放器设置</h2>
          <p class="text-xs text-zinc-400 mt-0.5">仅保存在当前浏览器。安卓端可单独设置。</p>
        </div>
        <div class="grid sm:grid-cols-2 gap-3 text-sm">
          <label class="flex items-center justify-between gap-2">
            <span>默认播放画质</span>
            <select v-model="playerSettings.defaultQuality" class="px-2 py-1 rounded bg-zinc-950 border border-zinc-800">
              <option v-for="(label, key) in qualityChoices" :key="key" :value="key">{{ label }}</option>
            </select>
          </label>
          <p class="self-center text-xs text-zinc-400">4K（2160p）需要服务器转码。所选画质高于片源或分辨率未知时按原画播放。</p>
          <label class="flex items-center justify-between gap-2">
            <span>默认倍速</span>
            <select v-model.number="playerSettings.defaultSpeed" class="px-2 py-1 rounded bg-zinc-950 border border-zinc-800">
              <option v-for="rate in [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2, 2.25, 2.5, 2.75, 3]" :key="rate" :value="rate">{{ rate }}×</option>
            </select>
          </label>
          <label class="flex items-center justify-between gap-2">
            <span>长按倍速</span>
            <select v-model.number="playerSettings.longPressSpeed" class="px-2 py-1 rounded bg-zinc-950 border border-zinc-800">
              <option v-for="rate in [1.5, 2, 2.5, 3, 3.5, 4]" :key="rate" :value="rate">{{ rate }}×</option>
            </select>
          </label>
          <label class="flex items-center justify-between gap-2">
            <span>控制条自动收起</span>
            <select v-model.number="playerSettings.controlsHideSeconds" class="px-2 py-1 rounded bg-zinc-950 border border-zinc-800">
              <option v-for="sec in [3, 4, 5, 6, 7, 8, 9, 10, 12, 15]" :key="sec" :value="sec">{{ sec }} 秒</option>
            </select>
          </label>
          <label class="flex items-center gap-2 cursor-pointer">
            <input type="checkbox" v-model="playerSettings.rememberPosition" class="accent-indigo-500" />
            <span>记忆播放位置</span>
          </label>
          <label class="flex items-center gap-2 cursor-pointer">
            <input type="checkbox" v-model="playerSettings.autoPlayNext" class="accent-indigo-500" />
            <span>播完自动下一集</span>
          </label>
          <label class="flex items-center gap-2 cursor-pointer">
            <input type="checkbox" v-model="playerSettings.showPauseIndicator" class="accent-indigo-500" />
            <span>暂停时显示中央播放按钮</span>
          </label>
          <label class="flex items-center gap-2 cursor-pointer">
            <input type="checkbox" v-model="playerSettings.showBuffering" class="accent-indigo-500" />
            <span>缓冲时显示中央提示</span>
          </label>
          <label class="flex items-center gap-2 cursor-pointer">
            <input type="checkbox" v-model="playerSettings.showPlaybackStats" class="accent-indigo-500" />
            <span>默认显示播放调试信息</span>
          </label>
          <label class="flex items-center gap-2 cursor-pointer">
            <input type="checkbox" v-model="playerSettings.showCardBadges" class="accent-indigo-500" />
            <span>海报墙显示时长/分辨率角标</span>
          </label>
        </div>
        <label class="flex items-center gap-2 cursor-pointer text-sm">
          <input type="checkbox" v-model="playerSettings.showThumbnails" class="accent-indigo-500" />
          进度条显示缩略图
        </label>
        <div class="border-t border-zinc-800 pt-3 space-y-3 text-sm">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <label class="flex items-center gap-2 cursor-pointer">
              <input type="checkbox" v-model="playerSettings.cardPreviewEnabled" class="accent-indigo-500" />
              卡片静音预览
            </label>
            <span class="text-xs text-zinc-400" v-if="playerSettings.cardPreviewEnabled">
              每轮 {{ playerSettings.previewCount * playerSettings.previewSeconds }} 秒
            </span>
            <span class="text-xs text-zinc-400" v-else>单击卡片直接进入详情</span>
          </div>
          <div v-if="playerSettings.cardPreviewEnabled" class="grid sm:grid-cols-2 gap-3">
            <label class="flex items-center justify-between gap-2">
              预览片段数量
              <select v-model.number="playerSettings.previewCount" class="px-2 py-1 rounded bg-zinc-950 border border-zinc-800">
                <option v-for="count in 6" :key="count" :value="count">{{ count }} 段</option>
              </select>
            </label>
            <label class="flex items-center justify-between gap-2">
              每段预览时长
              <select v-model.number="playerSettings.previewSeconds" class="px-2 py-1 rounded bg-zinc-950 border border-zinc-800">
                <option v-for="sec in 9" :key="sec" :value="sec + 1">{{ sec + 1 }} 秒</option>
              </select>
            </label>
            <label class="flex items-center gap-2 cursor-pointer">
              <input type="checkbox" v-model="playerSettings.preferHotspots" class="accent-indigo-500" />
              优先预览精彩点
            </label>
          </div>
        </div>
        <div class="grid gap-3 text-sm sm:grid-cols-2">
          <label class="flex items-center gap-2"><input type="checkbox" class="accent-indigo-500" v-model="playerSettings.rememberParameters" />记住上次画质、倍速和比例</label>
          <label class="flex items-center gap-2"><input type="checkbox" class="accent-indigo-500" v-model="playerSettings.backgroundPlayback" />后台及熄屏播放</label>
          <label class="flex items-center gap-2"><input type="checkbox" class="accent-indigo-500" v-model="playerSettings.swipeControls" />滑动控制进度、亮度和音量</label>
          <p class="text-xs text-zinc-400">后台播放取决于浏览器支持。横滑快进快退，左侧竖滑调画面亮度，右侧调视频音量。</p>
        </div>
        <button @click="resetPlayerSettings" class="text-xs text-indigo-300 hover:text-indigo-200 underline">
          恢复播放器默认设置
        </button>
      </section>

      <section class="bg-zinc-900/60 border border-zinc-800 rounded-2xl p-5 space-y-3">
        <div>
          <h2 class="text-base font-semibold">界面与分页</h2>
          <p class="text-xs text-zinc-400 mt-0.5">仅保存在当前浏览器；筛选或切换视图后自动回到第一页顶部。</p>
        </div>
        <label class="flex items-center gap-3 text-sm">
          <span>每页显示</span>
          <select v-model.number="pageSize" class="px-2 py-1 rounded bg-zinc-950 border border-zinc-800">
            <option :value="20">20 部/篇</option>
            <option :value="30">30 部/篇</option>
            <option :value="40">40 部/篇</option>
            <option :value="50">50 部/篇</option>
          </select>
        </label>
      </section>

      <section class="bg-zinc-900/60 border border-zinc-800 rounded-2xl p-5 space-y-3">
        <h2 class="font-semibold">服务器转码缓存</h2>
        <p class="text-sm text-zinc-300" v-if="cache">可清理 {{ cacheSize(cache.idle_bytes) }} · 使用中 {{ cacheSize(cache.active_bytes) }}</p>
        <p class="text-xs text-zinc-400">仅清理闲置转码文件，保留活动会话、原视频、封面和观看记录。</p>
        <div class="flex items-center gap-4 text-sm">
          <button class="rounded-lg bg-indigo-600 px-3 py-2 disabled:opacity-50" :disabled="cacheBusy || !cache?.idle_bytes" @click="checkCache(true)">清理闲置缓存</button>
          <button class="text-indigo-300" :disabled="cacheBusy" @click="checkCache(false)">刷新</button>
          <span role="status">{{ cacheStatus }}</span>
        </div>
      </section>

      <!-- 5. 数据一键备份与恢复 -->
      <section
        v-if="settings.ui_modules?.show_backup !== false"
        class="bg-zinc-900/60 border border-zinc-800 rounded-2xl p-5 space-y-4"
      >
        <div>
          <h2 class="text-base font-semibold">数据一键备份与恢复</h2>
          <p class="text-xs text-zinc-400 mt-0.5">
            导出/导入全局标签库、视频指纹映射、观看进度及高光热点标记（轻量 JSON）
          </p>
        </div>
        <div class="flex flex-wrap items-center gap-3">
          <button
            @click="exportJson"
            class="inline-flex items-center gap-2 px-4 py-2 rounded-lg bg-zinc-800 hover:bg-zinc-700 text-xs font-medium"
          >
            <Download class="w-4 h-4" />
            导出 JSON 备份
          </button>
          <label class="inline-flex items-center gap-2 px-4 py-2 rounded-lg bg-indigo-600/80 hover:bg-indigo-600 text-xs font-medium text-white cursor-pointer">
            <Upload class="w-4 h-4" />
            导入 JSON 恢复
            <input type="file" accept=".json,application/json" class="hidden" @change="importJson" />
          </label>
          <span v-if="backupMsg" class="text-xs text-emerald-400">{{ backupMsg }}</span>
        </div>
      </section>
    </main>
  </div>
</template>

<script setup>
import { onMounted, onUnmounted, reactive, ref } from 'vue'
import { ArrowLeft, Download, Folder, Trash2, Upload, X } from 'lucide-vue-next'
import { qualityChoices } from '../settings/quality'
import { pageSize } from '../settings/ui'
import { api, setToken } from '../api/client'
import { playerSettings, resetPlayerSettings } from '../settings/player'

const settings = ref({ scan_roots: [], auto_scan_interval_min: 0, ui_modules: {} })
const fsBrowser = ref({ current_path: '', parent_path: null, exists: false, directories: [] })
const tags = ref([])
const newTag = reactive({ name: '', color: '#6366f1', sort_order: 0 })

const authForm = reactive({ enabled: false, password: '', pin: '' })
const authMsg = ref('')
const backupMsg = ref('')
const jobStatus = ref({ scan: null, thumbs: null })
let jobTimer = null

async function refreshJobs() {
  try {
    const [scan, thumbs] = await Promise.all([api.getScanStatus(), api.getThumbStatus()])
    jobStatus.value = { scan, thumbs }
  } catch {
    // Status is best-effort; the settings page must remain usable if it fails.
  }
}

async function loadAll() {
  const [s, t, a] = await Promise.all([api.getSettings(), api.listTags(), api.getAuthStatus()])
  settings.value = s
  tags.value = t.items || []
  authForm.enabled = a.auth_enabled
  await browseDir('')
}

async function browseDir(path) {
  fsBrowser.value = await api.browseFs(path)
}

async function addRoot(path) {
  if (!settings.value.scan_roots.includes(path)) {
    settings.value.scan_roots.push(path)
    await saveSettings()
  }
}

async function removeRoot(path) {
  settings.value.scan_roots = settings.value.scan_roots.filter((r) => r !== path)
  await saveSettings()
}

async function saveSettings() {
  settings.value = await api.updateSettings({
    scan_roots: settings.value.scan_roots,
    auto_scan_interval_min: settings.value.auto_scan_interval_min,
    ui_modules: settings.value.ui_modules,
  })
}

async function triggerScan() {
  if (!settings.value.scan_roots?.length) {
    alert('请先添加扫描根目录')
    return
  }
  const res = await api.triggerScan()
  if (res.started === false) {
    alert(res.status?.error || '扫描未启动')
    return
  }
  alert('已触发后台扫描，可返回总览页查看结果')
}

async function addTag() {
  await api.createTag({ ...newTag })
  newTag.name = ''
  const res = await api.listTags()
  tags.value = res.items || []
}

async function updateTag(tag) {
  await api.updateTag(tag.id, { name: tag.name, color: tag.color, sort_order: tag.sort_order })
}

async function deleteTag(id) {
  await api.deleteTag(id)
  tags.value = tags.value.filter((t) => t.id !== id)
}

async function saveAuth() {
  authMsg.value = ''
  try {
    const res = await api.setupAuth({
      auth_enabled: authForm.enabled,
      password: authForm.password || undefined,
      pin: authForm.pin || undefined,
    })
    setToken(res.access_token)
    if (res.access_token) await api.refreshMediaSession()
    authForm.password = ''
    authForm.pin = ''
    authMsg.value = '安全设置已保存'
  } catch (err) {
    authMsg.value = err.message
  }
}

async function exportJson() {
  const data = await api.exportBackup()
  const blob = new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `mymv-backup-${new Date().toISOString().slice(0, 10)}.json`
  a.click()
  URL.revokeObjectURL(url)
}

async function importJson(e) {
  const file = e.target.files?.[0]
  if (!file) return
  const text = await file.text()
  const parsed = JSON.parse(text)
  const res = await api.importBackup(parsed)
  backupMsg.value = `恢复成功：标签 ${res.restored_tags} 个，立即匹配 ${res.matched_videos} 部，待扫描自动兑现 ${res.pending_videos || 0} 部`
  if (res.conflict_videos) {
    backupMsg.value += `（其中 ${res.conflict_videos} 部原目录已有不同内容，已保留至原片重新入库）`
  }
  await loadAll()
}

const cache = ref(null)
const cacheBusy = ref(false)
const cacheStatus = ref('')
const cacheSize = n => n > 0 && n < 1048576 ? Math.ceil(n / 1024) + ' KiB' : (n / 1048576).toFixed(1) + ' MiB'
async function checkCache(clear) {
  if (cacheBusy.value || (clear && !confirm('清理这台服务器上的闲置转码缓存？'))) return
  cacheBusy.value = true
  cacheStatus.value = '正在处理…'
  try {
    const result = await api.transcodeCache(clear)
    if (!Number.isFinite(result.idle_bytes)) throw new Error()
    cache.value = result
    cacheStatus.value = result.failed ? '部分缓存无法处理' : clear ? '已清理' : ''
  } catch {
    cache.value = null
    cacheStatus.value = '缓存管理暂不可用'
  } finally {
    cacheBusy.value = false
  }
}

onMounted(async () => {
  checkCache(false)
  await loadAll()
  await refreshJobs()
  jobTimer = setInterval(refreshJobs, 3000)
})
onUnmounted(() => {
  if (jobTimer) clearInterval(jobTimer)
})
</script>
