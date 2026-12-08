import { useCallback, useEffect, useRef } from 'react'
import Hls from 'hls.js'
import { AlertTriangle, Maximize2 } from 'lucide-react'
import { API_BASE_URL } from '../../../lib/apiClient'
import { Tooltip } from '../../../components/ui/Tooltip'
import { tokenStore } from '../../../lib/tokenStore'
import { DynamicWatermark } from './DynamicWatermark'
import { useStreamHeartbeat, type ArchivedQuotaInfo } from './useStreamHeartbeat'

export interface VideoPlayerController {
  getCurrentTime: () => number
  seekTo: (seconds: number) => void
}

export function StreamQuotaBanners({
  quotaWarning,
  watchedSeconds,
  limitSeconds,
  quotaExceeded,
  quotaExceededMessage,
}: {
  quotaWarning: boolean
  watchedSeconds: number | null
  limitSeconds: number | null
  quotaExceeded: boolean
  quotaExceededMessage: string | null
}) {
  return (
    <>
      {quotaWarning && !quotaExceeded && (
        <div role="status" className="flex items-center gap-2 bg-amber-50 px-3 py-1.5 text-xs font-medium text-amber-900">
          <AlertTriangle size={14} className="shrink-0 text-amber-600" />
          <span>
            Cảnh báo: Bạn đã sử dụng trên 80% hạn mức xem video tháng này ở chế độ lưu trữ
            {watchedSeconds != null && limitSeconds != null
              ? ` (${Math.floor(watchedSeconds / 60)}/${Math.floor(limitSeconds / 60)} phút).`
              : '.'}
          </span>
        </div>
      )}
      {quotaExceeded && (
        <div role="alert" className="absolute inset-0 z-30 flex flex-col items-center justify-center bg-slate-950/90 p-6 text-center text-white">
          <AlertTriangle size={28} className="mb-2 text-amber-400" />
          <p className="mb-1 text-sm font-semibold">Đã đạt giới hạn xem video tháng này</p>
          <p className="max-w-md text-xs text-slate-200">
            {quotaExceededMessage || 'Bạn đã dùng hết hạn mức 15 giờ/tháng ở chế độ lưu trữ tĩnh.'}
          </p>
        </div>
      )}
    </>
  )
}

interface HlsVideoProps {
  hlsPath: string
  fallbackUrl: string
  onPercent: (percent: number) => void
  subtitleUrl?: string | null
  watermarkText?: string | null
  lessonId?: string
  contentId: string
  initialSeekSeconds?: number | null
  seekSeconds?: number | null
  onControllerReady?: (controller: VideoPlayerController | null) => void
  onQuotaUpdate?: (info: ArchivedQuotaInfo) => void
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
  initialSeekSeconds,
  seekSeconds,
  onControllerReady,
  onQuotaUpdate,
}: HlsVideoProps) {
  const containerRef = useRef<HTMLDivElement>(null)
  const effectiveSeekSeconds = initialSeekSeconds ?? seekSeconds ?? null
  const ref = useRef<HTMLVideoElement>(null)
  // Seconds actually played (not skipped): seeking to the end must not count as having watched the video.
  const watched = useRef<Set<number>>(new Set())
  const lastTime = useRef(0)

  const handlePauseVideo = useCallback(() => {
    ref.current?.pause()
  }, [])

  const heartbeat = useStreamHeartbeat({
    lessonId,
    contentId,
    enabled: Boolean(lessonId),
    onTakenOver: handlePauseVideo,
    onQuotaExceeded: handlePauseVideo,
    onQuotaUpdate,
  })

  useEffect(() => {
    if (!onControllerReady) return
    const controller: VideoPlayerController = {
      getCurrentTime: () => ref.current?.currentTime ?? 0,
      seekTo: (seconds: number) => {
        const video = ref.current
        if (!video) return
        const raw = Number.isFinite(seconds) ? Math.max(0, seconds) : 0
        const target = video.duration > 0 ? Math.min(raw, video.duration) : raw
        // Sync lastTime before setting currentTime so anti-seek logic treats subsequent playback cleanly.
        lastTime.current = target
        video.currentTime = target
      },
    }
    onControllerReady(controller)
    return () => onControllerReady(null)
  }, [onControllerReady])

  useEffect(() => {
    const video = ref.current
    if (!video || effectiveSeekSeconds == null || !Number.isFinite(effectiveSeekSeconds) || effectiveSeekSeconds < 0) return
    const applySeek = () => {
      const raw = Math.max(0, effectiveSeekSeconds)
      const target = video.duration > 0 ? Math.min(raw, video.duration) : raw
      lastTime.current = target
      video.currentTime = target
    }
    if (video.readyState >= 1) applySeek()
    else video.addEventListener('loadedmetadata', applySeek, { once: true })
    return () => video.removeEventListener('loadedmetadata', applySeek)
  }, [effectiveSeekSeconds, hlsPath, contentId])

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

      <Tooltip content="Toàn màn hình (giữ lớp bảo vệ)" wrapperClassName="absolute top-2 right-2 z-20 inline-flex">
      <button
        type="button"
        aria-label="Toàn màn hình"
        onClick={() => {
          if (document.fullscreenElement) {
            document.exitFullscreen?.().catch(() => undefined)
          } else {
            containerRef.current?.requestFullscreen?.().catch(() => undefined)
          }
        }}
        className="rounded bg-black/50 p-1.5 text-white/80 hover:bg-black/80 hover:text-white"
      >
        <Maximize2 size={14} />
      </button>
      </Tooltip>

      <StreamQuotaBanners
        quotaWarning={heartbeat.archivedQuotaWarning}
        watchedSeconds={heartbeat.archivedMonthlyWatchedSeconds}
        limitSeconds={heartbeat.archivedMonthlyLimitSeconds}
        quotaExceeded={heartbeat.quotaExceeded}
        quotaExceededMessage={heartbeat.quotaExceededMessage}
      />

      {heartbeat.takenOver && !heartbeat.quotaExceeded && (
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
