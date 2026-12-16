<template>
  <div class="min-h-screen bg-zinc-950 text-zinc-100">
    <!-- 顶部返回与标题栏 -->
    <header class="border-b border-zinc-800/80 bg-zinc-950/90 sticky top-0 z-20 backdrop-blur">
      <div class="max-w-7xl mx-auto px-4 py-3 flex items-center gap-3">
        <router-link
          :to="backTarget"
          class="p-1.5 rounded-lg hover:bg-zinc-800 text-zinc-300 transition"
          title="返回"
        >
          <ArrowLeft class="w-5 h-5" />
        </router-link>
        <h1 class="text-base sm:text-lg font-semibold truncate flex-1">{{ video?.title || '加载中...' }}</h1>
        <span v-if="video?.qsv_available || video?.vaapi_available" class="text-[11px] px-2 py-0.5 rounded bg-emerald-500/15 text-emerald-400 border border-emerald-500/30">
          {{ video?.qsv_available ? 'Intel QSV' : 'Intel VAAPI' }} 硬编就绪
        </span>
      </div>
    </header>

    <main v-if="video" class="max-w-7xl mx-auto px-4 py-5 space-y-6">
      <!-- 所属系列：集号、上下集与系列入口 -->
      <div
        v-if="seriesInfo"
        class="flex flex-wrap items-center gap-3 px-3 py-2 rounded-xl bg-zinc-900/70 border border-zinc-800/80"
      >
        <router-link
          :to="`/series/${seriesInfo.id}`"
          class="text-xs font-medium text-indigo-300 hover:text-indigo-200 truncate"
          :title="`进入《${seriesInfo.name}》分集列表`"
        >
          《{{ seriesInfo.name }}》
        </router-link>
        <span class="text-[11px] text-zinc-400">{{ seriesEpisodeLabel }}</span>
        <span class="text-[11px] text-zinc-500">共 {{ seriesInfo.episode_count }} 集</span>
        <div class="ml-auto flex items-center gap-1.5">
          <button
            @click="openEpisode(prevEpisode.id)"
            :disabled="!prevEpisode"
            class="px-2.5 py-1 rounded bg-zinc-800 hover:bg-zinc-700 border border-zinc-700 text-[11px] disabled:opacity-40"
          >
            上一集
          </button>
          <button
            @click="openEpisode(nextEpisode.id)"
            :disabled="!nextEpisode"
            class="px-2.5 py-1 rounded bg-zinc-800 hover:bg-zinc-700 border border-zinc-700 text-[11px] disabled:opacity-40"
          >
            下一集
          </button>
        </div>
      </div>
      <!-- 视口容器：初始大封面 -> 点击平滑替换为高玩级 HTML5 播放器 -->
      <div class="relative rounded-2xl overflow-hidden bg-black border border-zinc-800 shadow-2xl">
        <!-- 初始大封面状态 -->
        <div
          v-if="!playerActive"
          class="relative aspect-video w-full flex items-center justify-center bg-zinc-950 cursor-pointer group"
          @click="startPlayback(true)"
        >
          <img
            v-if="video.has_cover && !coverErr"
            :src="coverUrl(video.id, coverBust)"
            :alt="video.title"
            @error="coverErr = true"
            class="w-full h-full object-contain opacity-90 group-hover:opacity-100 transition"
          />
          <div class="absolute inset-0 bg-gradient-to-t from-black/70 via-black/20 to-transparent flex flex-col items-center justify-center gap-4">
            <div class="w-16 h-16 rounded-full bg-indigo-600/90 group-hover:bg-indigo-500 group-hover:scale-105 text-white flex items-center justify-center shadow-xl transition">
              <Play class="w-8 h-8 ml-1" />
            </div>
            <div
              v-if="resumeAt"
              class="px-4 py-1.5 rounded-full bg-black/75 border border-zinc-700 text-xs text-zinc-200 flex items-center gap-2"
            >
              <span>上次观看到 {{ formatTime(video.watch_progress) }}，点击继续播放</span>
            </div>
          </div>
        </div>

        <!-- 激活后的高玩级播放器（全屏对象含工具栏，手机横屏也能调参） -->
        <div v-else ref="playerPanelRef" class="player-panel flex flex-col bg-black">
          <!-- 视频画布（支持缩放、拖拽平移、画面比例、色彩滤镜、长按加速） -->
          <div
            ref="viewportRef"
            :class="{ 'touch-none': playerSettings.swipeControls || locked || zoom > 1 }"
            class="player-surface relative w-full aspect-video overflow-hidden bg-black flex items-center justify-center select-none"
            @click="onVideoClick"
            @pointerdown="onSurfacePointerDown"
            @pointermove="onSurfacePointerMove"
            @pointerup="onSurfacePointerUp"
            @pointercancel="onSurfacePointerUp"
            @lostpointercapture="onSurfacePointerUp"
          >
            <video
              ref="videoRef"
              playsinline
              class="transition-transform duration-75 max-w-none"
              :class="aspectClass"
              :style="videoStyle"
              @loadedmetadata="onLoadedMetadata"
              @durationchange="onDurationChange"
              @timeupdate="onTimeUpdate"
              @ended="onVideoEnded"
              @play="isPlaying = true"
              @playing="onActualPlay"
              @pause="onPause"
            ></video>

            <div
              v-if="!locked && controlsVisible && !tempBoostActive"
              class="absolute inset-x-0 top-0 z-20 flex items-center gap-1 sm:gap-2 bg-linear-to-b from-black/85 to-transparent px-3 pt-1 pb-4 text-white pointer-events-none"
            >
              <span class="flex-1 truncate text-sm sm:text-base font-medium">{{ video.title }}</span>
              <span class="rounded bg-black/50 px-2 py-0.5 text-xs">{{ qualityLabel }}</span>
              <button type="button" aria-label="锁定播放控件" title="锁定播放控件"
                class="pointer-events-auto grid size-10 place-items-center rounded-full hover:bg-white/15"
                @pointerdown.stop @click.stop="lockPlayer(true)">
                <LockOpen class="size-5" />
              </button>
              <button
                type="button" title="播放调试信息" aria-label="播放调试信息" :aria-pressed="showStats"
                class="pointer-events-auto grid size-10 place-items-center rounded-full hover:bg-white/15"
                :class="{ 'text-cyan-300 bg-cyan-400/15': showStats }"
                @pointerdown.stop @click.stop="toggleStats"
              >
                <Activity class="size-5" />
              </button>
              <button
                type="button" title="视频详情" aria-label="视频详情" aria-haspopup="dialog"
                class="pointer-events-auto grid size-10 place-items-center rounded-full hover:bg-white/15"
                @pointerdown.stop @click.stop="openInfo"
              >
                <Info class="size-5" />
              </button>
            </div>
            <button v-if="locked && revealUnlock" type="button" aria-label="解锁播放控件"
              class="absolute right-4 z-30 grid size-12 place-items-center rounded-full bg-black/70 text-white"
              @pointerdown.stop @click.stop="lockPlayer(false)">
              <Lock class="size-5" />
            </button>
            <div v-if="swipeLabel" class="absolute top-12 z-30 rounded-lg bg-black/75 px-3 py-1.5 text-xs text-white pointer-events-none">
              {{ swipeLabel }}
            </div>
            <PlaybackStats
              v-if="!locked && showStats && videoRef"
              :media="videoRef" :quality="qualityLabel" :transfer="transfer" :file-size="video.file_size"
              :class="controlsVisible ? 'top-12' : 'top-2'"
            />

            <!-- 临时高倍速提示 -->
            <div
              v-if="tempBoostActive"
              class="absolute top-4 left-1/2 -translate-x-1/2 px-3 py-1 rounded-full bg-black/75 text-amber-400 text-xs font-semibold flex items-center gap-1.5 pointer-events-none"
            >
              <FastForward class="w-3.5 h-3.5" />
              {{ playerSettings.longPressSpeed }}x 快进中
            </div>

            <!-- 转码加载提示 -->
            <div
              v-if="sourceError || (buffering && playerSettings.showBuffering)"
              class="absolute inset-0 flex items-center justify-center bg-black/40 pointer-events-none"
            >
              <div class="px-4 py-2 rounded-lg bg-zinc-900/90 text-xs text-zinc-200">
                {{ sourceError || '正在准备视频流...' }}
              </div>
            </div>

            <button
              v-if="!locked && !swipeLabel && playerActive && !isPlaying && !buffering && !sourceError && playerSettings.showPauseIndicator"
              type="button"
              :aria-label="videoRef?.ended ? '重新播放' : '继续播放'"
              class="absolute z-10 grid size-14 sm:size-16 place-items-center rounded-full bg-black/55 text-white hover:bg-black/75"
              @pointerdown.stop @click.stop="resumeFromCenter"
            >
              <Play class="size-8 ml-1" fill="currentColor" />
            </button>
          </div>

          <VideoInfoDialog
            v-if="showInfo" :video="video" :quality="qualityLabel"
            :duration-text="duration > 0 ? formatTime(duration) : '—'" :size-text="formatSize(video.file_size)"
            @close="showInfo = false"
          />

          <!-- 进度条 + 高光热点刻度 + A-B 区间高亮（全屏时浮在底部，单击显隐） -->
          <div
            class="player-controls px-2 sm:px-4 pb-1 pt-1.5 bg-zinc-950/95 text-xs text-zinc-200"
            :inert="locked"
            :class="{ 'is-hidden': locked || (isFullscreen && !controlsVisible) }"
          >
            <div class="flex items-center gap-2 sm:gap-3 font-mono text-[11px] sm:text-xs text-zinc-300">
              <span>{{ formatBarTime(barTime, duration) }}</span>
              <div
                ref="progressRef"
                class="relative min-w-0 flex-1 h-6 flex items-center cursor-pointer group touch-none select-none"
                @pointerdown="startScrub"
                @pointermove="onProgressMove"
                @pointerup="finishScrub"
                @pointercancel="cancelScrub"
                @lostpointercapture="cancelScrub"
                @pointerleave="scrubPointer === null && (thumbPreview.visible = false)"
              >
                <div class="w-full h-1.5 bg-zinc-800 rounded-full overflow-hidden relative">
                  <!-- A-B 区间高亮 -->
                  <div
                    v-if="loopValid && duration > 0"
                    class="absolute top-0 bottom-0 bg-amber-400/40"
                    :style="{
                      left: `${(abLoop.a / duration) * 100}%`,
                      width: `${((abLoop.b - abLoop.a) / duration) * 100}%`,
                    }"
                  ></div>
                  <!-- 当前播放进度 -->
                  <div
                    class="h-full bg-indigo-500"
                    :style="{ width: duration > 0 ? `${(barTime / duration) * 100}%` : '0%' }"
                  ></div>
                </div>
  
                <!-- 进度条高光热点刻度点 -->
                <button
                  v-for="hs in video.hotspots"
                  :key="hs.id"
                  type="button"
                  @pointerdown.stop
                  @click.stop="seekTo(hs.timestamp_sec)"
                  :title="`${formatHms(hs.timestamp_sec)} ${hs.label || '热点'}`"
                  class="absolute top-1/2 -translate-y-1/2 -translate-x-1/2 w-2.5 h-2.5 rounded-full bg-amber-400 ring-2 ring-zinc-950 hover:scale-125 transition z-10"
                  :style="{ left: duration > 0 ? `${(hs.timestamp_sec / duration) * 100}%` : '0%' }"
                ></button>
  
                <!-- 按服务端采样间隔裁切进度条缩略图 -->
                <div
                  v-if="thumbInfo && thumbPreview.visible"
                  class="absolute bottom-full mb-2 pointer-events-none z-30 -translate-x-1/2"
                  :style="{ left: `${thumbPreview.x}px` }"
                >
                  <div
                    class="w-[162px] h-[92px] bg-no-repeat rounded-md border border-zinc-600 bg-black shadow-xl"
                    :style="{
                      backgroundImage: `url(${thumbUrl})`,
                      backgroundSize: `${thumbInfo.cols * thumbInfo.thumb_width}px ${thumbInfo.rows * thumbInfo.thumb_height}px`,
                      backgroundPosition: `-${thumbCell.col * thumbInfo.thumb_width}px -${thumbCell.row * thumbInfo.thumb_height}px`,
                    }"
                  ></div>
                  <div class="mt-1 text-center text-[11px] font-mono text-zinc-200 bg-black/80 rounded px-1">
                    {{ formatTime(thumbPreview.time) }}
                  </div>
                </div>
              </div>
              <span>{{ formatTime(duration) }}</span>
            </div>

            <div class="playback-actions" :class="{ 'has-options': showOptions }">
              <div class="transport">
                <button class="minute" @click="stepSeek(-60)" title="后退 1 分钟 (Shift+←)">−1m</button>
                <button class="ten" @click="stepSeek(-10)" aria-label="后退十秒" title="后退 10 秒 (←)">
                  <RotateCcw /><span>10</span>
                </button>
                <button class="play-main" :aria-label="isPlaying ? '暂停' : '播放'" @click="togglePlay">
                  <Pause v-if="isPlaying" fill="currentColor" />
                  <Play v-else class="ml-0.5" fill="currentColor" />
                </button>
                <button class="ten" @click="stepSeek(10)" aria-label="快进十秒" title="快进 10 秒 (→)">
                  <RotateCw /><span>10</span>
                </button>
                <button class="minute" @click="stepSeek(60)" title="快进 1 分钟 (Shift+→)">+1m</button>
              </div>
              <button @click="promptAddHotspot" class="mark" title="添加精彩点 (M)" aria-label="打点">
                <BookmarkPlus class="size-5" /><span>打点</span>
              </button>
              <div class="playback-selects">
                <!-- 清晰度切换 -->
                <select
                  :value="quality"
                  @change="switchQuality"
                  class="px-2 py-1 rounded bg-zinc-900 border border-zinc-800 text-zinc-200"
                  title="清晰度与转码流"
                >
                  <option value="direct">原画</option>
                  <option v-if="video.needs_remux" value="remux">重封装</option>
                  <option value="2160p">4K</option>
                  <option value="1080p">1080P</option>
                  <option value="720p">720P</option>
                  <option value="480p">480P</option>
                </select>

                <!-- 倍速选择 -->
                <select
                  v-model.number="playbackRate"
                  aria-label="播放倍速"
                  @change="applyPlaybackRate"
                  class="px-2 py-1 rounded bg-zinc-900 border border-zinc-800 text-zinc-200"
                >
                  <option v-for="r in [0.5, 0.75, 1.0, 1.25, 1.5, 2.0, 3.0]" :key="r" :value="r">
                    {{ r }}x
                  </option>
                </select>

              </div>
              <div class="loop-editor" role="group" aria-label="区间循环">
                <div class="loop-point" v-for="point in ['a', 'b']" :key="point">
                  <label>
                    <span>{{ point.toUpperCase() }}</span>
                    <input
                      v-model="abText[point]" placeholder="00:00:00" type="text" inputmode="numeric"
                      maxlength="10" :aria-label="point.toUpperCase() + ' 点时间'"
                      title="可输入时:分:秒，也可直接输入数字"
                      @focus="editingTime = true; scheduleHideControls(); $event.target.select()"
                      @input="$event.target.setCustomValidity('')"
                      @change="onAbTimeChange(point, $event)"
                      @keydown.enter="$event.target.blur()"
                      @blur="editingTime = false; scheduleHideControls()"
                    />
                  </label>
                  <button @click="setAbPoint(point)" :title="'取当前播放时间为 ' + point.toUpperCase()">
                    <Clipboard class="size-4" />
                  </button>
                </div>
                <button
                  class="loop-toggle" :aria-pressed="abLoop.enabled" :disabled="!loopValid"
                  aria-label="A-B 循环"
                  :title="!loopValid ? '请设置 A、B 时间，且 B 要晚于 A' : abLoop.enabled ? '退出区间循环' : '从 A 开始循环播放'"
                  @click="toggleAbLoop"
                >
                  <span class="loop-dot" aria-hidden="true"></span>循环
                </button>
              </div>
              <button @click="toggleOptions()" aria-label="更多播放选项" title="更多播放选项" :aria-expanded="showOptions">
                <Ellipsis class="size-5" />
              </button>
              <button :aria-label="isFullscreen ? '退出全屏' : '全屏播放'" @click="toggleFullscreen">
                <Minimize v-if="isFullscreen" class="size-5" />
                <Maximize v-else class="size-5" />
              </button>
              <div v-if="showOptions" class="secondary-actions">
                <button class="small-minute" @click="stepSeek(-60)">−1 分钟</button>
                <button class="small-minute" @click="stepSeek(60)">+1 分钟</button>
                <!-- 画面比例 -->
                <select
                  v-model="aspectMode"
                  @change="playerSettings.rememberParameters && (playerSettings.lastAspect = $event.target.value)"
                  aria-label="画面比例"
                  class="px-2 py-1 rounded bg-zinc-900 border border-zinc-800 text-zinc-200"
                >
                  <option value="contain">适应</option>
                  <option value="cover">铺满</option>
                  <option value="16:9">16:9</option>
                  <option value="4:3">4:3</option>
                  <option value="21:9">21:9</option>
                </select>

                <button
                  @click="captureFrameAsCover"
                  class="inline-flex items-center gap-1 px-2.5 py-1 rounded bg-zinc-900 border border-zinc-800 hover:bg-zinc-800"
                  title="截取当前画面存入 /config/covers 作为新封面"
                >
                  <Camera class="w-3.5 h-3.5" />
                  设为封面
                </button>

                <button
                  @click="showToolsPanel = !showToolsPanel"
                  :class="showToolsPanel ? 'bg-indigo-600 text-white' : 'bg-zinc-900 text-zinc-300'"
                  class="inline-flex items-center gap-1 px-2.5 py-1 rounded border border-zinc-800"
                >
                  <Sliders class="w-3.5 h-3.5" />
                  调色/缩放
                </button>

              </div>
            </div>
            <!-- 画面色彩滤镜 & 缩放平移面板 -->
            <div
              v-if="showOptions && showToolsPanel"
              class="border-t border-zinc-800 pt-3 pb-2 grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-6 gap-3 text-xs"
            >
              <label class="space-y-1">
                <div class="flex justify-between text-zinc-400"><span>亮度</span><span>{{ filters.brightness }}%</span></div>
                <input type="range" min="50" max="150" v-model.number="filters.brightness" class="w-full min-w-0 accent-indigo-500" />
              </label>
              <label class="space-y-1">
                <div class="flex justify-between text-zinc-400"><span>对比度</span><span>{{ filters.contrast }}%</span></div>
                <input type="range" min="50" max="150" v-model.number="filters.contrast" class="w-full min-w-0 accent-indigo-500" />
              </label>
              <label class="space-y-1">
                <div class="flex justify-between text-zinc-400"><span>饱和度</span><span>{{ filters.saturate }}%</span></div>
                <input type="range" min="0" max="200" v-model.number="filters.saturate" class="w-full min-w-0 accent-indigo-500" />
              </label>
              <label class="space-y-1">
                <div class="flex justify-between text-zinc-400"><span>色相</span><span>{{ filters.hue }}°</span></div>
                <input type="range" min="-180" max="180" v-model.number="filters.hue" class="w-full min-w-0 accent-indigo-500" />
              </label>
              <label class="space-y-1">
                <div class="flex justify-between text-zinc-400"><span>缩放 (可拖拽)</span><span>{{ zoom.toFixed(1) }}x</span></div>
                <input type="range" min="1" max="3" step="0.1" v-model.number="zoom" @input="onZoomChange" class="w-full min-w-0 accent-indigo-500" />
              </label>
              <div class="flex items-end">
                <button @click="resetVisuals" class="w-full py-1.5 rounded bg-zinc-800 hover:bg-zinc-700 text-zinc-200">
                  一键重置
                </button>
              </div>
            </div>
          </div>
        </div>
      </div>

      <!-- 精彩时间点（高光热点） -->
      <section class="bg-zinc-900/60 border border-zinc-800 rounded-2xl p-4 space-y-3">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <h2 class="text-sm font-semibold flex items-center gap-2">
            <Sparkles class="w-4 h-4 text-amber-400" />
            精彩时间点 ({{ video.hotspots?.length || 0 }})
          </h2>
        </div>

        <div v-if="video.hotspots?.length > 0" class="flex flex-wrap gap-2">
          <div
            v-for="hs in video.hotspots"
            :key="hs.id"
            class="inline-flex items-center gap-1.5 pl-3 pr-2 py-1 rounded-full bg-zinc-800 hover:bg-zinc-700 border border-zinc-700 text-xs transition"
          >
            <button @click="jumpToHotspot(hs.timestamp_sec)" class="flex items-center gap-1.5 text-zinc-100">
              <span class="font-mono text-amber-400">{{ formatHms(hs.timestamp_sec) }}</span>
              <span v-if="hs.label">{{ hs.label }}</span>
            </button>
            <button @click="removeHotspot(hs.id)" class="text-zinc-500 hover:text-rose-400 ml-1">
              <X class="w-3.5 h-3.5" />
            </button>
          </div>
        </div>
        <p v-else class="text-xs text-zinc-500">
          播放时点击「打点」或按键盘 <kbd class="px-1.5 py-0.5 rounded bg-zinc-800 text-zinc-300">M</kbd> 键即可记录高光时刻
        </p>
      </section>

      <!-- 视频元数据与详情页标签管理 -->
      <section class="bg-zinc-900/60 border border-zinc-800 rounded-2xl p-4 space-y-4">
        <div class="flex flex-wrap items-center justify-between gap-2 text-xs text-zinc-400">
          <div class="flex flex-wrap gap-4">
            <span>分辨率: {{ video.width || '?' }}×{{ video.height || '?' }}</span>
            <span>编码: {{ video.video_codec || '-' }} / {{ video.audio_codec || '-' }}</span>
            <span>大小: {{ formatSize(video.file_size) }}</span>
          </div>
        </div>

        <ReleaseDateEditor
          :id="video.id"
          :value="video.release_date || null"
          :source="video.release_date_source || 'unverified'"
          :locked="Boolean(video.release_date_locked)"
          @updated="onReleaseDateUpdated"
        />

        <div class="space-y-2">
          <div class="text-xs font-medium text-zinc-400">已绑定标签：</div>
          <div class="flex flex-wrap gap-2">
            <span
              v-for="tag in video.tags"
              :key="tag.id"
              class="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-medium text-white"
              :style="{ backgroundColor: tag.color }"
            >
              {{ tag.name }}
              <button @click="detachTag(tag.id)" class="hover:text-black/70">
                <X class="w-3.5 h-3.5" />
              </button>
            </span>
            <span v-if="!video.tags?.length" class="text-xs text-zinc-500 italic">暂无标签</span>
          </div>
        </div>

        <div class="space-y-2 pt-2 border-t border-zinc-800/80">
          <div class="text-xs font-medium text-zinc-400">快捷添加全局标签：</div>
          <div class="flex flex-wrap gap-1.5">
            <button
              v-for="tag in availableTags"
              :key="tag.id"
              @click="attachTag(tag.id)"
              class="inline-flex items-center gap-1 px-2.5 py-1 rounded-full bg-zinc-950 border border-zinc-800 hover:border-zinc-600 text-xs text-zinc-300 transition"
            >
              <span class="w-2 h-2 rounded-full" :style="{ backgroundColor: tag.color }"></span>
              + {{ tag.name }}
            </button>
          </div>
        </div>
      </section>
    </main>
  </div>
</template>

<script setup>
import { computed, nextTick, shallowRef, onBeforeUnmount, onMounted, reactive, readonly, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  Activity,
  Lock,
  LockOpen,
  ArrowLeft,
  Info,
  BookmarkPlus,
  Camera,
  Clipboard,
  Ellipsis,
  FastForward,
  Minimize,
  RotateCcw,
  RotateCw,
  Maximize,
  Pause,
  Play,
  Sliders,
  Sparkles,
  X,
} from 'lucide-vue-next'
import { api, coverUrl, getToken, hlsUrl, loadHls, newViewerLease, streamUrl, thumbSpriteUrl } from '../api/client'
import { playbackQuality, qualityChoices } from '../settings/quality'
import { formatTime, formatHms } from '../mediaFormat'
import { playbackOptions, resumePosition, swipeTarget } from '../settings/playbackOptions'
import { playerSettings } from '../settings/player'
import VideoInfoDialog from '../components/VideoInfoDialog.vue'
import PlaybackStats from '../components/PlaybackStats.vue'
import { observeSegment } from '../components/playbackTraffic'
import ReleaseDateEditor from '../components/ReleaseDateEditor.vue'
import { stopAllPreviews } from '../components/VideoCard.vue'

const route = useRoute()
const router = useRouter()
const lastValidId = ref(null)
const videoId = readonly(lastValidId)

function isValidVideoId(id) {
  return Number.isInteger(id) && id > 0
}

// 组件复用时同步记录新 ID，离开播放页时保留最近一次有效 ID。
watch(() => route.params.id, (param) => {
  const id = Number(param)
  if (isValidVideoId(id)) lastValidId.value = id
}, { immediate: true, flush: 'sync' })

const video = ref(null)
const allTags = ref([])
const coverErr = ref(false)
const coverBust = ref(Date.now())

const playerActive = ref(false)
const playerPanelRef = ref(null)
const isFullscreen = ref(false)
const locked = ref(false)
const revealUnlock = ref(false)
const swipeLabel = ref('')
let unlockTimer
function revealLock() {
  clearTimeout(unlockTimer)
  revealUnlock.value = true
  unlockTimer = setTimeout(() => { revealUnlock.value = false }, 3000)
}
function lockPlayer(value) {
  cancelVideoTap()
  clearTimeout(unlockTimer)
  clearTimeout(boostTimer)
  deactivateTempBoost()
  locked.value = value
  controlsVisible.value = !value
  showOptions.value = false
  if (value) revealLock()
  scheduleHideControls()
}
const controlsVisible = ref(true)
const showInfo = ref(false)
const showStats = ref(playerSettings.showPlaybackStats)
const videoRef = ref(null)
const viewportRef = ref(null)
const progressRef = ref(null)
const thumbInfo = ref(null)
const thumbUrl = ref('')
const thumbPreview = reactive({ visible: false, time: 0, x: 0 })
const thumbCell = computed(() => {
  const info = thumbInfo.value
  if (!info) return { col: 0, row: 0 }
  const index = Math.min(
    Math.max(0, info.count - 1),
    Math.max(0, Math.floor(thumbPreview.time / info.interval))
  )
  return { col: index % info.cols, row: Math.floor(index / info.cols) }
})
const isPlaying = ref(false)
const buffering = ref(false)
const sourceError = ref('')
// HLS sessions start at an offset, so the element clock is relative to that offset:
// elTime is what the <video> reports, currentTime is the position in the full movie.
const elTime = ref(0)
const sessionStart = ref(0)
const sessionReady = ref(0)
const duration = ref(0)
const currentTime = computed(() =>
  quality.value === 'direct' ? elTime.value : sessionStart.value + elTime.value
)
const scrubPointer = ref(null)
const pendingSeek = ref(null)
const barTime = computed(() => scrubPointer.value !== null || (swipeLabel.value && thumbPreview.visible)
  ? thumbPreview.time : (pendingSeek.value ?? currentTime.value))
const isTranscoded = computed(() => quality.value !== 'direct')

const quality = ref('direct')
const qualityLabel = computed(() => quality.value === 'remux' ? '兼容重封装' : qualityChoices[quality.value])
const playbackRate = ref(Number(playerSettings.defaultSpeed || 1.0))
const aspectMode = ref('contain')
const showToolsPanel = ref(false)
const showOptions = ref(false)
const transfer = shallowRef({ mode: 'pending', bytes: 0 })

const filters = reactive({ brightness: 100, contrast: 100, saturate: 100, hue: 0 })
const zoom = ref(1.0)
const pan = reactive({ x: 0, y: 0 })
let gesture = null

const abLoop = reactive({ a: null, b: null, enabled: false })
const abText = reactive({ a: '', b: '' })
const editingTime = ref(false)
const loopValid = computed(() => abLoop.a !== null && abLoop.b !== null && abLoop.b > abLoop.a)

const tempBoostActive = ref(false)
let boostTimer = null
let savedRateBeforeBoost = 1.0
let suppressNextVideoClick = false

let hlsInstance = null
let restartTimer = null
let activeHlsSession = null
let previewCleanup = null
let sourceGeneration = 0
let pendingResumeTime = 0
let lastProgressSync = 0
let hasPlayed = false
let lastSaved = -1
let pendingWrite = Promise.resolve()

function savePosition(id = videoId.value) {
  const el = videoRef.value
  if (!hasPlayed || !isValidVideoId(id) || !el || el.readyState < 1) return
  const t = sessionStart.value + el.currentTime
  if (!(t > 0) || t === lastSaved || pendingSeek.value !== null) return
  lastSaved = t
  pendingWrite = pendingWrite.then(() => {
    // If a slow upload left newer progress waiting, only send the latest position.
    if (videoId.value === id && lastSaved !== t) return
    return api.updateProgress(id, t)
  }).catch(() => {
    if (id === videoId.value && lastSaved === t) lastSaved = -1
  })
}
function onActualPlay() {
  if (document.hidden && !playerSettings.backgroundPlayback) {
    videoRef.value?.pause()
    return
  }
  hasPlayed = true
  if (playerSettings.backgroundPlayback && 'mediaSession' in navigator) {
    if ('MediaMetadata' in window) navigator.mediaSession.metadata = new MediaMetadata({ title: video.value.title })
    navigator.mediaSession.setActionHandler('play', resumeFromCenter)
    navigator.mediaSession.setActionHandler('pause', () => videoRef.value?.pause())
  }
}
function onPause() {
  isPlaying.value = false
  savePosition()
}
function onVisibility() {
  if (!document.hidden) return
  clearTimeout(boostTimer)
  deactivateTempBoost()
  if (!playerSettings.backgroundPlayback) videoRef.value?.pause()
  savePosition()
}
function releaseSession() {
  if (!playerSettings.backgroundPlayback || !('mediaSession' in navigator)) return
  navigator.mediaSession.metadata = null
  navigator.mediaSession.setActionHandler('play', null)
  navigator.mediaSession.setActionHandler('pause', null)
}

const availableTags = computed(() => {
  const boundIds = new Set((video.value?.tags || []).map((t) => t.id))
  return allTags.value.filter((t) => !boundIds.has(t.id))
})

// 系列上下文：从系列页进入时返回系列页，否则回海报墙。
const seriesInfo = ref(null)

const backTarget = computed(() => {
  if (route.query.from !== 'series' || !route.query.sid) return '/'
  const query = {}
  for (const key of ['tag_ids', 'match_mode', 'untagged', 'sort', 'direction', 'seed']) {
    if (route.query[key] !== undefined) query[key] = route.query[key]
  }
  return { path: `/series/${route.query.sid}`, query }
})

const seriesEpisodeLabel = computed(() => {
  const info = seriesInfo.value
  if (!info) return ''
  const ep = info.episodes[info.index]
  if (!ep) return ''
  if (ep.episode_number != null) return `第 ${ep.episode_number} 集`
  return '特别篇'
})

const prevEpisode = computed(() => {
  const info = seriesInfo.value
  if (!info || info.index <= 0) return null
  return info.episodes[info.index - 1] || null
})

const nextEpisode = computed(() => {
  const info = seriesInfo.value
  if (!info || info.index < 0) return null
  return info.episodes[info.index + 1] || null
})

async function loadSeriesInfo(v) {
  seriesInfo.value = null
  if (!v?.series_id) return
  try {
    const data = await api.getSeries(v.series_id)
    if (videoId.value !== v.id) return
    const episodes = data.episodes || []
    const index = episodes.findIndex((e) => e.id === v.id)
    if (index < 0) return
    seriesInfo.value = { ...data, episodes, index }
  } catch {
    // 系列被删除或无权访问时，详情页仍可正常播放。
    seriesInfo.value = null
  }
}

function openEpisode(videoId, autoplay = false) {
  if (!videoId) return
  router.push({
    path: `/video/${videoId}`,
    query: {
      from: 'series', sid: String(seriesInfo.value?.id ?? ''),
      ...(autoplay ? { autoplay: '1' } : {}),
    },
  })
}

// 上/下一集在同一路由内切换，需要手动换片并清掉上一条播放状态。
watch(videoId, async (id, oldId) => {
  if (!isValidVideoId(id) || id === oldId) return
  sourceGeneration++
  clearTimeout(restartTimer)
  pendingSeek.value = null
  scrubPointer.value = null
  showInfo.value = false
  showOptions.value = false
  showStats.value = playerSettings.showPlaybackStats
  controlsVisible.value = true
  cancelVideoTap()
  clearTimeout(hideControlsTimer)
  // 换集前把上一集已看位置写回，避免最后几秒丢失。
  savePosition(oldId)
  hasPlayed = false
  lastSaved = -1
  lastProgressSync = 0
  releaseSession()
  lockPlayer(false)
  gesture = null
  swipeLabel.value = ''
  if (videoRef.value) {
    try {
      videoRef.value.pause()
    } catch {
      // ignore
    }
  }
  destroyHls()
  stopActiveHlsSession()
  playerActive.value = false
  isPlaying.value = false
  elTime.value = 0
  sessionStart.value = 0
  sessionReady.value = 0
  duration.value = 0
  abText.a = abText.b = ''
  editingTime.value = false
  abLoop.a = null
  abLoop.b = null
  abLoop.enabled = false
  coverErr.value = false
  try {
    await loadData()
  } catch (err) {
    console.error(err)
  }
})

const aspectClass = computed(() => {
  if (aspectMode.value === 'cover') return 'w-full h-full object-cover'
  if (aspectMode.value === '16:9') return 'w-full aspect-video object-fill'
  if (aspectMode.value === '4:3') return 'h-full aspect-[4/3] object-fill'
  if (aspectMode.value === '21:9') return 'w-full aspect-[21/9] object-fill'
  return 'w-full h-full object-contain'
})

const videoStyle = computed(() => ({
  filter: `brightness(${filters.brightness}%) contrast(${filters.contrast}%) saturate(${filters.saturate}%) hue-rotate(${filters.hue}deg)`,
  transform: `translate(${pan.x}px, ${pan.y}px) scale(${zoom.value})`,
}))

async function loadData() {
  const id = videoId.value
  const [v, t] = await Promise.all([api.getVideo(id), api.listTags()])
  if (id !== videoId.value) return
  video.value = v
  allTags.value = t.items || []
  duration.value = v.duration || 0
  const options = playbackOptions(playerSettings)
  quality.value = playbackQuality(v, options.quality)
  playbackRate.value = options.speed
  aspectMode.value = options.aspect
  await loadSeriesInfo(v)
  if (videoId.value !== v.id) return
  if (route.query.resume === '1') await startPlayback(true)
  else if (route.query.autoplay === '1') await startPlayback()
}

watch([videoId, playerActive, () => playerSettings.showThumbnails], ([id, active, enabled], _, onCleanup) => {
  thumbInfo.value = null
  thumbUrl.value = ''
  thumbPreview.visible = false
  if (!active || !enabled || !isValidVideoId(id)) return
  let cancelled = false
  let timer
  onCleanup(() => {
    cancelled = true
    clearTimeout(timer)
  })
  async function load(attempt) {
    try {
      const info = await api.getThumbInfo(id, attempt === 0)
      if (cancelled || !(info.interval > 0 && info.cols > 0 && info.count > 0)) return
      const sprite = new Image()
      sprite.src = thumbSpriteUrl(id)
      await sprite.decode()
      if (cancelled) return
      if (sprite.naturalWidth !== info.cols * info.thumb_width ||
          sprite.naturalHeight !== info.rows * info.thumb_height) throw new Error('Sprite size mismatch')
      thumbUrl.value = sprite.src
      thumbInfo.value = info
    } catch (error) {
      if (cancelled || (error.status !== 404 && attempt >= 3)) return
      timer = setTimeout(() => load(attempt + 1), [5000, 15000, 30000][attempt] ?? 60000)
    }
  }
  load(0)
})

function startScrub(event) {
  if (event.button !== 0 || !event.isPrimary || !duration.value || scrubPointer.value !== null) return
  event.currentTarget.setPointerCapture(event.pointerId)
  scrubPointer.value = event.pointerId
  clearTimeout(hideControlsTimer)
  onProgressMove(event)
}

function onProgressMove(event) {
  const bar = progressRef.value
  if (!bar || duration.value <= 0 || !event.isPrimary) return
  if (scrubPointer.value !== null && scrubPointer.value !== event.pointerId) return
  if (scrubPointer.value === null && event.pointerType === 'touch') return
  const rect = bar.getBoundingClientRect()
  if (!rect.width) return
  const ratio = Math.min(1, Math.max(0, (event.clientX - rect.left) / rect.width))
  const half = 81
  thumbPreview.time = ratio * duration.value
  thumbPreview.x = Math.min(Math.max(ratio * rect.width, half), Math.max(half, rect.width - half))
  thumbPreview.visible = true
}

function finishScrub(event) {
  if (scrubPointer.value !== event.pointerId) return
  onProgressMove(event)
  seekTo(thumbPreview.time)
  cancelScrub(event)
}

function cancelScrub(event) {
  if (scrubPointer.value !== event.pointerId) return
  scrubPointer.value = null
  thumbPreview.visible = false
  scheduleHideControls()
}

function stopActiveHlsSession() {
  if (!activeHlsSession) return
  const session = activeHlsSession
  activeHlsSession = null
  // 会话建立时的影片 ID 才是 DELETE 的目标；同路由换集后 videoId 已变。
  const id = session.videoId ?? videoId.value
  // 没有有效 ID 时只清理本地会话记录。
  if (!isValidVideoId(id)) return
  return session.opening.then(() => api.stopHls(id, session.quality, session.start, session.lease)).catch(() => {})
}

function destroyHls() {
  if (hlsInstance) {
    hlsInstance.destroy()
    hlsInstance = null
  } else if (activeHlsSession && videoRef.value?.hasAttribute('src')) {
    videoRef.value.pause()
    videoRef.value.removeAttribute('src')
    videoRef.value.load()
  }
}

async function loadVideoSource(seekTime = 0, play = true) {
  hasPlayed = false
  const generation = ++sourceGeneration
  const sessionTraffic = { mode: quality.value === 'direct' ? 'direct' : 'pending', bytes: 0 }
  transfer.value = sessionTraffic
  sourceError.value = ''
  await nextTick()
  const el = videoRef.value
  if (!el || sourceGeneration !== generation) return
  if (quality.value !== 'direct' && previewCleanup) {
    await previewCleanup
    if (videoRef.value !== el || sourceGeneration !== generation) return
  }
  destroyHls()
  buffering.value = true
  const knownDuration = duration.value || 0
  let startAt = Math.max(0, Number(seekTime) || 0)
  if (knownDuration > 0) startAt = Math.min(startAt, Math.max(0, knownDuration - 0.01))
  const keepSession =
    activeHlsSession &&
    activeHlsSession.quality === quality.value &&
    activeHlsSession.start === Math.floor(startAt)
  if (!keepSession) await stopActiveHlsSession()
  if (videoRef.value !== el || sourceGeneration !== generation) return

  if (quality.value === 'direct') {
    sessionStart.value = 0
    sessionReady.value = 0
    pendingResumeTime = startAt
    el.src = streamUrl(videoId.value)
    el.playbackRate = playbackRate.value
    if (play) el.play().catch(() => {})
    return
  }

  // Transcode session: FFmpeg starts at `startAt`, the playlist clock restarts at 0.
  elTime.value = 0
  sessionStart.value = Math.floor(startAt)
  sessionReady.value = 0
  pendingResumeTime = startAt - sessionStart.value
  const Hls = await loadHls().catch(() => null)
  if (videoRef.value !== el || sourceGeneration !== generation) return
  if (!activeHlsSession) {
    const lease = newViewerLease()
    const url = hlsUrl(videoId.value, quality.value, sessionStart.value, lease)
    const opening = fetch(url).then(async response => {
      if (response.ok) return ''
      const error = await response.json().catch(() => ({}))
      return error.detail || `播放请求失败 (HTTP ${response.status})`
    }).catch(() => '连接媒体服务器失败')
    activeHlsSession = { videoId: videoId.value, quality: quality.value, start: sessionStart.value, lease, url, opening }
  }
  const session = activeHlsSession
  const error = await session.opening
  if (videoRef.value !== el || sourceGeneration !== generation || session !== activeHlsSession) return
  if (error) {
    stopActiveHlsSession()
    sourceError.value = error
    buffering.value = false
    return
  }
  const src = session.url
  if (Hls?.isSupported()) {
    sessionTraffic.mode = 'hls'
    hlsInstance = new Hls({
      startPosition: pendingResumeTime,
      // Same-origin XHR can carry the bearer token, so the JWT never has to sit in the URL.
      xhrSetup: (xhr, url) => {
        const token = getToken()
        if (token) xhr.setRequestHeader('Authorization', `Bearer ${token}`)
        if (/\.ts(?:[?#]|$)/i.test(url)) observeSegment(xhr, sessionTraffic)
      },
    })
    hlsInstance.loadSource(src)
    hlsInstance.attachMedia(el)
    hlsInstance.on(Hls.Events.MANIFEST_PARSED, () => {
      el.playbackRate = playbackRate.value
      if (play) el.play().catch(() => {})
    })
  } else if (el.canPlayType('application/vnd.apple.mpegurl')) {
    el.src = src
    if (play) el.play().catch(() => {})
  } else {
    stopActiveHlsSession()
    sourceError.value = '无法加载 HLS 播放器，请重试或切换原画'
    buffering.value = false
  }
}

const resumeAt = computed(() => resumePosition(
  Number(video.value?.watch_progress || 0),
  Number(video.value?.duration || 0),
  playerSettings.rememberPosition || route.query.resume === '1'
))

async function startPlayback(resume = false) {
  playerActive.value = true
  await loadVideoSource(resume ? resumeAt.value : 0)
}

function onDurationChange() {
  const el = videoRef.value
  if (!el || !isTranscoded.value) return
  if (el.duration && isFinite(el.duration)) sessionReady.value = el.duration
}

function onLoadedMetadata() {
  const el = videoRef.value
  if (!el) return
  buffering.value = false
  if (isTranscoded.value) {
    // Never trust <video>.duration for HLS: it only covers the segments produced so far.
    sessionReady.value = el.duration && isFinite(el.duration) ? el.duration : 0
    if (!duration.value && sessionReady.value > 0) {
      duration.value = sessionStart.value + sessionReady.value
    }
  } else if (el.duration && isFinite(el.duration)) {
    duration.value = el.duration
  }
  if (!hlsInstance && pendingResumeTime > 0) {
    el.currentTime = pendingResumeTime
    pendingResumeTime = 0
  }
  el.playbackRate = playbackRate.value
}

function onTimeUpdate() {
  const el = videoRef.value
  if (!el) return
  buffering.value = false
  elTime.value = el.currentTime
  if (isTranscoded.value && el.duration && isFinite(el.duration)) {
    sessionReady.value = el.duration
  }
  const t = currentTime.value

  // A-B 区间循环检查
  if (abLoop.enabled && abLoop.a !== null && abLoop.b !== null && abLoop.b > abLoop.a) {
    if (t >= abLoop.b) {
      seekTo(abLoop.a)
    }
  }

  // 每 5 秒同步一次观看进度
  const now = Date.now()
  if (!el.paused && !el.seeking && hasPlayed && now - lastProgressSync > 5000 && t > 0) {
    lastProgressSync = now
    savePosition()
  }
}

function onVideoEnded() {
  savePosition()
  if (abLoop.enabled && loopValid.value) return playFromA()
  if (playerSettings.autoPlayNext && nextEpisode.value) {
    openEpisode(nextEpisode.value.id, true)
  }
}

let lastTapAt = 0
let singleTapTimer = null
let hideControlsTimer = null

// 单击 = 显示/隐藏操作按钮；双击 = 播放/暂停。触摸和鼠标走同一套判定。
function onVideoClick() {
  if (locked.value) return revealLock()
  if (suppressNextVideoClick) {
    suppressNextVideoClick = false
    return
  }
  const now = Date.now()
  if (now - lastTapAt < 300) {
    clearTimeout(singleTapTimer)
    singleTapTimer = null
    lastTapAt = 0
    togglePlay()
    return
  }
  lastTapAt = now
  clearTimeout(singleTapTimer)
  singleTapTimer = setTimeout(() => {
    lastTapAt = 0
    toggleControls()
  }, 300)
}

function cancelVideoTap() {
  clearTimeout(singleTapTimer)
  lastTapAt = 0
}

function resumeFromCenter() {
  cancelVideoTap()
  const el = videoRef.value
  if (!el) return
  if (el.ended) seekTo(0, true)
  if (el.paused && pendingSeek.value === null) el.play().catch(() => {})
}

function toggleStats() {
  cancelVideoTap()
  showStats.value = !showStats.value
  scheduleHideControls()
}

function openInfo() {
  cancelVideoTap()
  showInfo.value = true
}

watch([isPlaying, showInfo], () => scheduleHideControls())

function toggleOptions() {
  showOptions.value = !showOptions.value
  scheduleHideControls()
}

function toggleControls() {
  showOptions.value = false
  controlsVisible.value = !controlsVisible.value
  scheduleHideControls()
}

// 普通模式保留底部工具栏，避免页面跳动。全屏模式上下栏同步收起。
function scheduleHideControls() {
  clearTimeout(hideControlsTimer)
  if (!isPlaying.value || showOptions.value || editingTime.value || showInfo.value || !controlsVisible.value || scrubPointer.value !== null) return
  hideControlsTimer = setTimeout(() => {
    controlsVisible.value = false
  }, Math.max(3, Number(playerSettings.controlsHideSeconds) || 6) * 1000)
}

function togglePlay() {
  const el = videoRef.value
  if (!el) return
  if (el.paused) resumeFromCenter()
  else el.pause()
}

function seekTo(sec, playAfterRestart = !videoRef.value?.paused) {
  const el = videoRef.value
  if (!el) return
  clearTimeout(restartTimer)
  pendingSeek.value = null
  const requested = Number(sec) || 0
  const target = Math.max(0, Math.min(requested, duration.value || requested))
  if (!isTranscoded.value) {
    el.currentTime = target
    elTime.value = el.currentTime
    return
  }
  // Within the produced part of the current session, seek locally; otherwise
  // reopen the transcode at the requested position.
  const producedEnd = sessionStart.value + (sessionReady.value || el.duration || 0)
  if (target >= sessionStart.value - 0.5 && target <= producedEnd - 1.0) {
    el.currentTime = Math.max(0, target - sessionStart.value)
    elTime.value = el.currentTime
  } else {
    restartTranscode(target, playAfterRestart)
  }
}

function restartTranscode(target, play) {
  pendingSeek.value = target
  buffering.value = true
  restartTimer = setTimeout(async () => {
    const loading = loadVideoSource(target, play)
    const generation = sourceGeneration
    try {
      await loading
    } finally {
      if (sourceGeneration === generation) pendingSeek.value = null
    }
  }, 200)
}

function stepSeek(delta) {
  seekTo(currentTime.value + delta)
}

function switchQuality(event) {
  const requested = event.target.value
  if (playerSettings.rememberParameters) playerSettings.lastQuality = requested === 'remux' ? 'direct' : requested
  const next = requested === 'direct' || requested === 'remux'
    ? requested : playbackQuality(video.value, requested)
  event.target.value = next
  if (next === quality.value) return
  clearTimeout(restartTimer)
  pendingSeek.value = null
  const t = currentTime.value
  savePosition()
  quality.value = next
  loadVideoSource(t, !videoRef.value?.paused)
}

function applyPlaybackRate() {
  if (playerSettings.rememberParameters) playerSettings.lastSpeed = playbackRate.value
  if (videoRef.value) {
    videoRef.value.playbackRate = playbackRate.value
  }
}

function setAbValue(which, value) {
  const time = value === null ? null : Math.min(value, duration.value || value)
  abLoop[which] = time
  abText[which] = time === null ? '' : formatHms(time)
  if (!loopValid.value) abLoop.enabled = false
  scheduleHideControls()
}

function onAbTimeChange(which, event) {
  const input = event.target
  const text = input.value.trim()
  if (!text) return setAbValue(which, null)
  // A numeric mobile keypad can enter 013045 for 01:30:45.
  const digits = text.replaceAll('：', ':')
  const fields = digits.includes(':') ? digits.split(':') : digits.padStart(6, '0').match(/^([0-9]+)([0-9]{2})([0-9]{2})$/)?.slice(1)
  if (!fields || fields.length > 3 || fields.some(x => !/^[0-9]+$/.test(x)) ||
      fields.slice(-2).some(x => Number(x) > 59)) {
    input.setCustomValidity('请输入有效的时、分、秒')
    input.reportValidity()
    abText[which] = abLoop[which] === null ? '' : formatHms(abLoop[which])
    input.setCustomValidity('')
    return
  }
  setAbValue(which, fields.reduce((total, val) => total * 60 + Number(val), 0))
}

function setAbPoint(which) {
  setAbValue(which, currentTime.value)
}

function playFromA() {
  seekTo(abLoop.a, true)
  if (pendingSeek.value === null && videoRef.value?.paused) videoRef.value.play().catch(() => {})
}

function toggleAbLoop() {
  if (!loopValid.value) return
  abLoop.enabled = !abLoop.enabled
  if (abLoop.enabled) playFromA()
  scheduleHideControls()
}

function resetVisuals() {
  filters.brightness = 100
  filters.contrast = 100
  filters.saturate = 100
  filters.hue = 0
  zoom.value = 1.0
  pan.x = 0
  pan.y = 0
}

function onZoomChange() {
  if (zoom.value <= 1.0) {
    pan.x = 0
    pan.y = 0
  }
}

function onSurfacePointerDown(e) {
  if (locked.value || !e.isPrimary || e.button !== 0 || gesture) return
  if (playerSettings.swipeControls || zoom.value > 1) {
    const rect = e.currentTarget.getBoundingClientRect()
    gesture = { id: e.pointerId, x: e.clientX, y: e.clientY, w: rect.width, h: rect.height,
      right: e.clientX > rect.left + rect.width / 2, time: currentTime.value,
      volume: videoRef.value.volume, light: filters.brightness, pan: { ...pan } }
    e.currentTarget.setPointerCapture(e.pointerId)
  }
  if (e.pointerType === 'touch') boostTimer = setTimeout(() => activateTempBoost(true), 400)
}

function onSurfacePointerMove(e) {
  const g = gesture
  if (locked.value || g?.id !== e.pointerId) return
  const dx = e.clientX - g.x
  const dy = e.clientY - g.y
  if (!g.mode) {
    if (Math.max(Math.abs(dx), Math.abs(dy)) < 10) return
    clearTimeout(boostTimer)
    deactivateTempBoost()
    cancelVideoTap()
    suppressNextVideoClick = true
    g.mode = zoom.value > 1 ? 'pan' : Math.abs(dx) > Math.abs(dy) ? 'seek' : g.right ? 'volume' : 'light'
  }
  if (g.mode === 'pan') {
    pan.x = g.pan.x + dx
    pan.y = g.pan.y + dy
  } else if (g.mode === 'volume') {
    const el = videoRef.value
    el.volume = Math.max(0, Math.min(1, g.volume - dy / g.h))
    swipeLabel.value = '音量 ' + Math.round(el.volume * 100) + '%'
  } else if (g.mode === 'light') {
    filters.brightness = Math.round(Math.max(50, Math.min(150, g.light - dy / g.h * 100)))
    swipeLabel.value = '亮度 ' + filters.brightness + '%'
  } else if (duration.value > 0) {
    clearTimeout(hideControlsTimer)
    controlsVisible.value = true
    const target = swipeTarget(g.time, dx / g.w, duration.value)
    const width = progressRef.value?.clientWidth || g.w
    thumbPreview.time = target
    thumbPreview.x = Math.max(81, Math.min(width - 81, width * target / duration.value))
    thumbPreview.visible = true
    swipeLabel.value = formatTime(target) + ' / ' + formatTime(duration.value)
  }
}

function onSurfacePointerUp(e) {
  if (gesture && gesture.id !== e.pointerId) return
  if (gesture?.mode === 'seek' && thumbPreview.visible && e.type === 'pointerup') {
    seekTo(thumbPreview.time)
    if (videoRef.value?.paused) savePosition()
  }
  gesture = null
  thumbPreview.visible = false
  swipeLabel.value = ''
  clearTimeout(boostTimer)
  deactivateTempBoost()
  scheduleHideControls()
  if (suppressNextVideoClick) setTimeout(() => { suppressNextVideoClick = false }, 150)
}

function activateTempBoost(fromTouch = false) {
  if (tempBoostActive.value || !videoRef.value) return
  if (fromTouch) {
    suppressNextVideoClick = true
  }
  savedRateBeforeBoost = videoRef.value.playbackRate
  videoRef.value.playbackRate = playerSettings.longPressSpeed
  tempBoostActive.value = true
}

function deactivateTempBoost() {
  if (!tempBoostActive.value || !videoRef.value) return
  videoRef.value.playbackRate = savedRateBeforeBoost
  tempBoostActive.value = false
}

async function promptAddHotspot() {
  if (!playerActive.value) return
  const ts = currentTime.value
  const label = window.prompt(`在 ${formatTime(ts)} 添加热点备注（可留空）：`, '')
  if (label === null) return
  const hs = await api.createHotspot(videoId.value, { timestamp_sec: ts, label })
  video.value.hotspots.push(hs)
  video.value.hotspots.sort((a, b) => a.timestamp_sec - b.timestamp_sec)
}

async function removeHotspot(id) {
  await api.deleteHotspot(id)
  video.value.hotspots = video.value.hotspots.filter((h) => h.id !== id)
}

async function jumpToHotspot(ts) {
  if (!playerActive.value) {
    playerActive.value = true
    await loadVideoSource(ts)
  } else {
    seekTo(ts)
    videoRef.value?.play().catch(() => {})
  }
}

async function captureFrameAsCover() {
  await api.setFrameCover(videoId.value, currentTime.value)
  video.value.has_cover = true
  coverBust.value = Date.now()
  alert('已将当前画面设为封面')
}

async function attachTag(tagId) {
  await api.attachTag(videoId.value, tagId)
  const tag = allTags.value.find((t) => t.id === tagId)
  if (tag) video.value.tags.push(tag)
}

function onReleaseDateUpdated(payload) {
  if (!video.value) return
  video.value.release_date = payload.release_date
  video.value.release_date_source = payload.release_date_source
  video.value.release_date_locked = payload.release_date_locked ? 1 : 0
}

async function detachTag(tagId) {
  await api.detachTag(videoId.value, tagId)
  video.value.tags = video.value.tags.filter((t) => t.id !== tagId)
}

async function toggleFullscreen() {
  // 全屏的是整个播放器面板（含进度条与工具栏），只全屏视频会让下方按钮消失
  const panel = playerPanelRef.value || viewportRef.value
  if (!panel) return
  if (!document.fullscreenElement) {
    try {
      await panel.requestFullscreen?.()
    } catch {
      /* 浏览器不允许时退回原画，不影响播放 */
    }
    // 手机全屏后转横屏；iOS Safari 不支持 orientation.lock，静默跳过
    try {
      await screen.orientation?.lock?.('landscape')
    } catch {
      /* noop */
    }
  } else {
    try {
      screen.orientation?.unlock?.()
    } catch {
      /* noop */
    }
    document.exitFullscreen?.()
  }
}

function onFullscreenChange() {
  showOptions.value = false
  if (document.fullscreenElement) {
    isFullscreen.value = true
    // 进全屏先把按钮亮出来，几秒后自动收起；单击可随时再叫出来
    controlsVisible.value = true
    scheduleHideControls()
    return
  }
  // 用户按 Esc / 手势退出时解除横屏锁定，否则界面会一直横着
  isFullscreen.value = false
  lockPlayer(false)
  controlsVisible.value = true
  scheduleHideControls()
  try {
    screen.orientation?.unlock?.()
  } catch {
    /* noop */
  }
}

function onKeyDown(e) {
  if (locked.value || !playerActive.value || showInfo.value || ['INPUT', 'TEXTAREA', 'SELECT'].includes(e.target.tagName)) return
  if (e.code === 'Space' && e.target.tagName === 'BUTTON') return

  if (e.code === 'Space') {
    e.preventDefault()
    togglePlay()
  } else if (e.key === 'ArrowLeft') {
    e.preventDefault()
    stepSeek(e.shiftKey ? -60 : -10)
  } else if (e.key === 'ArrowRight') {
    e.preventDefault()
    if (e.repeat) {
      activateTempBoost()
    } else {
      boostTimer = setTimeout(activateTempBoost, 350)
    }
  } else if (e.key.toLowerCase() === 'm') {
    e.preventDefault()
    promptAddHotspot()
  }
}

function onKeyUp(e) {
  if (!locked.value && !showInfo.value && e.key === 'ArrowRight' && playerActive.value) {
    clearTimeout(boostTimer)
    if (tempBoostActive.value) {
      deactivateTempBoost()
    } else {
      stepSeek(e.shiftKey ? 60 : 10)
    }
  }
}

function pauseForBossKey() {
  showInfo.value = false
  videoRef.value?.pause()
}

function formatBarTime(sec, total) {
  let label = formatTime(sec)
  if (total >= 3600 && sec < 3600) label = '0:' + label
  return label.padStart(formatTime(total).length, '0')
}

function formatSize(bytes) {
  if (!bytes) return '-'
  const gb = bytes / (1024 * 1024 * 1024)
  if (gb >= 1) return `${gb.toFixed(2)} GB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

onMounted(() => {
  document.addEventListener('visibilitychange', onVisibility)
  document.addEventListener('fullscreenchange', onFullscreenChange)
  // 清理海报墙遗留的转码，避免触发 429 或打满 CPU。播放等清理完成，以免误删同 key 的新会话。
  previewCleanup = stopAllPreviews().finally(() => { previewCleanup = null })
  loadData()
  window.addEventListener('keydown', onKeyDown)
  window.addEventListener('keyup', onKeyUp)
  window.addEventListener('mv:bosskey', pauseForBossKey)
})

onBeforeUnmount(() => {
  sourceGeneration++
  savePosition()
  releaseSession()
  clearTimeout(unlockTimer)
  document.removeEventListener('visibilitychange', onVisibility)
  destroyHls()
  stopActiveHlsSession()
  clearTimeout(boostTimer)
  clearTimeout(restartTimer)
  clearTimeout(singleTapTimer)
  clearTimeout(hideControlsTimer)
  window.removeEventListener('keydown', onKeyDown)
  window.removeEventListener('keyup', onKeyUp)
  window.removeEventListener('mv:bosskey', pauseForBossKey)
  document.removeEventListener('fullscreenchange', onFullscreenChange)
})
</script>
