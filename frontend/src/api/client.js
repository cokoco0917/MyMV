const TOKEN_KEY = 'mv_jwt_token'

export function getToken() {
  return localStorage.getItem(TOKEN_KEY) || ''
}

export function setToken(token) {
  if (token) {
    localStorage.setItem(TOKEN_KEY, token)
  } else {
    localStorage.removeItem(TOKEN_KEY)
  }
}

function authHeaders(extra = {}) {
  const token = getToken()
  const headers = { ...extra }
  if (token) {
    headers['Authorization'] = `Bearer ${token}`
  }
  return headers
}

async function request(url, options = {}) {
  const res = await fetch(url, {
    ...options,
    headers: authHeaders(options.headers || {}),
  })
  if (res.status === 401) {
    window.dispatchEvent(new CustomEvent('mv:unauthorized'))
    throw new Error('Unauthorized')
  }
  if (!res.ok) {
    let detail = `HTTP ${res.status}`
    try {
      const err = await res.json()
      detail = err.detail || detail
    } catch {
      // ignore
    }
    throw Object.assign(new Error(detail), { status: res.status })
  }
  return res.json()
}

function listQuery(params = {}) {
  const query = new URLSearchParams()
  for (const [key, value] of Object.entries(params)) {
    if (value === undefined || value === null || value === false || value === '') continue
    if (Array.isArray(value) && value.length === 0) continue
    query.set(key, Array.isArray(value) ? value.join(',') : String(value))
  }
  return query.toString()
}

export const api = {
  transcodeCache: (clear) => request('/api/media/transcode-cache', { method: clear ? 'DELETE' : 'GET' }),
  refreshMediaSession: () => request('/api/media/session', { method: 'POST' }),
  getAuthStatus: () => request('/api/auth/status'),
  login: (payload) =>
    request('/api/auth/login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    }),
  setupAuth: (payload) =>
    request('/api/auth/setup', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    }),

  getSettings: () => request('/api/settings'),
  updateSettings: (payload) =>
    request('/api/settings', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    }),
  browseFs: (path = '') =>
    request(`/api/fs/browse?path=${encodeURIComponent(path)}`),

  listVideos: (params) => request('/api/videos?' + listQuery(params)),
  videoIds: (params) => request('/api/videos/ids?' + listQuery(params)),
  randomVideo: (params) => request('/api/videos/random?' + listQuery(params)),
  getVideo: (id) => request(`/api/videos/${id}`),
  getThumbInfo: (id, schedule = true) => request(`/api/media/thumb-info/${id}?schedule=${schedule}`),
  getThumbStatus: () => request('/api/media/thumbs/status'),
  setReleaseDate: (id, release_date, expected_release_date, extra = {}) =>
    request(`/api/videos/${id}/release-date`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ release_date, expected_release_date, ...extra }),
    }),
  stopHls: (id, quality, start, lease) =>
    request(`/api/media/hls/${id}/${quality}/${Math.max(0, Math.floor(Number(start) || 0))}?lease=${lease}`, {
      method: 'DELETE',
    }),
  triggerScan: () => request('/api/videos/scan', { method: 'POST' }),
  getScanStatus: () => request('/api/videos/scan/status'),
  updateProgress: (id, watch_progress) =>
    request(`/api/videos/${id}/progress`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      keepalive: true,
      body: JSON.stringify({ watch_progress }),
    }),
  setFrameCover: (id, timestamp_sec) =>
    request(`/api/videos/${id}/cover`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ timestamp_sec }),
    }),
  attachTag: (videoId, tagId) =>
    request(`/api/videos/${videoId}/tags/${tagId}`, { method: 'POST' }),
  detachTag: (videoId, tagId) =>
    request(`/api/videos/${videoId}/tags/${tagId}`, { method: 'DELETE' }),
  batchTags: (payload) =>
    request('/api/videos/batch-tags', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    }),

  createHotspot: (videoId, payload) =>
    request(`/api/videos/${videoId}/hotspots`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    }),
  updateHotspot: (id, payload) =>
    request(`/api/hotspots/${id}`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    }),
  deleteHotspot: (id) =>
    request(`/api/hotspots/${id}`, { method: 'DELETE' }),

  // 系列（虚拟文件夹）：单属关系，只改数据库归属，不动 NAS 文件。
  listSeries: (params) => request('/api/series?' + listQuery(params)),
  getSeries: (id) => request(`/api/series/${id}`),
  createSeries: (payload) =>
    request('/api/series', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    }),
  updateSeries: (id, payload) =>
    request(`/api/series/${id}`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    }),
  deleteSeries: (id) => request(`/api/series/${id}`, { method: 'DELETE' }),
  assignSeries: (payload) =>
    request('/api/series/assign', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    }),
  updateSeriesEpisodes: (id, items) =>
    request(`/api/series/${id}/episodes`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ items }),
    }),

  listTags: () => request('/api/tags'),  createTag: (payload) =>
    request('/api/tags', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    }),
  updateTag: (id, payload) =>
    request(`/api/tags/${id}`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    }),
  deleteTag: (id) => request(`/api/tags/${id}`, { method: 'DELETE' }),

  exportBackup: () => request('/api/backup/export'),
  importBackup: (data) =>
    request('/api/backup/import', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ data }),
    }),
}

export function coverUrl(videoId, cacheBust = '') {
  return `/api/media/cover/${videoId}${cacheBust ? '?v=' + encodeURIComponent(cacheBust) : ''}`
}

export function seriesCoverUrl(seriesId, cacheBust = '') {
  return `/api/media/series-cover/${seriesId}${cacheBust ? '?v=' + encodeURIComponent(cacheBust) : ''}`
}

export function thumbSpriteUrl(videoId) {
  return `/api/media/thumb-sprite/${videoId}`
}

export function streamUrl(videoId) {
  return `/api/media/stream/${videoId}`
}

export function newViewerLease() {
  // getRandomValues also works on HTTP-only LAN deployments.
  return Array.from(crypto.getRandomValues(new Uint8Array(16)), n => n.toString(16).padStart(2, '0')).join('')
}

export function hlsUrl(videoId, quality, start, lease) {
  const offset = Math.max(0, Math.floor(Number(start) || 0))
  return `/api/media/hls/${videoId}/${quality}/${offset}/index.m3u8?lease=${lease}`
}

export async function loadHls() {
  return (await import('hls.js')).default
}
