import test from 'node:test'
import assert from 'node:assert/strict'
import { buildPreviewClips } from '../src/settings/preview.js'
import { observeSegment, trafficSample, formatTraffic } from '../src/components/playbackTraffic.js'
import { formatTime, formatHms, resolutionLabel } from '../src/mediaFormat.js'
import { playbackQuality } from '../src/settings/quality.js'

test('keep selected quality up to the short side, including portrait', () => {
  for (const [width, height] of [[1280, 720], [720, 1280]]) {
    const video = { width, height }
    assert.equal(playbackQuality(video, '1080p'), 'direct')
    assert.equal(playbackQuality(video, '720p'), '720p')
    assert.equal(playbackQuality(video, '480p'), '480p')
    assert.equal(playbackQuality(video, 'direct'), 'direct')
    assert.equal(playbackQuality({ ...video, needs_remux: true }, '1080p'), 'remux')
  }
  assert.equal(playbackQuality({}, '720p'), 'direct')
  assert.equal(playbackQuality({ width: 1920, height: 1080 }, '1080p'), '1080p')
})

test('4K uses the 2160p preset only when the source supports it', () => {
  for (const [width, height] of [[3840, 2160], [2160, 3840], [7680, 4320]]) {
    assert.equal(playbackQuality({ width, height }, '2160p'), '2160p')
  }
  assert.equal(playbackQuality({ width: 1920, height: 1080 }, '2160p'), 'direct')
  assert.equal(playbackQuality({ width: 1920, height: 1080, needs_remux: true }, '2160p'), 'remux')
  assert.equal(playbackQuality({}, '2160p'), 'direct')
})

test('preview settings control clip count, time, markers and last possible start', () => {
  const video = { duration: 100, hotspots: [{ timestamp_sec: 12 }, { timestamp_sec: 99 }] }
  const settings = { previewSeconds: 10, previewCount: 6, preferHotspots: true }
  const clips = buildPreviewClips(video, settings, () => 0)
  assert.equal(clips.length, 6)
  assert.ok(clips.every(c => c.start >= 0 && c.start <= 90 && c.duration === 10))
  assert.deepEqual(clips.slice(0, 2).map(c => c.start), [12, 90])
  const one = { previewSeconds: 2, previewCount: 1, preferHotspots: false }
  assert.deepEqual(buildPreviewClips(video, one, () => 0), [{ start: 0, duration: 2 }])
  assert.equal(buildPreviewClips({ ...video, duration: 1 }, one)[0].start, 0)
})

test('media throughput counts each segment byte once and resets on source changes', () => {
  const transfer = { mode: 'hls', bytes: 0 }
  const events = {}
  observeSegment({ addEventListener: (type, cb) => { events[type] = cb } }, transfer)
  const first = trafficSample(transfer, {}, null, 100)
  events.progress({ loaded: 15000 })
  events.progress({ loaded: 2500000 })
  events.load({ loaded: 2500000 })
  const second = trafficSample(transfer, {}, null, 2100)
  assert.equal(formatTraffic(first, second), '1.25 MB/s')
  assert.equal(formatTraffic(second, trafficSample(transfer, {}, null, 3100)), '0.0 KB/s')
  assert.equal(formatTraffic(second, trafficSample({ ...transfer }, {}, null, 4100)), '—')
})

test('direct play estimates only newly buffered seconds and labels the estimate', () => {
  const transfer = { mode: 'direct' }
  let end = 10
  const media = { duration: 50, buffered: { length: 1, start: () => 0, end: () => end } }
  const first = trafficSample(transfer, media, 5000000, 0)
  end = 12
  assert.equal(formatTraffic(first, trafficSample(transfer, media, 5000000, 1000)), '≈ 200.0 KB/s')
  assert.equal(trafficSample(transfer, media, null, 1000), null)
  assert.equal(trafficSample(transfer, { ...media, seeking: true }, 5000000, 1000), null)
})

import { playbackOptions, resumePosition, swipeTarget } from '../src/settings/playbackOptions.js'

test('remembered options respect opt-in, source limits and default fallback', () => {
  const settings = { defaultSpeed: 1, defaultQuality: 'direct', lastSpeed: 1.75, lastQuality: '2160p', lastAspect: '4:3' }
  assert.deepEqual(playbackOptions(settings), { speed: 1, quality: 'direct', aspect: 'contain' })
  settings.rememberParameters = true
  const options = playbackOptions(settings)
  assert.deepEqual(options, { speed: 1.75, quality: '2160p', aspect: '4:3' })
  assert.equal(playbackQuality({ width: 1280, height: 720 }, options.quality), 'direct')
})

test('resume retains short offsets, completed episodes restart and swipes clamp', () => {
  assert.equal(resumePosition(2.25, 60, true), 2.25)
  assert.equal(resumePosition(59.5, 60, true), 59.5)
  assert.equal(resumePosition(60, 60, true), 0)
  assert.equal(resumePosition(21, 60, false), 0)
  assert.equal(swipeTarget(10, 0.5, 3600), 70)
  assert.equal(swipeTarget(10, -1, 60), 0)
  assert.equal(swipeTarget(40, 0.5, 60), 60)
})


test('card and player clocks agree across the hour mark and A-B keeps fixed hours', () => {
  assert.equal(formatTime(-2), '00:00')
  assert.equal(formatTime(3599.99), '59:59')
  assert.equal(formatTime(3600), '1:00:00')
  assert.equal(formatHms(61.3), '00:01:01')
  assert.equal(formatHms(3601), '01:00:01')
  assert.equal(formatTime(36601), '10:10:01')
  assert.equal(resolutionLabel(2160, 3840), '2160p')
  assert.equal(resolutionLabel(1280, 720), '720p')
})
