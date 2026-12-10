import { useState } from 'react'
import { ExternalLink, FileText } from 'lucide-react'

const IMAGE_EXTENSIONS = /\.(png|jpe?g|gif|webp|avif|bmp|svg)$/i

/** True for images the browser can show inline (checked by MIME type first, then by file extension). */
export function isImageFile(mimeType?: string | null, fileName?: string | null): boolean {
  if (mimeType) return mimeType.toLowerCase().startsWith('image/')
  return Boolean(fileName && IMAGE_EXTENSIONS.test(fileName))
}

interface ImagePreviewProps {
  url: string
  fileName?: string | null
  /** Tailwind max-height class for the preview. */
  heightClass?: string
}

/** Shows an attached image inline. Click opens the original in a new tab; if it fails to load it falls back to a plain link. */
export function ImagePreview({ url, fileName, heightClass = 'max-h-[70vh]' }: ImagePreviewProps) {
  const [failed, setFailed] = useState(false)
  const label = fileName ?? 'Hình ảnh'

  if (failed) {
    return (
      <a href={url} target="_blank" rel="noreferrer noopener" className="flex min-h-14 items-center gap-3 rounded-2xl border border-indigo-100 bg-[#faf9ff] p-4 transition hover:border-indigo-300">
        <FileText size={18} className="text-slate-400" />
        <span className="flex-1 text-sm text-slate-800">{label}</span>
        <ExternalLink size={14} className="text-slate-400" />
      </a>
    )
  }
  return (
    <a href={url} target="_blank" rel="noreferrer noopener" title="Mở ảnh gốc trong tab mới" className="inline-block max-w-full">
      <img
        src={url}
        alt={label}
        loading="lazy"
        onError={() => setFailed(true)}
        className={`${heightClass} w-auto max-w-full rounded-2xl border border-indigo-100 bg-white object-contain`}
      />
    </a>
  )
}
