const isAndroid = typeof window.AndroidBridge !== 'undefined'

const form = document.getElementById('form')
const input = document.getElementById('url')
const inputAction = document.getElementById('input-action')
const submitBtn = document.getElementById('submit-btn')
const btnText = submitBtn.querySelector('.btn-text')
const progressTrack = document.querySelector('.progress-track')
const progressBar = document.getElementById('progress-bar')
const platformIcon = document.getElementById('platform-icon')

const previewDrawer = document.getElementById('preview-drawer')
const previewCard = document.getElementById('preview-card')
const previewThumb = document.getElementById('preview-thumb')
const previewDuration = document.getElementById('preview-duration')
const previewTitle = document.getElementById('preview-title')
const previewMeta = document.getElementById('preview-meta')

const controlsDrawer = document.getElementById('controls-drawer')
const controlsRow = document.querySelector('.controls-row')
const formatControl = document.getElementById('format-control')
const segButtons = document.querySelectorAll('.seg-btn')

const videoQualityGroup = document.getElementById('video-qualities')
const videoQualityButtons = document.querySelectorAll('[data-vquality]')
const audioQualityGroup = document.getElementById('audio-qualities')
const audioQualityButtons = document.querySelectorAll('[data-aquality]')

const statusDot = document.getElementById('status-dot')
const statusLabel = document.getElementById('status-label')
const messageEl = document.getElementById('message')
const telemetryEl = document.getElementById('telemetry')

const themeToggle = document.getElementById('theme-toggle')
const themeIcon = document.getElementById('theme-icon')
const updateBtn = document.getElementById('update-btn')

let selectedFormat = 'mp4'
let selectedVideoQuality = '1080'
let selectedAudioQuality = '320'
let isDownloading = false
let previewTimer = null
let revealControlsTimer = null
let lastPreviewUrl = ''

const DEFAULT_HINT = 'Paste or share any video link'
const VIDEO_LABELS = { '2160': '4K', '1440': '2K', '1080': '1080p', '720': '720p', '480': '480p' }

const ICONS = {
  sun: '<circle cx="12" cy="12" r="4"></circle><path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41"></path>',
  moon: '<path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"></path>',
  link: '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71"/><path d="M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71"/></svg>',
  youtube: '<svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="5" width="20" height="14" rx="4"/><polygon points="10 9 15 12 10 15 10 9" fill="currentColor" stroke="none"/></svg>',
  instagram: '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="3" width="18" height="18" rx="5"/><circle cx="12" cy="12" r="4"/><circle cx="17.5" cy="6.5" r="0.8" fill="currentColor"/></svg>',
  x: '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M4 4l16 16M20 4L4 20"/></svg>',
  reddit: '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="13" r="7"/><circle cx="9.5" cy="12.5" r="0.8" fill="currentColor"/><circle cx="14.5" cy="12.5" r="0.8" fill="currentColor"/><path d="M9.5 16c1.4 1 3.6 1 5 0"/><path d="M12 6l1.5-3 3.5.8"/></svg>',
  video: '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="5" width="15" height="14" rx="2"/><path d="M17 10l5-3v10l-5-3z"/></svg>'
}

// --- 1. Theme ---
function applyTheme(theme) {
  document.documentElement.setAttribute('data-theme', theme)
  themeIcon.innerHTML = theme === 'dark' ? ICONS.sun : ICONS.moon
  localStorage.setItem('dl-theme', theme)
  if (isAndroid) window.AndroidBridge.setTheme(theme)
}

const savedTheme =
  localStorage.getItem('dl-theme') ||
  (window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light')
applyTheme(savedTheme)

themeToggle.addEventListener('click', () => {
  const current = document.documentElement.getAttribute('data-theme')
  applyTheme(current === 'dark' ? 'light' : 'dark')
})

// --- 2. Helpers ---
function detectPlatform(urlText) {
  const value = urlText.trim().toLowerCase()
  if (!value) return { name: null, icon: ICONS.link }
  if (/youtube\.com|youtu\.be/.test(value)) return { name: 'YouTube', icon: ICONS.youtube }
  if (/instagram\.com/.test(value)) return { name: 'Instagram', icon: ICONS.instagram }
  if (/twitter\.com|x\.com/.test(value)) return { name: 'X', icon: ICONS.x }
  if (/reddit\.com|redd\.it/.test(value)) return { name: 'Reddit', icon: ICONS.reddit }
  if (/tiktok\.com/.test(value)) return { name: 'TikTok', icon: ICONS.video }
  if (/vimeo\.com/.test(value)) return { name: 'Vimeo', icon: ICONS.video }
  if (/^https?:\/\//.test(value)) return { name: 'Web Video', icon: ICONS.video }
  return { name: null, icon: ICONS.link }
}

function isLikelyUrl(value) {
  try {
    const u = new URL(value)
    return ['http:', 'https:'].includes(u.protocol) && u.hostname.includes('.')
  } catch {
    return false
  }
}

function setState(type, label) {
  statusDot.className = `state-dot ${type}`.trim()
  statusLabel.textContent = label
}

function setMessage(text, tone = '') {
  messageEl.className = `message ${tone}`.trim()
  messageEl.textContent = text
}

function setVideoQuality(value) {
  selectedVideoQuality = value
  videoQualityButtons.forEach((b) => b.classList.toggle('active', b.dataset.vquality === value))
  updateButtonLabel()
}

function setAudioQuality(value) {
  selectedAudioQuality = value
  audioQualityButtons.forEach((b) => b.classList.toggle('active', b.dataset.aquality === value))
  updateButtonLabel()
}

function syncAvailableVideoQualities(maxHeight) {
  const buttons = Array.from(videoQualityButtons)
  if (!maxHeight) {
    buttons.forEach((b) => (b.disabled = false))
    return
  }
  buttons.forEach((b) => {
    const tier = Number(b.dataset.vquality)
    b.disabled = tier > maxHeight && tier > 480
  })
  const activeBtn = buttons.find((b) => b.dataset.vquality === selectedVideoQuality)
  if (!activeBtn || activeBtn.disabled) {
    const first = buttons.find((b) => !b.disabled)
    if (first) setVideoQuality(first.dataset.vquality)
  }
}

function updateButtonLabel() {
  if (isDownloading) {
    btnText.textContent = 'Cancel Download'
    return
  }
  if (selectedFormat === 'mp3') {
    btnText.textContent = `Download MP3 · ${selectedAudioQuality} kbps`
  } else {
    const qLabel = VIDEO_LABELS[selectedVideoQuality] || `${selectedVideoQuality}p`
    btnText.textContent = `Download MP4 · ${qLabel}`
  }
}

function setLoading(active) {
  isDownloading = active
  progressTrack.classList.toggle('active', active)
  if (!active) {
    progressTrack.classList.remove('determinate')
    progressBar.style.width = ''
    telemetryEl.textContent = 'Downloads/dl'
  }
  submitBtn.classList.toggle('cancelling', active)
  controlsRow.classList.toggle('locked', active)
  input.readOnly = active
  inputAction.disabled = active
  updateButtonLabel()
}

// --- 3. Staged Drawers ---
previewThumb.addEventListener('load', () => previewThumb.classList.add('loaded'))
previewThumb.addEventListener('error', () => previewThumb.classList.remove('loaded'))

function collapseAll() {
  clearTimeout(previewTimer)
  clearTimeout(revealControlsTimer)
  if (isAndroid) window.AndroidBridge.cancelInfo()
  lastPreviewUrl = ''
  controlsDrawer.classList.remove('open')
  previewDrawer.classList.remove('open')
  previewCard.classList.remove('skeleton')
  syncAvailableVideoQualities(null)
}

function showPreviewSkeleton() {
  clearTimeout(revealControlsTimer)
  controlsDrawer.classList.remove('open')
  previewThumb.classList.remove('loaded')
  previewThumb.removeAttribute('src')
  previewDuration.textContent = ''
  previewTitle.textContent = ''
  previewMeta.textContent = ''
  syncAvailableVideoQualities(null)
  previewCard.classList.add('skeleton')
  previewDrawer.classList.add('open')
}


function revealFormatsPanel() {
  clearTimeout(revealControlsTimer)
  revealControlsTimer = setTimeout(() => {
    updateButtonLabel()
    controlsDrawer.classList.add('open')
  }, 110)
}

function triggerPreview(url) {
  if (url === lastPreviewUrl) return
  lastPreviewUrl = url
  const platform = detectPlatform(url)
  setState('active', 'INSPECTING')
  setMessage(platform.name ? `Inspecting ${platform.name}...` : 'Fetching details...', '')
  showPreviewSkeleton()

  if (isAndroid) {
    window.AndroidBridge.getInfo(url)
  }
}

function schedulePreview(url, immediate = false) {
  clearTimeout(previewTimer)
  if (!isLikelyUrl(url)) {
    collapseAll()
    setState('', 'READY')
    setMessage(DEFAULT_HINT, '')
    return
  }
  previewTimer = setTimeout(() => triggerPreview(url), immediate ? 40 : 400)
}

function syncInputUI(immediate = false) {
  const val = input.value.trim()
  const platform = detectPlatform(val)
  platformIcon.innerHTML = platform.icon
  platformIcon.classList.toggle('detected', Boolean(platform.name))
  inputAction.textContent = val ? 'Clear' : 'Paste'

  if (!isDownloading) {
    schedulePreview(val, immediate)
  }
}

input.addEventListener('input', () => syncInputUI(false))
input.addEventListener('paste', () => setTimeout(() => syncInputUI(true), 0))
syncInputUI(false)

// Paste / Clear Button
inputAction.addEventListener('click', () => {
  if (input.value.trim()) {
    input.value = ''
    collapseAll()
    syncInputUI(false)
    return
  }
  if (isAndroid) {
    const clip = window.AndroidBridge.readClipboard()
    if (clip) {
      input.value = clip
      syncInputUI(true)
    } else {
      setMessage('Clipboard empty hai.', '')
    }
  }
})

// Format & Quality Switches
segButtons.forEach((btn) => {
  btn.addEventListener('click', () => {
    selectedFormat = btn.dataset.format
    formatControl.dataset.active = selectedFormat
    segButtons.forEach((b) => {
      const active = b === btn
      b.classList.toggle('active', active)
      b.setAttribute('aria-checked', String(active))
    })
    const isMp3 = selectedFormat === 'mp3'
    videoQualityGroup.classList.toggle('hidden', isMp3)
    audioQualityGroup.classList.toggle('hidden', !isMp3)
    updateButtonLabel()
  })
})

videoQualityButtons.forEach((btn) => {
  btn.addEventListener('click', () => {
    if (!btn.disabled) setVideoQuality(btn.dataset.vquality)
  })
})

audioQualityButtons.forEach((btn) => {
  btn.addEventListener('click', () => setAudioQuality(btn.dataset.aquality))
})

// Update Engine Button
updateBtn.addEventListener('click', () => {
  if (!isAndroid || isDownloading || updateBtn.classList.contains('spinning')) return
  updateBtn.classList.add('spinning')
  setState('active', 'UPDATING')
  setMessage('Updating yt-dlp engine...', '')
  window.AndroidBridge.updateEngine()
})

// Download Submit / Cancel
form.addEventListener('submit', (e) => {
  e.preventDefault()

  if (isDownloading) {
    if (isAndroid) window.AndroidBridge.cancelDownload()
    return
  }

  const videoUrl = input.value.trim()
  if (!isLikelyUrl(videoUrl)) {
    setState('error', 'INVALID')
    setMessage('Valid http ya https URL daalo.', 'error')
    return
  }

  if (!controlsDrawer.classList.contains('open')) {
    triggerPreview(videoUrl)
    return
  }

  const quality = selectedFormat === 'mp3' ? selectedAudioQuality : selectedVideoQuality
  setLoading(true)
  setState('active', 'WORKING')
  telemetryEl.textContent = '0%'
  setMessage(selectedFormat === 'mp3' ? 'Extracting MP3...' : 'Downloading video...')

  if (isAndroid) {
    window.AndroidBridge.startDownload(videoUrl, selectedFormat, quality)
  }
})

// --- 4. Callbacks from Android Native Layer ---
window.onEngineState = (ready, err) => {
  if (ready) {
    if (!isDownloading && !lastPreviewUrl) {
      setState('', 'READY')
      setMessage(DEFAULT_HINT, '')
    }
  } else if (err) {
    setState('error', 'ERROR')
    setMessage(err, 'error')
  }
}

window.onSharedUrl = (url) => {
  if (!url || isDownloading) return
  input.value = url
  syncInputUI(true)
}

window.onInfoResult = (jsonStr) => {
  if (isDownloading) return
  try {
    const data = JSON.parse(jsonStr)
    previewCard.classList.remove('skeleton')
    if (data.title) previewTitle.textContent = data.title
    if (data.duration) previewDuration.textContent = data.duration

    const maxBadge = data.maxQuality ? `Up to ${data.maxQuality}` : null
    const metaParts = [data.uploader, data.platform, maxBadge].filter(Boolean)
    if (metaParts.length) {
      previewMeta.textContent = metaParts.join(' · ')
    }

    if (data.thumbnail && !previewThumb.classList.contains('loaded')) {
      previewThumb.src = data.thumbnail
    }
    if (data.maxHeight) {
      syncAvailableVideoQualities(data.maxHeight)
    }

    setState('', 'READY')
    setMessage('Select format & quality', '')
    if (!controlsDrawer.classList.contains('open')) {
      revealFormatsPanel()
    }
  } catch {
    if (!controlsDrawer.classList.contains('open')) {
      window.onInfoError('Preview parse failed')
    }
  }
}


window.onInfoError = () => {
  previewCard.classList.remove('skeleton')
  previewTitle.textContent = 'Video link ready'
  previewMeta.textContent = 'Preview unavailable · You can still download'
  previewDuration.textContent = ''
  syncAvailableVideoQualities(null)
  setState('', 'READY')
  setMessage('Preview unavailable — choose format', '')
  revealFormatsPanel()
}

window.onDownloadProgress = (pct, line) => {
  if (!isDownloading) return
  const speedMatch = line ? line.match(/at\s+([0-9.]+[KMG]i?B\/s)/i) : null
  if (pct >= 0) {
    progressTrack.classList.add('determinate')
    progressBar.style.width = `${pct}%`
    telemetryEl.textContent = speedMatch
      ? `${Math.round(pct)}% · ${speedMatch[1]}`
      : `${Math.round(pct)}%`
  }
  if (/\[ExtractAudio\]/i.test(line)) {
    setMessage('Converting to MP3...')
  } else if (/\[Merger\]/i.test(line)) {
    setMessage('Merging video & audio...')
  } else if (pct > 0 && pct < 100) {
    setMessage(selectedFormat === 'mp3' ? 'Downloading audio...' : 'Downloading video...')
  }
}


window.onDownloadSuccess = (fileName) => {
  setLoading(false)
  setState('success', 'SAVED')
  setMessage(`Saved in Downloads/dl: ${fileName}`, 'success')
  input.value = ''
  collapseAll()
  platformIcon.innerHTML = ICONS.link
  platformIcon.classList.remove('detected')
  inputAction.textContent = 'Paste'
}

window.onDownloadError = (err) => {
  setLoading(false)
  setState('error', 'ERROR')
  setMessage(err || 'Download failed.', 'error')
}

window.onDownloadCancelled = () => {
  setLoading(false)
  setState('', 'READY')
  setMessage('Download cancelled.', '')
}

window.onUpdateResult = (ok, msg) => {
  updateBtn.classList.remove('spinning')
  setState(ok ? 'success' : 'error', ok ? 'UPDATED' : 'ERROR')
  setMessage(msg, ok ? 'success' : 'error')
}

const cookieBtn = document.getElementById('cookie-btn')

if (cookieBtn) {
  cookieBtn.addEventListener('click', () => {
    if (!isAndroid || isDownloading) return
    window.AndroidBridge.openYouTubeLogin()
  })
}

window.onCookieState = (connected, msg) => {
  if (cookieBtn) {
    cookieBtn.classList.toggle('connected', Boolean(connected))
  }
  if (msg) {
    setState(connected ? 'success' : '', connected ? 'LINKED' : 'READY')
    setMessage(msg, connected ? 'success' : '')
  }
}
