// Runs ONLY in local browser preview (ignored automatically inside Android APK)
if (typeof window.AndroidBridge === 'undefined' && /^https?:$/.test(location.protocol)) {
  let mockQueue = []
  let mockLibrary = [
    {
      id: 'm1',
      title: 'Gehra Hua | Dhurandhar | 4K Official Video',
      category: 'video',
      format: 'mp4',
      quality: '1080p',
      sizeBytes: 42 * 1024 * 1024,
      thumbnail: 'https://i.ytimg.com/vi/GX9x62kFsVU/hqdefault.jpg'
    },
    {
      id: 'm2',
      title: 'Khola Janala — Acoustic Session',
      category: 'audio',
      format: 'mp3',
      quality: '320k',
      sizeBytes: 8.4 * 1024 * 1024,
      thumbnail: ''
    },
    {
      id: 'm3',
      title: 'Track 01 · Midnight Synth',
      category: 'playlist',
      playlistId: 'pl_demo',
      playlistTitle: 'Late Night Coding Mix',
      format: 'mp3',
      quality: '192k',
      sizeBytes: 5.2 * 1024 * 1024,
      thumbnail: ''
    }
  ]

  let activeTimer = null
  let audioTimer = null
  let audioState = null

  const pushQueue = () => window.onQueueUpdate && window.onQueueUpdate(JSON.stringify(mockQueue))
  const pushLibrary = () => window.onLibraryUpdate && window.onLibraryUpdate(JSON.stringify(mockLibrary))

  function runNextMockJob() {
    if (activeTimer || !mockQueue.length) return
    const job = mockQueue[0]
    job.progress = 0
    job.stage = job.isPlaylist ? '1/3 · Downloading item...' : 'Turbo downloading...'
    pushQueue()

    activeTimer = setInterval(() => {
      job.progress = Math.min(100, job.progress + 18)
      job.speed = '6.4MiB/s'
      if (job.progress >= 100) {
        clearInterval(activeTimer)
        activeTimer = null
        mockQueue.shift()
        mockLibrary.unshift({
          id: 'm' + Date.now(),
          title: job.title,
          category: job.isPlaylist ? 'playlist' : job.format === 'mp3' ? 'audio' : 'video',
          playlistId: job.isPlaylist ? 'pl_' + job.id : null,
          playlistTitle: job.isPlaylist ? job.title : null,
          format: job.format,
          quality: job.format === 'mp3' ? `${job.quality}k` : `${job.quality}p`,
          sizeBytes: 18 * 1024 * 1024,
          thumbnail: job.thumbnail
        })
        pushQueue()
        pushLibrary()
        window.onToast && window.onToast(`Saved: ${job.title}.${job.format}`, 'success')
        runNextMockJob()
      } else {
        pushQueue()
      }
    }, 450)
  }

  window.AndroidBridge = {
    setTheme() {},
    requestLibrary: () => pushLibrary(),
    cancelInfo() {},
    readClipboard: () => 'https://youtu.be/GX9x62kFsVU',
    openYouTubeLogin: () => window.onCookieState && window.onCookieState(true, 'Preview mode: YouTube linked'),
    updateEngine: () =>
      setTimeout(() => window.onUpdateResult && window.onUpdateResult(true, 'Engine already up to date (Preview)'), 600),

    getInfo(url, forcePlaylist) {
      const isPl = forcePlaylist || /\/playlist/i.test(url)
      setTimeout(() => {
        window.onInfoResult &&
          window.onInfoResult(
            JSON.stringify({
              title: isPl ? 'Demo Coding Playlist' : 'Sample Preview Video — Local Test',
              thumbnail: 'https://i.ytimg.com/vi/GX9x62kFsVU/hqdefault.jpg',
              duration: isPl ? '3 items' : '3:51',
              uploader: 'Preview Channel',
              platform: 'YouTube',
              maxHeight: isPl ? null : 2160,
              maxQuality: isPl ? null : '4K',
              isPlaylist: isPl,
              itemCount: isPl ? 3 : 0,
              hasPlaylist: /[?&]list=/i.test(url)
            })
          )
      }, 350)
    },

    enqueueDownload(url, format, quality, title, thumbnail, isPlaylist) {
      mockQueue.push({
        id: 'j' + Date.now(),
        title,
        thumbnail,
        format,
        quality,
        isPlaylist,
        progress: -1,
        speed: '',
        stage: 'Waiting in queue...'
      })
      pushQueue()
      runNextMockJob()
    },

    cancelJob(id) {
      if (mockQueue[0] && mockQueue[0].id === id && activeTimer) {
        clearInterval(activeTimer)
        activeTimer = null
      }
      mockQueue = mockQueue.filter((j) => j.id !== id)
      pushQueue()
      runNextMockJob()
    },

    playMedia(id) {
      const item = mockLibrary.find((i) => i.id === id)
      if (!item) return
      if (item.format !== 'mp3') {
        window.onToast && window.onToast(`Preview: Native video player (${item.title})`, 'normal')
        return
      }
      clearInterval(audioTimer)
      audioState = { id: item.id, title: item.title, playing: true, position: 0, duration: 210000 }
      window.onAudioState && window.onAudioState(JSON.stringify(audioState))
      audioTimer = setInterval(() => {
        if (audioState && audioState.playing) {
          audioState.position = (audioState.position + 1000) % audioState.duration
          window.onAudioState && window.onAudioState(JSON.stringify(audioState))
        }
      }, 1000)
    },

    toggleAudioPause() {
      if (!audioState) return
      audioState.playing = !audioState.playing
      window.onAudioState && window.onAudioState(JSON.stringify(audioState))
    },

    seekAudio(pos) {
      if (!audioState) return
      audioState.position = pos
      window.onAudioState && window.onAudioState(JSON.stringify(audioState))
    },

    stopAudio() {
      clearInterval(audioTimer)
      audioState = null
      window.onAudioState && window.onAudioState(null)
    }
  }

  window.addEventListener('load', () => {
    setTimeout(() => {
      window.onEngineState && window.onEngineState(true, null, true)
      window.onCookieState && window.onCookieState(true, null)
      pushLibrary()
    }, 100)
  })
}
