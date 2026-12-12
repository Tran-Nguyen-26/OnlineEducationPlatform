import { useCallback, useEffect, useRef, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { CheckCircle2, ExternalLink, FileText, Link2, Maximize2 } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import { browserStorageUrl } from '../../../lib/storageUrl'

import { Markdown } from '../../../lib/markdown'
import type { ContentType, OutlineContent, ViewUrlResponse } from '../../../types/api'
import { Button } from '../../../components/ui/Button'
import { Tooltip } from '../../../components/ui/Tooltip'
import { YouTubePlayer } from './YouTubePlayer'
import { HlsVideo, StreamQuotaBanners, type VideoPlayerController } from './HlsVideo'
import { DynamicWatermark } from './DynamicWatermark'
import { useStreamHeartbeat, type ArchivedQuotaInfo } from './useStreamHeartbeat'
import { ImagePreview, isImageFile } from '../../../components/ImagePreview'

const DOC_CONTENT_TYPES = new Set<ContentType>(['TEXT', 'PDF', 'SLIDE', 'DOCUMENT', 'FILE'])

function youtubeId(url: string): string | null {
  const m = url.match(/(?:youtube\.com\/watch\?v=|youtu\.be\/)([\w-]{11})/)
  return m ? m[1] : null
}

function useViewUrl(contentId: string, enabled: boolean) {
  return useQuery({
    enabled,
    queryKey: ['view-url', contentId],
    staleTime: 4 * 60 * 1000,
    queryFn: () => apiClient.get<ViewUrlResponse>(`/api/lesson-contents/${contentId}/view-url`).then((r) => r.data),
  })
}

function DocReadConfirmBar({
  lessonId,
  courseId,
  docReadAt,
  readOnly,
  onConfirmed,
}: {
  lessonId: string
  courseId?: string
  docReadAt?: string | null
  readOnly?: boolean
  onConfirmed?: (at: string) => void
}) {
  const queryClient = useQueryClient()
  const [localConfirmedAt, setLocalConfirmedAt] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const effectiveDocReadAt = docReadAt ?? localConfirmedAt

  const confirmMutation = useMutation({
    mutationFn: () => apiClient.post<{ docReadAt?: string }>(`/api/lessons/${lessonId}/doc-read`),
    onSuccess: (res) => {
      setError(null)
      const confirmedAt = res?.data?.docReadAt ?? new Date().toISOString()
      setLocalConfirmedAt(confirmedAt)
      onConfirmed?.(confirmedAt)
      if (courseId) {
        queryClient.invalidateQueries({ queryKey: ['student', 'courses', courseId, 'outline'] })
      }
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  if (effectiveDocReadAt) {
    return (
      <div className="mt-3 flex items-center gap-2 rounded-lg border border-emerald-200 bg-emerald-50 px-3 py-2 text-xs font-medium text-emerald-800">
        <CheckCircle2 size={15} className="shrink-0 text-emerald-600" />
        <span>Đã xác nhận đã đọc tài liệu ({new Date(effectiveDocReadAt).toLocaleString('vi-VN')})</span>
      </div>
    )
  }

  if (readOnly) return null

  return (
    <div className="mt-3">
      <Button
        type="button"
        size="sm"
        variant="secondary"
        disabled={confirmMutation.isPending}
        onClick={() => confirmMutation.mutate()}
      >
        <CheckCircle2 size={14} />
        {confirmMutation.isPending ? 'Đang xác nhận...' : 'Xác nhận đã đọc tài liệu'}
      </Button>
      {error && <p className="mt-1 text-xs text-red-600">{error}</p>}
    </div>
  )
}

/** Renders one lesson block inline (like a docs page): markdown text, embedded video/PDF viewer, link cards, downloads. */
export function LessonContent({
  content,
  idPrefix,
  onVideoPercent,
  lessonId,
  courseId,
  requireDocRead,
  docReadAt,
  readOnly,
  initialSeekSeconds,
  subtitleContentId = null,
  onDocReadSuccess,
  onVideoController,
  onQuotaUpdate,
}: {
  content: OutlineContent
  idPrefix: string
  onVideoPercent: (percent: number, contentType?: ContentType) => void
  lessonId?: string
  courseId?: string
  requireDocRead?: boolean
  docReadAt?: string | null
  readOnly?: boolean
  initialSeekSeconds?: number | null
  subtitleContentId?: string | null
  onDocReadSuccess?: (docReadAt: string) => void
  onVideoController?: (controller: VideoPlayerController | null) => void
  onQuotaUpdate?: (info: ArchivedQuotaInfo) => void
}) {
  const containerRef = useRef<HTMLDivElement>(null)
  const fallbackVideoRef = useRef<HTMLVideoElement>(null)
  const maxSeenRef = useRef(0)
  const hosted = content.contentType !== 'TEXT' && content.contentType !== 'LINK'
  const ready = hosted && content.uploadStatus === 'AVAILABLE'
  const isVideo = content.contentType === 'VIDEO' || Boolean(content.mimeType?.startsWith('video/'))
  const view = useViewUrl(content.id, ready)
  const subtitle = useQuery({
    enabled: Boolean(ready && isVideo && subtitleContentId && !view.data?.subtitleUrl),
    queryKey: ['subtitle-vtt', subtitleContentId],
    queryFn: () => apiClient.get<string>(`/api/lesson-contents/${subtitleContentId}/subtitle.vtt`, { responseType: 'text' }).then((r) => r.data),
  })
  const [blobSubtitleUrl, setBlobSubtitleUrl] = useState<string | null>(null)
  useEffect(() => {
    if (!subtitle.data) { setBlobSubtitleUrl(null); return }
    const objectUrl = URL.createObjectURL(new Blob([subtitle.data], { type: 'text/vtt' }))
    setBlobSubtitleUrl(objectUrl)
    return () => URL.revokeObjectURL(objectUrl)
  }, [subtitle.data])

  const handlePauseFallback = useCallback(() => {
    fallbackVideoRef.current?.pause()
  }, [])

  const url = view.data?.viewUrl
  const hlsPath = view.data?.hlsUrl ?? null
  const fallbackHeartbeat = useStreamHeartbeat({
    lessonId,
    contentId: content.id,
    enabled: Boolean(lessonId && ready && isVideo && url && !hlsPath),
    onTakenOver: handlePauseFallback,
    onQuotaExceeded: handlePauseFallback,
    onQuotaUpdate,
  })

  useEffect(() => {
    if (!url || !isVideo || hlsPath || !onVideoController) return
    const controller: VideoPlayerController = {
      getCurrentTime: () => fallbackVideoRef.current?.currentTime ?? 0,
      seekTo: (seconds: number) => {
        const video = fallbackVideoRef.current
        if (!video) return
        const raw = Number.isFinite(seconds) ? Math.max(0, seconds) : 0
        const target = video.duration > 0 ? Math.min(raw, video.duration) : raw
        maxSeenRef.current = Math.max(maxSeenRef.current, target)
        video.currentTime = target
      },
    }
    onVideoController(controller)
    return () => onVideoController(null)
  }, [url, isVideo, hlsPath, onVideoController])

  useEffect(() => {
    const video = fallbackVideoRef.current
    if (!url || !isVideo || hlsPath || !video) return
    if (initialSeekSeconds == null || !Number.isFinite(initialSeekSeconds) || initialSeekSeconds < 0) return
    const applySeek = () => {
      const raw = Math.max(0, initialSeekSeconds)
      const target = video.duration > 0 ? Math.min(raw, video.duration) : raw
      maxSeenRef.current = Math.max(maxSeenRef.current, target)
      video.currentTime = target
    }
    applySeek()
    const onLoadedMetadata = () => applySeek()
    video.addEventListener('loadedmetadata', onLoadedMetadata, { once: true })
    return () => video.removeEventListener('loadedmetadata', onLoadedMetadata)
  }, [url, isVideo, hlsPath, initialSeekSeconds])

  const showDocRead = Boolean(lessonId && requireDocRead && DOC_CONTENT_TYPES.has(content.contentType))

  if (content.contentType === 'TEXT') {
    return (
      <section>
        {content.title && <h2 className="mt-8 mb-2 text-xl font-semibold text-slate-900">{content.title}</h2>}
        <Markdown text={content.textContent ?? ''} idPrefix={idPrefix} />
        {showDocRead && lessonId && (
          <DocReadConfirmBar
            lessonId={lessonId}
            courseId={courseId}
            docReadAt={docReadAt}
            readOnly={readOnly}
            onConfirmed={onDocReadSuccess}
          />
        )}
      </section>
    )
  }

  if (content.contentType === 'LINK' && content.externalUrl) {
    const ytId = youtubeId(content.externalUrl)
    return (
      <section className="my-6">
        {content.title && <h3 className="mb-2 font-semibold text-slate-900">{content.title}</h3>}
        {ytId ? (
          <YouTubePlayer videoId={ytId} onPercent={(p) => onVideoPercent(p, 'LINK')} />
        ) : (
          <a href={content.externalUrl} target="_blank" rel="noreferrer noopener" className="flex min-h-14 items-center gap-3 rounded-2xl border border-indigo-100 bg-[#faf9ff] p-4 transition hover:border-indigo-300">
            <Link2 size={18} className="text-slate-400" />
            <span className="flex-1 truncate text-sm text-blue-600">{content.externalUrl}</span>
            <ExternalLink size={14} className="text-slate-400" />
          </a>
        )}
      </section>
    )
  }

  if (!ready) {
    return <p className="my-6 rounded-2xl border border-dashed border-indigo-200 bg-[#faf9ff] p-4 text-sm text-slate-600">{content.title ?? 'Tài liệu'} — nội dung đang được chuẩn bị...</p>
  }
  const subtitleUrl = view.data?.subtitleUrl ?? blobSubtitleUrl
  const watermarkText = view.data?.watermarkText ?? null
  const isPdf = content.contentType === 'PDF' || content.mimeType === 'application/pdf'
  const pdfUrl = url && isPdf ? browserStorageUrl(url) : url
  const isImage = !isVideo && !isPdf && isImageFile(content.mimeType, content.fileName)

  return (
    <section className="my-6">
      {content.title && <h3 className="mb-2 font-semibold text-slate-900">{content.title}</h3>}
      {view.isLoading && <p className="rounded-xl bg-[#f4f3ff] p-3 text-sm text-slate-600">Đang tải nội dung...</p>}
      {url && isVideo && hlsPath && (
        <HlsVideo
          hlsPath={hlsPath}
          fallbackUrl={url}
          onPercent={(p) => onVideoPercent(p, content.contentType)}
          subtitleUrl={subtitleUrl}
          watermarkText={watermarkText}
          lessonId={lessonId}
          contentId={content.id}
          initialSeekSeconds={initialSeekSeconds}
          onControllerReady={onVideoController}
          onQuotaUpdate={onQuotaUpdate}
        />
      )}
      {url && isVideo && !hlsPath && (
        <div ref={containerRef} className="relative overflow-hidden rounded-2xl border border-indigo-100 bg-black">
          <video
            ref={fallbackVideoRef}
            controls
            controlsList="nodownload"
            crossOrigin={subtitleUrl ? 'anonymous' : undefined}
            src={url}
            className="w-full"
            onPlay={() => fallbackHeartbeat.start(() => fallbackVideoRef.current?.currentTime ?? 0)}
            onPause={() => fallbackHeartbeat.stop()}
            onTimeUpdate={(e) => {
              const v = e.currentTarget
              if (v.currentTime > maxSeenRef.current) maxSeenRef.current = v.currentTime
              if (v.duration > 0) onVideoPercent((v.currentTime / v.duration) * 100, content.contentType)
            }}
            onSeeking={(e) => {
              const v = e.currentTarget
              if (v.currentTime > maxSeenRef.current + 2) v.currentTime = maxSeenRef.current
            }}
            onEnded={() => {
              fallbackHeartbeat.stop()
              onVideoPercent(100, content.contentType)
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
            quotaWarning={fallbackHeartbeat.archivedQuotaWarning}
            watchedSeconds={fallbackHeartbeat.archivedMonthlyWatchedSeconds}
            limitSeconds={fallbackHeartbeat.archivedMonthlyLimitSeconds}
            quotaExceeded={fallbackHeartbeat.quotaExceeded}
            quotaExceededMessage={fallbackHeartbeat.quotaExceededMessage}
          />
          {fallbackHeartbeat.takenOver && !fallbackHeartbeat.quotaExceeded && (
            <div className="absolute inset-0 z-30 flex flex-col items-center justify-center bg-slate-950/85 p-6 text-center text-white">
              <p className="mb-3 max-w-md text-sm font-medium">
                Video đã tạm dừng vì tài khoản của bạn vừa phát video trên một thiết bị hoặc cửa sổ khác.
              </p>
              <button
                type="button"
                onClick={() => {
                  fallbackHeartbeat.setTakenOver(false)
                  fallbackVideoRef.current?.play().catch(() => undefined)
                }}
                className="rounded-md bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-500"
              >
                Tiếp tục phát trên thiết bị này
              </button>
            </div>
          )}
        </div>
      )}
      {pdfUrl && isPdf && <iframe src={pdfUrl} title={content.title ?? 'PDF'} className="h-[70vh] w-full rounded-2xl border border-indigo-100 bg-white" />}
      {url && isImage && (
        <div className="space-y-1">
          <ImagePreview url={url} fileName={content.fileName} />
          {content.fileName && <p className="text-xs text-slate-500">{content.fileName}</p>}
        </div>
      )}
      {url && !isVideo && !isPdf && !isImage && (
        <a href={url} target="_blank" rel="noreferrer noopener" className="flex min-h-14 items-center gap-3 rounded-2xl border border-indigo-100 bg-[#faf9ff] p-4 transition hover:border-indigo-300">
          <FileText size={18} className="text-slate-400" />
          <span className="flex-1 text-sm text-slate-800">{content.fileName ?? 'Tải tài liệu'}</span>
          <ExternalLink size={14} className="text-slate-400" />
        </a>
      )}
      {url && isPdf && (
        <a href={pdfUrl} target="_blank" rel="noreferrer noopener" className="mt-1 inline-flex min-h-10 items-center gap-1 text-xs font-medium text-indigo-700 hover:underline">
          <ExternalLink size={12} /> Mở trong tab mới{content.fileName ? ` (${content.fileName})` : ''}
        </a>
      )}
      {showDocRead && lessonId && (
        <DocReadConfirmBar
          lessonId={lessonId}
          courseId={courseId}
          docReadAt={docReadAt}
          readOnly={readOnly}
          onConfirmed={onDocReadSuccess}
        />
      )}
    </section>
  )
}
