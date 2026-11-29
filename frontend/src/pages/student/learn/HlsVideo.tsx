import { useCallback, useEffect, useRef } from 'react'
import Hls from 'hls.js'
import { Maximize2 } from 'lucide-react'
import { API_BASE_URL } from '../../../lib/apiClient'
import { tokenStore } from '../../../lib/tokenStore'
import { DynamicWatermark } from './DynamicWatermark'
import { useStreamHeartbeat } from './useStreamHeartbeat'

interface HlsVideoProps {
  hlsPath: string
  fallbackUrl: string
  onPercent: (percent: number) => void
  subtitleUrl?: string | null
  watermarkText?: string | null
  lessonId?: string
  contentId: string
}

/**
 * Adaptive-bitrate player (HLS) with Dynamic Watermark, optional WebVTT subtitle track,
 * and 30s single-active-stream Heartbeat (Last-wins).
 */
export function HlsVideo({
  hlsPath,
  fallbackUrl,
  onPercent,
  subtitleUrl,
  watermarkText,
  lessonId,
  contentId,
}: HlsVideoProps) {
  const containerRef = useRef<HTMLDivElement>(null)
  const ref = useRef<HTMLVideoElement>(null)
  // Seconds actually played (not skipped): seeking to the end must not count as having watched the video.
  const watched = useRef<Set<number>>(new Set())
  const lastTime = useRef(0)

  const handleTakenOver = useCallback(() => {
    ref.current?.pause()
  }, [])

  const heartbeat = useStreamHeartbeat({
    lessonId,
    contentId,
    enabled: Boolean(lessonId),
    onTakenOver: handleTakenOver,
  })

  useEffect(() => {
    const video = ref.current
    if (!video) return
    watched.current = new Set()
    lastTime.current = 0
    const masterUrl = `${API_BASE_URL}${hlsPath}`
    if (Hls.isSupported()) {
      const hls = new Hls({
        xhrSetup: (xhr, url) => {
          const resolved = new URL(url, window.location.origin)
          const apiBase = new URL(API_BASE_URL || window.location.origin, window.location.origin)
          if (resolved.origin === apiBase.origin && resolved.pathname.startsWith('/api/')) {
            const token = tokenStore.getAccessToken()
            if (token) xhr.setRequestHeader('Authorization', `Bearer ${token}`)
            xhr.setRequestHeader('X-Stream-Session-Id', heartbeat.sessionId)
          }
        },
      })
      hls.on(Hls.Events.ERROR, (_e, data) => {
        if (data.fatal) {
          hls.destroy()
          video.src = fallbackUrl // e.g. expired playlist or storage hiccup: play the original file instead
        }
      })
      hls.loadSource(masterUrl)
      hls.attachMedia(video)
      return () => hls.destroy()
    }
    video.src = fallbackUrl
  }, [hlsPath, fallbackUrl, heartbeat.sessionId])

  return (
    <div ref={containerRef} className="relative overflow-hidden rounded-lg border border-slate-200 bg-black">
      <video
        ref={ref}
        controls
        controlsList="nodownload"
        crossOrigin={subtitleUrl ? 'anonymous' : undefined}
        className="w-full"
        onPlay={() => heartbeat.start(() => ref.current?.currentTime ?? 0)}
        onPause={() => heartbeat.stop()}
        onEnded={() => heartbeat.stop()}
        onTimeUpdate={(e) => {
          const v = e.currentTarget
          if (!(v.duration > 0)) return
          const t = v.currentTime
          // Natural playback advances by well under 2s between events; larger jumps are seeks and are not counted.
          if (!v.seeking && t >= lastTime.current && t - lastTime.current < 2) {
            for (let s = Math.floor(lastTime.current); s <= Math.floor(t); s++) watched.current.add(s)
          }
          lastTime.current = t
          onPercent(Math.min(100, (watched.current.size / Math.ceil(v.duration)) * 100))
        }}
      >
        {subtitleUrl && <track kind="subtitles" src={subtitleUrl} srcLang="vi" label="Tiếng Việt" default />}
      </video>

      <DynamicWatermark text={watermarkText} />

      <button
        type="button"
        title="Toàn màn hình (giữ lớp bảo vệ)"
        aria-label="Toàn màn hình"
        onClick={() => {
          if (document.fullscreenElement) {
            document.exitFullscreen?.().catch(() => undefined)
          } else {
            containerRef.current?.requestFullscreen?.().catch(() => undefined)
          }
        }}
        className="absolute top-2 right-2 z-20 rounded bg-black/50 p-1.5 text-white/80 hover:bg-black/80 hover:text-white"
      >
        <Maximize2 size={14} />
      </button>

      {heartbeat.takenOver && (
        <div className="absolute inset-0 z-30 flex flex-col items-center justify-center bg-slate-950/85 p-6 text-center text-white">
          <p className="mb-3 max-w-md text-sm font-medium">
            Video đã tạm dừng vì tài khoản của bạn vừa phát video trên một thiết bị hoặc cửa sổ khác.
          </p>
          <button
            type="button"
            onClick={() => {
              heartbeat.setTakenOver(false)
              ref.current?.play().catch(() => undefined)
            }}
            className="rounded-md bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-500"
          >
            Tiếp tục phát trên thiết bị này
          </button>
        </div>
      )}
    </div>
  )
}
