import { useEffect, useRef, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { ExternalLink, FileText, Link2 } from 'lucide-react'
import { apiClient } from '../../../lib/apiClient'
import { browserStorageUrl } from '../../../lib/storageUrl'
import { Markdown } from '../../../lib/markdown'
import type { OutlineContent, ViewUrlResponse } from '../../../types/api'
import { YouTubePlayer } from './YouTubePlayer'
import { HlsVideo } from './HlsVideo'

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
export function LessonContent({ content, idPrefix, onVideoPercent, seekSeconds = null, subtitleContentId = null }: { content: OutlineContent; idPrefix: string; onVideoPercent: (percent: number) => void; seekSeconds?: number | null; subtitleContentId?: string | null }) {
  const maxSeenRef = useRef(0)
  const hosted = content.contentType !== 'TEXT' && content.contentType !== 'LINK'
  const ready = hosted && content.uploadStatus === 'AVAILABLE'
  const isVideo = content.contentType === 'VIDEO' || content.mimeType?.startsWith('video/')
  const view = useViewUrl(content.id, ready)
  const subtitle = useQuery({
    enabled: Boolean(ready && isVideo && subtitleContentId),
    queryKey: ['subtitle-vtt', subtitleContentId],
    queryFn: () => apiClient.get<string>(`/api/lesson-contents/${subtitleContentId}/subtitle.vtt`, { responseType: 'text' }).then((r) => r.data),
  })
  const [subtitleUrl, setSubtitleUrl] = useState<string | null>(null)
  useEffect(() => {
    if (!subtitle.data) { setSubtitleUrl(null); return }
    const objectUrl = URL.createObjectURL(new Blob([subtitle.data], { type: 'text/vtt' }))
    setSubtitleUrl(objectUrl)
    return () => URL.revokeObjectURL(objectUrl)
  }, [subtitle.data])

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
  const url = view.data?.viewUrl
  const hlsPath = view.data?.hlsUrl ?? null
  const isPdf = content.contentType === 'PDF' || content.mimeType === 'application/pdf'
  const pdfUrl = url && isPdf ? browserStorageUrl(url) : url

  return (
    <section className="my-6">
      {content.title && <h3 className="mb-2 font-semibold text-slate-900">{content.title}</h3>}
      {view.isLoading && <p className="rounded-xl bg-[#f4f3ff] p-3 text-sm text-slate-600">Đang tải nội dung...</p>}
      {url && isVideo && hlsPath && <HlsVideo hlsPath={hlsPath} fallbackUrl={url} onPercent={onVideoPercent} seekSeconds={seekSeconds} subtitleUrl={subtitleUrl} />}
      {url && isVideo && !hlsPath && (
        <video
          controls
          controlsList="nodownload"
          src={url}
          className="w-full rounded-2xl border border-indigo-100 bg-black"
          onTimeUpdate={(e) => {
            const v = e.currentTarget
            if (v.currentTime > maxSeenRef.current) maxSeenRef.current = v.currentTime
            if (v.duration > 0) onVideoPercent((v.currentTime / v.duration) * 100)
          }}
          onSeeking={(e) => {
            const v = e.currentTarget
            if (v.currentTime > maxSeenRef.current + 2) v.currentTime = maxSeenRef.current
          }}
          onEnded={() => onVideoPercent(100)}
        >
          {subtitleUrl && <track kind="subtitles" src={subtitleUrl} srcLang="vi" label="Tiếng Việt" />}
        </video>
      )}
      {pdfUrl && isPdf && <iframe src={pdfUrl} title={content.title ?? 'PDF'} className="h-[70vh] w-full rounded-2xl border border-indigo-100 bg-white" />}
      {url && !isVideo && !isPdf && (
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
    </section>
  )
}
