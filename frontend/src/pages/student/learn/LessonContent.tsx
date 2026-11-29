import { useCallback, useRef } from 'react'
import { useQuery } from '@tanstack/react-query'
import { ExternalLink, FileText, Link2, Maximize2 } from 'lucide-react'
import { apiClient } from '../../../lib/apiClient'
import { Markdown } from '../../../lib/markdown'
import type { OutlineContent, ViewUrlResponse } from '../../../types/api'
import { YouTubePlayer } from './YouTubePlayer'
import { HlsVideo } from './HlsVideo'
import { DynamicWatermark } from './DynamicWatermark'
import { useStreamHeartbeat } from './useStreamHeartbeat'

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

/** Renders one lesson block inline (like a docs page): markdown text, embedded video/PDF viewer, link cards, downloads. */
export function LessonContent({
  content,
  idPrefix,
  onVideoPercent,
  lessonId,
}: {
  content: OutlineContent
  idPrefix: string
  onVideoPercent: (percent: number) => void
  lessonId?: string
}) {
  const containerRef = useRef<HTMLDivElement>(null)
  const fallbackVideoRef = useRef<HTMLVideoElement>(null)
  const maxSeenRef = useRef(0)
  const hosted = content.contentType !== 'TEXT' && content.contentType !== 'LINK'
  const ready = hosted && content.uploadStatus === 'AVAILABLE'
  const view = useViewUrl(content.id, ready)

  const handleTakenOver = useCallback(() => {
    fallbackVideoRef.current?.pause()
  }, [])

  const isVideo = content.contentType === 'VIDEO' || Boolean(content.mimeType?.startsWith('video/'))
  const fallbackHeartbeat = useStreamHeartbeat({
    lessonId,
    contentId: content.id,
    enabled: Boolean(lessonId && ready && isVideo && view.data?.viewUrl && !view.data?.hlsUrl),
    onTakenOver: handleTakenOver,
  })

  if (content.contentType === 'TEXT') {
    return (
      <section>
        {content.title && <h2 className="mt-8 mb-2 text-xl font-semibold text-slate-900">{content.title}</h2>}
        <Markdown text={content.textContent ?? ''} idPrefix={idPrefix} />
      </section>
    )
  }

  if (content.contentType === 'LINK' && content.externalUrl) {
    const ytId = youtubeId(content.externalUrl)
    return (
      <section className="my-6">
        {content.title && <h3 className="mb-2 font-semibold text-slate-900">{content.title}</h3>}
        {ytId ? (
          <YouTubePlayer videoId={ytId} onPercent={onVideoPercent} />
        ) : (
          <a href={content.externalUrl} target="_blank" rel="noreferrer noopener" className="flex items-center gap-3 rounded-lg border border-slate-200 bg-white p-4 hover:border-slate-400">
            <Link2 size={18} className="text-slate-400" />
            <span className="flex-1 truncate text-sm text-blue-600">{content.externalUrl}</span>
            <ExternalLink size={14} className="text-slate-400" />
          </a>
        )}
      </section>
    )
  }

  if (!ready) {
    return <p className="my-6 rounded-lg border border-dashed border-slate-300 p-4 text-sm text-slate-400">{content.title ?? 'Tài liệu'} — nội dung đang được chuẩn bị...</p>
  }
  const url = view.data?.viewUrl
  const hlsPath = view.data?.hlsUrl ?? null
  const subtitleUrl = view.data?.subtitleUrl ?? null
  const watermarkText = view.data?.watermarkText ?? null
  const isPdf = content.contentType === 'PDF' || content.mimeType === 'application/pdf'

  return (
    <section className="my-6">
      {content.title && <h3 className="mb-2 font-semibold text-slate-900">{content.title}</h3>}
      {view.isLoading && <p className="text-sm text-slate-400">Đang tải...</p>}
      {url && isVideo && hlsPath && (
        <HlsVideo
          hlsPath={hlsPath}
          fallbackUrl={url}
          onPercent={onVideoPercent}
          subtitleUrl={subtitleUrl}
          watermarkText={watermarkText}
          lessonId={lessonId}
          contentId={content.id}
        />
      )}
      {url && isVideo && !hlsPath && (
        <div ref={containerRef} className="relative overflow-hidden rounded-lg border border-slate-200 bg-black">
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
              if (v.duration > 0) onVideoPercent((v.currentTime / v.duration) * 100)
            }}
            onSeeking={(e) => {
              const v = e.currentTarget
              if (v.currentTime > maxSeenRef.current + 2) v.currentTime = maxSeenRef.current
            }}
            onEnded={() => {
              fallbackHeartbeat.stop()
              onVideoPercent(100)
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
          {fallbackHeartbeat.takenOver && (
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
      {url && isPdf && <iframe src={url} title={content.title ?? 'PDF'} className="h-[70vh] w-full rounded-lg border border-slate-200" />}
      {url && !isVideo && !isPdf && (
        <a href={url} target="_blank" rel="noreferrer noopener" className="flex items-center gap-3 rounded-lg border border-slate-200 bg-white p-4 hover:border-slate-400">
          <FileText size={18} className="text-slate-400" />
          <span className="flex-1 text-sm text-slate-800">{content.fileName ?? 'Tải tài liệu'}</span>
          <ExternalLink size={14} className="text-slate-400" />
        </a>
      )}
      {url && isPdf && (
        <a href={url} target="_blank" rel="noreferrer noopener" className="mt-1 inline-flex items-center gap-1 text-xs text-slate-500 hover:underline">
          <ExternalLink size={12} /> Mở trong tab mới{content.fileName ? ` (${content.fileName})` : ''}
        </a>
      )}
    </section>
  )
}
