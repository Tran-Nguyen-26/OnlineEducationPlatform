import { useQuery } from '@tanstack/react-query'
import { ExternalLink } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import type { ContentType, LessonContentResponse, ViewUrlResponse } from '../../../types/api'
import { Modal } from '../../../components/ui/Modal'
import { Button } from '../../../components/ui/Button'
import { HlsVideo } from '../../student/learn/HlsVideo'

const FILE_BASED_TYPES: ContentType[] = ['VIDEO', 'PDF', 'SLIDE', 'DOCUMENT', 'FILE']

export function ContentPreviewModal({ content, onClose }: { content: LessonContentResponse; onClose: () => void }) {
  const isFileBased = FILE_BASED_TYPES.includes(content.contentType)

  const previewQuery = useQuery({
    queryKey: ['admin', 'lesson-contents', content.id, 'preview-url'],
    queryFn: () =>
      apiClient.get<ViewUrlResponse>(`/api/admin/lesson-contents/${content.id}/preview-url`).then((r) => r.data),
    enabled: isFileBased && content.uploadStatus === 'AVAILABLE',
  })

  const preview = previewQuery.data
  const isPdf = content.contentType === 'PDF' || content.mimeType === 'application/pdf' || content.fileName?.toLowerCase().endsWith('.pdf')
  const isImage = content.mimeType?.startsWith('image/')

  return (
    <Modal title={`Xem trước — ${content.title || content.fileName || content.contentType}`} open onClose={onClose} size="2xl">
      {content.contentType === 'TEXT' && (
        <div className="max-h-[70vh] overflow-y-auto whitespace-pre-wrap rounded-lg border border-slate-200 bg-slate-50 p-4 text-sm text-slate-800">
          {content.textContent || 'Không có nội dung văn bản.'}
        </div>
      )}

      {content.contentType === 'LINK' && (
        <div className="rounded-lg border border-slate-200 bg-slate-50 p-4 text-sm">
          <p className="mb-2 text-slate-600">Liên kết ngoài:</p>
          {content.externalUrl ? (
            <a
              href={content.externalUrl}
              target="_blank"
              rel="noreferrer"
              className="inline-flex items-center gap-1.5 font-medium text-indigo-600 hover:underline"
            >
              {content.externalUrl} <ExternalLink size={14} />
            </a>
          ) : (
            <p className="text-slate-400">Chưa có đường dẫn.</p>
          )}
        </div>
      )}

      {isFileBased && (
        <div>
          {previewQuery.isLoading && <p className="py-8 text-center text-sm text-slate-400">Đang tải liên kết xem trước...</p>}
          {previewQuery.isError && (
            <p className="rounded-lg bg-rose-50 p-4 text-sm text-rose-700">{getApiErrorMessage(previewQuery.error)}</p>
          )}
          {preview && content.contentType === 'VIDEO' && (
            preview.hlsUrl ? (
              <HlsVideo
                hlsPath={preview.hlsUrl}
                fallbackUrl={preview.viewUrl}
                subtitleUrl={preview.subtitleUrl}
                watermarkText={preview.watermarkText}
                contentId={content.id}
                onPercent={() => {}}
              />
            ) : (
              <video
                controls
                controlsList="nodownload"
                crossOrigin={preview.subtitleUrl ? 'anonymous' : undefined}
                src={preview.viewUrl}
                className="max-h-[70vh] w-full rounded-lg bg-black"
              >
                {preview.subtitleUrl && <track kind="subtitles" src={preview.subtitleUrl} srcLang="vi" label="Tiếng Việt" default />}
              </video>
            )
          )}
          {preview && content.contentType !== 'VIDEO' && isPdf && (
            <div>
              <iframe
                src={preview.viewUrl}
                title={content.title || content.fileName || 'PDF Preview'}
                className="h-[70vh] w-full rounded-lg border border-slate-200"
              />
              <div className="mt-2 flex justify-end">
                <a
                  href={preview.viewUrl}
                  target="_blank"
                  rel="noreferrer"
                  className="inline-flex items-center gap-1 text-xs font-medium text-indigo-600 hover:underline"
                >
                  Mở PDF ở tab mới <ExternalLink size={13} />
                </a>
              </div>
            </div>
          )}
          {preview && content.contentType !== 'VIDEO' && !isPdf && isImage && (
            <div className="flex justify-center rounded-lg border border-slate-200 bg-slate-50 p-4">
              <img src={preview.viewUrl} alt={content.title || content.fileName || 'Preview'} className="max-h-[65vh] rounded object-contain" />
            </div>
          )}
          {preview && content.contentType !== 'VIDEO' && !isPdf && !isImage && (
            <div className="rounded-lg border border-slate-200 bg-slate-50 p-4 text-sm">
              <p className="font-medium text-slate-800">{content.fileName}</p>
              <p className="mt-1 text-xs text-slate-500">
                Định dạng này không hỗ trợ nhúng trực tiếp trong trình duyệt. Bạn có thể mở hoặc tải về để kiểm tra.
              </p>
              <a
                href={preview.viewUrl}
                target="_blank"
                rel="noreferrer"
                className="mt-3 inline-flex items-center gap-1.5 rounded-md bg-white px-3 py-1.5 text-xs font-medium text-indigo-700 ring-1 ring-indigo-200 hover:bg-indigo-50"
              >
                Mở / Tải tệp <ExternalLink size={13} />
              </a>
            </div>
          )}
        </div>
      )}

      <div className="mt-4 flex justify-end">
        <Button type="button" variant="secondary" onClick={onClose}>
          Đóng
        </Button>
      </div>
    </Modal>
  )
}
