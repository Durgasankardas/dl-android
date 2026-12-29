const isAndroid = typeof window.AndroidBridge !== 'undefined'

// Views & Header
const downloaderView = document.getElementById('downloader-view')
const libraryView = document.getElementById('library-view')
const viewToggleBtn = document.getElementById('view-toggle')
const viewToggleLabel = document.getElementById('view-toggle-label')
const libTotalBadge = document.getElementById('lib-total-badge')

const statusDot = document.getElementById('status-dot')
const statusLabel = document.getElementById('status-label')
const messageEl = document.getElementById('message')
const telemetryEl = document.getElementById('telemetry')
const themeToggle = document.getElementById('theme-toggle')
const themeIcon = document.getElementById('theme-icon')
const updateBtn = document.getElementById('update-btn')
const cookieBtn = document.getElementById('cookie-btn')
const nyCanvas = document.getElementById('ny-canvas')

// Top Queue Strip
const queueDrawer = document.getElementById('queue-drawer')
const queueTitle = document.getElementById('queue-title')
const queueSub = document.getElementById('queue-sub')
const queueMetric = document.getElementById('queue-metric')
const queueMoreBadge = document.getElementById('queue-more-badge')
const queueExpandBtn = document.getElementById('queue-expand-btn')
const queueCancelActive = document.getElementById('queue-cancel-active')
const queueProgressTrack = document.getElementById('queue-progress-track')
const queueProgressBar = document.getElementById('queue-progress-bar')
const queuePendingList = document.getElementById('queue-pending-list')

// Downloader Form
const form = document.getElementById('form')
const input = document.getElementById('url')
const inputAction = document.getElementById('input-action')
const submitBtn = document.getElementById('submit-btn')
const btnText = submitBtn.querySelector('.btn-text')
const platformIcon = document.getElementById('platform-icon')

const previewDrawer = document.getElementById('preview-drawer')
const previewCard = document.getElementById('preview-card')
const previewThumb = document.getElementById('preview-thumb')
const previewDuration = document.getElementById('preview-duration')
const previewTitle = document.getElementById('preview-title')
const previewMeta = document.getElementById('preview-meta')
const playlistSwitchBtn = document.getElementById('playlist-switch-btn')

const controlsDrawer = document.getElementById('controls-drawer')
const mediaFormatRow = document.getElementById('media-format-row')
const formatControl = document.getElementById('format-control')
const segButtons = document.querySelectorAll('.seg-btn')
const videoQualityGroup = document.getElementById('video-qualities')
const videoQualityButtons = document.querySelectorAll('[data-vquality]')
const audioQualityGroup = document.getElementById('audio-qualities')
const audioQualityButtons = document.querySelectorAll('[data-aquality]')

// Library Elements
const libTabs = document.querySelectorAll('.lib-tab')
const countVideoEl = document.getElementById('count-video')
const countAudioEl = document.getElementById('count-audio')
const countPhotoEl = document.getElementById('count-photo')
const countPlaylistEl = document.getElementById('count-playlist')
const playlistBreadcrumb = document.getElementById('playlist-breadcrumb')
const plBackBtn = document.getElementById('pl-back-btn')
const plActiveName = document.getElementById('pl-active-name')
const libraryList = document.getElementById('library-list')

// Audio Mini-Player
const audioPlayerEl = document.getElementById('audio-player')
const apToggleBtn = document.getElementById('ap-toggle')
const apTitleEl = document.getElementById('ap-title')
const apTimeEl = document.getElementById('ap-time')
const apSeekEl = document.getElementById('ap-seek')
const apCloseBtn = document.getElementById('ap-close')

// State
let activeView = 'downloader'
let activeLibTab = 'video'
let openPlaylistId = null
let libraryItems = []
let queueJobs = []
let queueExpanded = false

let selectedFormat = 'mp4'
let selectedVideoQuality = '1080'
let selectedAudioQuality = '320'

let previewTimer = null
let revealControlsTimer = null
let lastPreviewKey = ''
let currentInspect = {
  url: '',
  title: '',
  thumbnail: '',
  isPlaylist: false,
  hasPlaylist: false,
  itemCount: 0,
  isPhoto: false,
  photoCount: 0
}

let playingAudioId = null
let isSeekingAudio = false

// New Year FX State
const nyCtx = nyCanvas ? nyCanvas.getContext('2d') : null
let nyRaf = null
let nyDust = []
let nyBurst = []

const DEFAULT_HINT = 'Paste or share any video, photo or playlist link'
const VIDEO_LABELS = { '2160': '4K', '1440': '2K', '1080': '1080p', '720': '720p', '480': '480p' }
const THEME_ORDER = ['light', 'dark', 'newyear']

const ICONS = {
  sun: '<circle cx="12" cy="12" r="4"></circle><path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41"></path>',
  moon: '<path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"></path>',
  sparkle: '<path d="M12 3l1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9L12 3z"></path><path d="M19 16l.8 2.2L22 19l-2.2.8L19 22l-.8-2.2L16 19l2.2-.8L19 16z"></path>',
  link: '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71"/><path d="M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71"/></svg>',
  youtube: '<svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="5" width="20" height="14" rx="4"/><polygon points="10 9 15 12 10 15 10 9" fill="currentColor" stroke="none"/></svg>',
  instagram: '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="3" width="18" height="18" rx="5"/><circle cx="12" cy="12" r="4"/><circle cx="17.5" cy="6.5" r="0.8" fill="currentColor"/></svg>',
  x: '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M4 4l16 16M20 4L4 20"/></svg>',
  reddit: '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="13" r="7"/><circle cx="9.5" cy="12.5" r="0.8" fill="currentColor"/><circle cx="14.5" cy="12.5" r="0.8" fill="currentColor"/><path d="M9.5 16c1.4 1 3.6 1 5 0"/><path d="M12 6l1.5-3 3.5.8"/></svg>',
  video: '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="5" width="15" height="14" rx="2"/><path d="M17 10l5-3v10l-5-3z"/></svg>'
}

// --- 1. New Year Ambient Dust & Save Burst ---
function resizeNyCanvas() {
  if (!nyCanvas) return
  nyCanvas.width = window.innerWidth
  nyCanvas.height = window.innerHeight
}

function initNyDust() {
  nyDust = Array.from({ length: 24 }, () => ({
    x: Math.random() * window.innerWidth,
    y: Math.random() * window.innerHeight,
    r: Math.random() * 1.4 + 0.5,
    vy: -(Math.random() * 0.22 + 0.08),
    vx: (Math.random() - 0.5) * 0.14,
    a: Math.random() * 0.45 + 0.15
  }))
}

function drawNyFrame() {
  if (!nyCtx || !nyCanvas) return
  nyCtx.clearRect(0, 0, nyCanvas.width, nyCanvas.height)

  for (const p of nyDust) {
    p.x += p.vx
    p.y += p.vy
    if (p.y < -4) {
      p.y = nyCanvas.height + 4
      p.x = Math.random() * nyCanvas.width
    }
    nyCtx.fillStyle = `rgba(245, 196, 81, ${p.a})`
    nyCtx.beginPath()
    nyCtx.arc(p.x, p.y, p.r, 0, Math.PI * 2)
    nyCtx.fill()
  }

  for (let i = nyBurst.length - 1; i >= 0; i--) {
    const b = nyBurst[i]
    b.x += b.vx
    b.y += b.vy
    b.vy += 0.12
    b.life -= 0.02
    if (b.life <= 0) {
      nyBurst.splice(i, 1)
      continue
    }
    nyCtx.fillStyle = b.color.replace('ALPHA', b.life.toFixed(2))
    nyCtx.fillRect(b.x, b.y, b.size, b.size * 0.6)
  }

  nyRaf = requestAnimationFrame(drawNyFrame)
}

function startNewYearFx() {
  if (!nyCanvas || nyRaf) return
  resizeNyCanvas()
  initNyDust()
  window.addEventListener('resize', resizeNyCanvas)
  drawNyFrame()
}

function stopNewYearFx() {
  if (nyRaf) {
    cancelAnimationFrame(nyRaf)
    nyRaf = null
  }
  nyBurst = []
  window.removeEventListener('resize', resizeNyCanvas)
  if (nyCtx && nyCanvas) nyCtx.clearRect(0, 0, nyCanvas.width, nyCanvas.height)
}

function burstNewYearConfetti() {
  if (document.documentElement.getAttribute('data-theme') !== 'newyear' || !nyCanvas) return
  const colors = [
    'rgba(245, 196, 81, ALPHA)',
    'rgba(253, 224, 141, ALPHA)',
    'rgba(255, 248, 220, ALPHA)'
  ]
  const cx = nyCanvas.width / 2
  const cy = nyCanvas.height * 0.25
  for (let i = 0; i < 28; i++) {
    const angle = Math.random() * Math.PI * 2
    const speed = Math.random() * 4.5 + 1.8
    nyBurst.push({
      x: cx,
      y: cy,
      vx: Math.cos(angle) * speed,
      vy: Math.sin(angle) * speed - 2.2,
      size: Math.random() * 4 + 3,
      life: 1,
      color: colors[i % colors.length]
    })
  }
}

// --- 2. Theme & View Switch ---
function applyTheme(theme) {
  const safeTheme = THEME_ORDER.includes(theme) ? theme : 'light'
  document.documentElement.setAttribute('data-theme', safeTheme)

  if (safeTheme === 'newyear') {
    themeIcon.innerHTML = ICONS.sparkle
    startNewYearFx()
  } else {
    themeIcon.innerHTML = safeTheme === 'dark' ? ICONS.sun : ICONS.moon
    stopNewYearFx()
  }

  localStorage.setItem('dl-theme', safeTheme)
  if (isAndroid) {
    window.AndroidBridge.setTheme(safeTheme === 'light' ? 'light' : 'dark')
  }
}

const savedTheme =
  localStorage.getItem('dl-theme') ||
  (window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light')
applyTheme(savedTheme)

themeToggle.addEventListener('click', () => {
  const current = document.documentElement.getAttribute('data-theme') || 'light'
  const next = THEME_ORDER[(THEME_ORDER.indexOf(current) + 1) % THEME_ORDER.length]
  applyTheme(next)
  if (next === 'newyear') setMessage('Happy New Year 2027 · Midnight Gold', '')
})

function switchView(nextView) {
  activeView = nextView
  const isLib = activeView === 'library'
  downloaderView.classList.toggle('hidden', isLib)
  libraryView.classList.toggle('hidden', !isLib)
  viewToggleBtn.classList.toggle('active', isLib)
  viewToggleLabel.textContent = isLib ? 'Download' : 'Library'
  if (isLib && isAndroid) {
    window.AndroidBridge.requestLibrary()
  }
}

viewToggleBtn.addEventListener('click', () => {
  switchView(activeView === 'downloader' ? 'library' : 'downloader')
})

// --- 3. Helpers ---
function detectPlatform(urlText) {
  const value = urlText.trim().toLowerCase()
  if (!value) return { name: null, icon: ICONS.link }
  if (/youtube\.com|youtu\.be/.test(value)) return { name: 'YouTube', icon: ICONS.youtube }
  if (/instagram\.com|instagr\.am/.test(value)) return { name: 'Instagram', icon: ICONS.instagram }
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

function formatSize(bytes) {
  if (!bytes || bytes <= 0) return ''
  const mb = bytes / (1024 * 1024)
  if (mb >= 1024) return `${(mb / 1024).toFixed(1)} GB`
  if (mb >= 1) return `${mb.toFixed(1)} MB`
  return `${Math.round(bytes / 1024)} KB`
}

function formatMs(ms) {
  const total = Math.max(0, Math.floor((ms || 0) / 1000))
  const m = Math.floor(total / 60)
  const s = total % 60
  return `${m}:${String(s).padStart(2, '0')}`
}

function escapeHtml(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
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
  if (currentInspect.isPhoto) {
    btnText.textContent =
      currentInspect.photoCount > 1
        ? `Download Carousel (${currentInspect.photoCount} slides)`
        : 'Download Photo · HD'
    return
  }

  const prefix = currentInspect.isPlaylist
    ? currentInspect.itemCount > 0
      ? `Download Playlist (${currentInspect.itemCount})`
      : 'Download Playlist'
    : 'Download'

  if (selectedFormat === 'mp3') {
    btnText.textContent = `${prefix} · MP3 ${selectedAudioQuality}k`
  } else {
    const qLabel = VIDEO_LABELS[selectedVideoQuality] || `${selectedVideoQuality}p`
    btnText.textContent = `${prefix} · MP4 ${qLabel}`
  }
}

// --- 4. Staged Preview & Controls ---
previewThumb.addEventListener('load', () => previewThumb.classList.add('loaded'))
previewThumb.addEventListener('error', () => previewThumb.classList.remove('loaded'))

function collapseAll() {
  clearTimeout(previewTimer)
  clearTimeout(revealControlsTimer)
  if (isAndroid) window.AndroidBridge.cancelInfo()
  lastPreviewKey = ''
  currentInspect = {
    url: '',
    title: '',
    thumbnail: '',
    isPlaylist: false,
    hasPlaylist: false,
    itemCount: 0,
    isPhoto: false,
    photoCount: 0
  }
  controlsDrawer.classList.remove('open')
  previewDrawer.classList.remove('open')
  previewCard.classList.remove('skeleton')
  playlistSwitchBtn.classList.add('hidden')
  if (mediaFormatRow) mediaFormatRow.classList.remove('hidden')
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
  playlistSwitchBtn.classList.add('hidden')
  if (mediaFormatRow) mediaFormatRow.classList.remove('hidden')
  syncAvailableVideoQualities(null)
  previewCard.classList.add('skeleton')
  previewDrawer.classList.add('open')
}

function revealFormatsPanel() {
  clearTimeout(revealControlsTimer)
  revealControlsTimer = setTimeout(() => {
    updateButtonLabel()
    controlsDrawer.classList.add('open')
  }, 90)
}

function triggerPreview(url, forcePlaylist = false) {
  const key = `${url}|${forcePlaylist}`
  if (key === lastPreviewKey) return
  lastPreviewKey = key
  currentInspect = {
    url,
    title: '',
    thumbnail: '',
    isPlaylist: forcePlaylist,
    hasPlaylist: false,
    itemCount: 0,
    isPhoto: false,
    photoCount: 0
  }

  const platform = detectPlatform(url)
  setState('active', 'INSPECTING')
  setMessage(
    forcePlaylist
      ? 'Loading playlist items...'
      : platform.name
        ? `Inspecting ${platform.name}...`
        : 'Fetching details...',
    ''
  )
  showPreviewSkeleton()

  if (isAndroid) {
    window.AndroidBridge.getInfo(url, forcePlaylist)
  }
}

function schedulePreview(url, immediate = false) {
  clearTimeout(previewTimer)
  if (!isLikelyUrl(url)) {
    collapseAll()
    setState(queueJobs.length ? 'active' : '', queueJobs.length ? 'ACTIVE' : 'READY')
    setMessage(DEFAULT_HINT, '')
    return
  }
  previewTimer = setTimeout(() => triggerPreview(url, false), immediate ? 40 : 400)
}

function syncInputUI(immediate = false) {
  const val = input.value.trim()
  const platform = detectPlatform(val)
  platformIcon.innerHTML = platform.icon
  platformIcon.classList.toggle('detected', Boolean(platform.name))
  inputAction.textContent = val ? 'Clear' : 'Paste'
  schedulePreview(val, immediate)
}

input.addEventListener('input', () => syncInputUI(false))
input.addEventListener('paste', () => setTimeout(() => syncInputUI(true), 0))
syncInputUI(false)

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

playlistSwitchBtn.addEventListener('click', () => {
  const url = input.value.trim()
  if (!isLikelyUrl(url)) return
  triggerPreview(url, !currentInspect.isPlaylist)
})

// Format & Quality Controls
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

// Enqueue Download (Non-Blocking: immediately clears dock for next link)
form.addEventListener('submit', (e) => {
  e.preventDefault()

  const videoUrl = input.value.trim()
  if (!isLikelyUrl(videoUrl)) {
    setState('error', 'INVALID')
    setMessage('Valid http ya https URL daalo.', 'error')
    return
  }

  if (!controlsDrawer.classList.contains('open')) {
    triggerPreview(videoUrl, false)
    return
  }

  const isPhoto = Boolean(currentInspect.isPhoto)
  const formatToSend = isPhoto ? 'photo' : selectedFormat
  const quality = isPhoto ? 'hd' : selectedFormat === 'mp3' ? selectedAudioQuality : selectedVideoQuality
  const title =
    currentInspect.title ||
    (isPhoto ? 'Instagram Photo' : currentInspect.isPlaylist ? 'Playlist' : 'Video')
  const thumb = currentInspect.thumbnail || ''
  const isPl = Boolean(currentInspect.isPlaylist)

  if (isAndroid) {
    window.AndroidBridge.enqueueDownload(videoUrl, formatToSend, quality, title, thumb, isPl)
  }

  input.value = ''
  collapseAll()
  platformIcon.innerHTML = ICONS.link
  platformIcon.classList.remove('detected')
  inputAction.textContent = 'Paste'
  setMessage(
    isPhoto
      ? 'Photo queued — paste another link anytime'
      : isPl
        ? 'Playlist queued — paste another link anytime'
        : 'Download started — paste another link anytime',
    ''
  )
})

// --- 5. Top Active Queue Strip ---
queueExpandBtn.addEventListener('click', () => {
  queueExpanded = !queueExpanded
  queuePendingList.classList.toggle('hidden', !queueExpanded)
  queueExpandBtn.textContent = queueExpanded ? '▴' : '▾'
})

queueCancelActive.addEventListener('click', () => {
  const active = queueJobs[0]
  if (active && isAndroid) {
    window.AndroidBridge.cancelJob(active.id)
  }
})

function renderQueue() {
  if (!queueJobs.length) {
    queueDrawer.classList.remove('open')
    queueExpanded = false
    queuePendingList.classList.add('hidden')
    if (statusLabel.textContent === 'ACTIVE') {
      setState('', 'READY')
    }
    return
  }

  queueDrawer.classList.add('open')
  setState('active', 'ACTIVE')

  const active = queueJobs[0]
  const pending = queueJobs.slice(1)

  queueTitle.textContent = active.title || 'Downloading...'
  queueSub.textContent = active.stage || 'Starting...'

  if (active.progress >= 0) {
    queueProgressTrack.classList.add('determinate')
    queueProgressBar.style.width = `${Math.round(active.progress)}%`
    queueMetric.textContent = active.speed
      ? `${Math.round(active.progress)}% · ${active.speed}`
      : `${Math.round(active.progress)}%`
  } else {
    queueProgressTrack.classList.remove('determinate')
    queueProgressBar.style.width = ''
    queueMetric.textContent = active.speed || '...'
  }

  if (pending.length > 0) {
    queueMoreBadge.textContent = `+${pending.length}`
    queueMoreBadge.classList.remove('hidden')
    queueExpandBtn.classList.remove('hidden')
    queueExpandBtn.textContent = queueExpanded ? '▴' : '▾'
    queuePendingList.classList.toggle('hidden', !queueExpanded)

    queuePendingList.innerHTML = pending
      .map(
        (j) => `
          <div class="pending-row">
            <span class="pending-name">${j.format === 'photo' ? 'Photo · ' : j.isPlaylist ? 'Playlist · ' : ''}${escapeHtml(j.title)}</span>
            <button class="mini-btn danger" type="button" data-cancel-id="${j.id}">✕</button>
          </div>
        `
      )
      .join('')
  } else {
    queueMoreBadge.classList.add('hidden')
    queueExpandBtn.classList.add('hidden')
    queuePendingList.classList.add('hidden')
    queueExpanded = false
  }
}

queuePendingList.addEventListener('click', (e) => {
  const btn = e.target.closest('[data-cancel-id]')
  if (btn && isAndroid) {
    window.AndroidBridge.cancelJob(btn.dataset.cancelId)
  }
})

// --- 6. Library Rendering (Videos / Audio / Photos / Playlists) ---
libTabs.forEach((tab) => {
  tab.addEventListener('click', () => {
    activeLibTab = tab.dataset.tab
    openPlaylistId = null
    libTabs.forEach((t) => t.classList.toggle('active', t === tab))
    renderLibrary()
  })
})

plBackBtn.addEventListener('click', () => {
  openPlaylistId = null
  renderLibrary()
})

function renderLibrary() {
  const videos = libraryItems.filter((i) => i.category === 'video')
  const audios = libraryItems.filter((i) => i.category === 'audio')
  const photos = libraryItems.filter((i) => i.category === 'photo')
  const playlistEntries = libraryItems.filter((i) => i.category === 'playlist')

  const plMap = new Map()
  playlistEntries.forEach((item) => {
    const pid = item.playlistId || 'default_pl'
    if (!plMap.has(pid)) {
      plMap.set(pid, {
        id: pid,
        title: item.playlistTitle || 'Playlist',
        items: []
      })
    }
    plMap.get(pid).items.push(item)
  })
  const playlists = Array.from(plMap.values())

  libTotalBadge.textContent = String(libraryItems.length)
  countVideoEl.textContent = String(videos.length)
  countAudioEl.textContent = String(audios.length)
  if (countPhotoEl) countPhotoEl.textContent = String(photos.length)
  countPlaylistEl.textContent = String(playlists.length)

  playlistBreadcrumb.classList.add('hidden')

  if (activeLibTab === 'playlist' && !openPlaylistId) {
    if (!playlists.length) {
      libraryList.innerHTML = '<p class="lib-empty">No downloaded playlists yet.</p>'
      return
    }
    libraryList.innerHTML = playlists
      .map(
        (pl) => `
          <div class="media-row folder-row" data-open-pl="${escapeHtml(pl.id)}">
            <div class="folder-icon">
              <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z" />
              </svg>
            </div>
            <div class="media-body">
              <p class="media-title">${escapeHtml(pl.title)}</p>
              <p class="media-sub">${pl.items.length} ${pl.items.length === 1 ? 'file' : 'files'} · Tap to open</p>
            </div>
            <span class="mini-btn">›</span>
          </div>
        `
      )
      .join('')
    return
  }

  let listToShow = []
  if (activeLibTab === 'video') listToShow = videos
  else if (activeLibTab === 'audio') listToShow = audios
  else if (activeLibTab === 'photo') listToShow = photos
  else if (activeLibTab === 'playlist' && openPlaylistId) {
    const pl = plMap.get(openPlaylistId)
    if (!pl) {
      openPlaylistId = null
      renderLibrary()
      return
    }
    playlistBreadcrumb.classList.remove('hidden')
    plActiveName.textContent = `${pl.title} (${pl.items.length})`
    listToShow = pl.items
  }

  if (!listToShow.length) {
    const emptyLabel =
      activeLibTab === 'audio'
        ? 'No downloaded audio yet.'
        : activeLibTab === 'photo'
          ? 'No downloaded photos yet.'
          : 'No downloaded videos yet.'
    libraryList.innerHTML = `<p class="lib-empty">${emptyLabel}</p>`
    return
  }

  libraryList.innerHTML = listToShow
    .map((item) => {
      const isPlayingThis = playingAudioId === item.id
      const subParts = [
        item.format ? item.format.toUpperCase() : '',
        item.quality || '',
        formatSize(item.sizeBytes)
      ].filter(Boolean)

      const thumbHtml = item.thumbnail
        ? `<img src="${escapeHtml(item.thumbnail)}" alt="" referrerpolicy="no-referrer" />`
        : item.category === 'photo'
          ? '▣'
          : item.format === 'mp3'
            ? '♪'
            : '▶'

      return `
        <div class="media-row">
          <div class="media-thumb">${thumbHtml}</div>
          <div class="media-body">
            <p class="media-title">${escapeHtml(item.title)}</p>
            <p class="media-sub">${escapeHtml(subParts.join(' · '))}</p>
          </div>
          <div class="media-actions">
            <button class="play-chip ${isPlayingThis ? 'playing' : ''}" type="button" data-play-id="${item.id}">
              ${item.category === 'photo' ? 'View' : isPlayingThis ? 'Playing' : 'Play'}
            </button>
          </div>
        </div>
      `
    })
    .join('')
}

libraryList.addEventListener('click', (e) => {
  const plRow = e.target.closest('[data-open-pl]')
  if (plRow) {
    openPlaylistId = plRow.dataset.openPl
    renderLibrary()
    return
  }

  const playBtn = e.target.closest('[data-play-id]')
  if (playBtn && isAndroid) {
    window.AndroidBridge.playMedia(playBtn.dataset.playId)
  }
})

// --- 7. Audio Mini-Player Controls ---
apToggleBtn.addEventListener('click', () => {
  if (isAndroid) window.AndroidBridge.toggleAudioPause()
})

apCloseBtn.addEventListener('click', () => {
  if (isAndroid) window.AndroidBridge.stopAudio()
})

apSeekEl.addEventListener('input', () => {
  isSeekingAudio = true
})

apSeekEl.addEventListener('change', () => {
  isSeekingAudio = false
  if (isAndroid) window.AndroidBridge.seekAudio(Number(apSeekEl.value))
})

// --- 8. Topbar Buttons ---
if (cookieBtn) {
  cookieBtn.addEventListener('click', () => {
    if (isAndroid) {
      if (window.AndroidBridge.openAccountChooser) window.AndroidBridge.openAccountChooser()
      else window.AndroidBridge.openYouTubeLogin()
    }
  })
}

updateBtn.addEventListener('click', () => {
  if (!isAndroid || updateBtn.classList.contains('spinning')) return
  updateBtn.classList.add('spinning')
  setState('active', 'UPDATING')
  setMessage('Updating yt-dlp engine...', '')
  window.AndroidBridge.updateEngine()
})

// --- 9. Native Android Callbacks ---
window.onEngineState = (ready, err, turbo) => {
  if (ready) {
    telemetryEl.textContent = turbo ? 'Turbo · Downloads/dl' : 'Downloads/dl'
    if (!queueJobs.length && !lastPreviewKey) {
      setState('', 'READY')
      setMessage(DEFAULT_HINT, '')
    }
  } else if (err) {
    setState('error', 'ERROR')
    setMessage(err, 'error')
  }
}

window.onCookieState = (ytConnected, igConnected, msg) => {
  const anyConnected = Boolean(ytConnected) || Boolean(igConnected)
  if (cookieBtn) cookieBtn.classList.toggle('connected', anyConnected)
  if (msg) {
    setState(anyConnected ? 'success' : '', anyConnected ? 'LINKED' : 'READY')
    setMessage(msg, anyConnected ? 'success' : '')
  }
}

window.onSharedUrl = (url) => {
  if (!url) return
  switchView('downloader')
  input.value = url
  syncInputUI(true)
}

window.onInfoResult = (jsonStr) => {
  try {
    const data = JSON.parse(jsonStr)
    previewCard.classList.remove('skeleton')

    if (data.title) {
      previewTitle.textContent = data.title
      currentInspect.title = data.title
    }
    if (data.duration) previewDuration.textContent = data.duration
    if (data.thumbnail) {
      currentInspect.thumbnail = data.thumbnail
      if (!previewThumb.classList.contains('loaded')) {
        previewThumb.src = data.thumbnail
      }
    }

    currentInspect.isPlaylist = Boolean(data.isPlaylist)
    currentInspect.hasPlaylist = Boolean(data.hasPlaylist)
    currentInspect.itemCount = Number(data.itemCount || 0)
    currentInspect.isPhoto = Boolean(data.isPhoto)
    currentInspect.photoCount = Number(data.photoCount || 0)

    if (mediaFormatRow) {
      mediaFormatRow.classList.toggle('hidden', currentInspect.isPhoto)
    }

    const maxBadge = data.maxQuality ? `Up to ${data.maxQuality}` : null
    const metaParts = [data.uploader, data.platform, maxBadge].filter(Boolean)
    if (metaParts.length) previewMeta.textContent = metaParts.join(' · ')

    if (data.maxHeight && !currentInspect.isPlaylist && !currentInspect.isPhoto) {
      syncAvailableVideoQualities(data.maxHeight)
    } else {
      syncAvailableVideoQualities(null)
    }

    if (currentInspect.hasPlaylist && !currentInspect.isPhoto && !/\/playlist/i.test(input.value)) {
      playlistSwitchBtn.textContent = currentInspect.isPlaylist
        ? 'Switch to single video'
        : 'Download full playlist'
      playlistSwitchBtn.classList.remove('hidden')
    } else {
      playlistSwitchBtn.classList.add('hidden')
    }

    setState(queueJobs.length ? 'active' : '', queueJobs.length ? 'ACTIVE' : 'READY')
    setMessage(
      currentInspect.isPhoto
        ? currentInspect.photoCount > 1
          ? `${currentInspect.photoCount} slides ready`
          : 'HD photo ready'
        : currentInspect.isPlaylist
          ? 'Playlist ready — choose format'
          : 'Select format & quality',
      ''
    )
    updateButtonLabel()
    if (!controlsDrawer.classList.contains('open')) {
      revealFormatsPanel()
    }
  } catch {
    if (!controlsDrawer.classList.contains('open')) {
      window.onInfoError('Preview parse failed')
    }
  }
}

window.onInfoError = (errMsg) => {
  previewCard.classList.remove('skeleton')
  const needsIgLogin = Boolean(errMsg && /instagram/i.test(errMsg) && /sign-in|login/i.test(errMsg))
  previewTitle.textContent = needsIgLogin ? 'Instagram login needed' : 'Link ready'
  previewMeta.textContent = errMsg || 'Preview unavailable · You can still download'
  previewDuration.textContent = ''
  currentInspect.isPhoto = false
  currentInspect.photoCount = 0
  if (mediaFormatRow) mediaFormatRow.classList.remove('hidden')
  syncAvailableVideoQualities(null)
  setState(queueJobs.length ? 'active' : '', queueJobs.length ? 'ACTIVE' : 'READY')
  setMessage(errMsg || 'Preview unavailable — choose format', needsIgLogin ? 'error' : '')
  revealFormatsPanel()
}

window.onQueueUpdate = (jsonStr) => {
  try {
    queueJobs = JSON.parse(jsonStr) || []
  } catch {
    queueJobs = []
  }
  renderQueue()
}

window.onLibraryUpdate = (jsonStr) => {
  try {
    libraryItems = JSON.parse(jsonStr) || []
  } catch {
    libraryItems = []
  }
  renderLibrary()
}

window.onAudioState = (jsonStr) => {
  if (!jsonStr) {
    playingAudioId = null
    audioPlayerEl.classList.add('hidden')
    document.body.classList.remove('has-audio-bar')
    renderLibrary()
    return
  }

  try {
    const state = JSON.parse(jsonStr)
    const prevId = playingAudioId
    playingAudioId = state.id
    audioPlayerEl.classList.remove('hidden')
    document.body.classList.add('has-audio-bar')

    apTitleEl.textContent = state.title || 'Audio'
    apToggleBtn.textContent = state.playing ? '❚❚' : '▶'
    apTimeEl.textContent = `${formatMs(state.position)} / ${formatMs(state.duration)}`

    if (!isSeekingAudio && state.duration > 0) {
      apSeekEl.max = String(state.duration)
      apSeekEl.value = String(state.position)
    }

    if (prevId !== playingAudioId) renderLibrary()
  } catch {}
}

window.onToast = (msg, tone) => {
  if (tone === 'error') {
    setState('error', 'ERROR')
    setMessage(msg, 'error')
  } else if (tone === 'success') {
    setState('success', 'SAVED')
    setMessage(msg, 'success')
    burstNewYearConfetti()
  } else {
    setMessage(msg, '')
  }
}

window.onUpdateResult = (ok, msg) => {
  updateBtn.classList.remove('spinning')
  setState(ok ? 'success' : 'error', ok ? 'UPDATED' : 'ERROR')
  setMessage(msg, ok ? 'success' : 'error')
}
