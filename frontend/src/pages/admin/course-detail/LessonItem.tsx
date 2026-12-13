import { useEffect, useMemo, useRef, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router-dom'
import {
  ArrowDown,
  ArrowUp,
  ChevronDown,
  ChevronRight,
  Eye,
  File as FileIcon,
  FileText,
  GripVertical,
  History,
  Link2,
  ListChecks,
  Pencil,
  Plus,
  Presentation,
  RefreshCw,
  Trash2,
  Type,
  Upload,
  Video,
  X,
} from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import {
  MULTIPART_THRESHOLD_BYTES,
  uploadMultipartWithProgress,
  uploadWithProgress,
  type UploadProgressInfo,
} from '../../../lib/uploadWithProgress'
import type {
  ContentType,
  LearningOutcomeResponse,
  LessonCompletionRuleResponse,
  LessonContentResponse,
  LessonResponse,
  UploadUrlResponse,
} from '../../../types/api'
import { Button } from '../../../components/ui/Button'
import { Input } from '../../../components/ui/Input'
import { Modal } from '../../../components/ui/Modal'
import { Tooltip } from '../../../components/ui/Tooltip'
import { ContentHistoryModal } from './ContentHistoryModal'
import { ContentPreviewModal } from './ContentPreviewModal'
import { Badge } from '../../../components/Badge'

const FILE_BASED_TYPES: ContentType[] = ['VIDEO', 'PDF', 'SLIDE', 'DOCUMENT', 'FILE']
const PDF_MAX_BYTES = 20 * 1024 * 1024
const MARKDOWN_JSON_MAX_BYTES = 5 * 1024 * 1024
const SUBTITLE_MAX_BYTES = 5 * 1024 * 1024
const VIDEO_MP4_MAX_BYTES = 2 * 1024 * 1024 * 1024
const DOCX_MAX_BYTES = 20 * 1024 * 1024
const GENERAL_FILE_MAX_BYTES = 20 * 1024 * 1024

const FILE_ACCEPT: Record<ContentType, string> = {
  TEXT: '',
  LINK: '',
  VIDEO: '.mp4,video/mp4',
  PDF: '.pdf,application/pdf',
  DOCUMENT: '.docx,.doc,.pdf',
  SLIDE: '.pdf,.ppt,.pptx',
  FILE: '.md,.json,.txt,.pdf,.docx,.csv,.xlsx,.png,.jpg,.jpeg',
}

function validateUploadError(contentType: ContentType, file: File): string | null {
  const extension = file.name.toLowerCase().split('.').pop() ?? ''
  if (contentType === 'VIDEO') {
    if (extension !== 'mp4') return 'Video chỉ hỗ trợ định dạng .mp4.'
    if (file.size > VIDEO_MP4_MAX_BYTES) return 'Video MP4 tối đa 2 GiB.'
  }
  if (contentType === 'PDF') {
    if (extension !== 'pdf') return 'Tài liệu PDF cần tệp .pdf.'
    if (file.size > PDF_MAX_BYTES) return 'Tài liệu PDF tối đa 20 MiB.'
  }
  if (contentType === 'DOCUMENT') {
    if (!['docx', 'doc', 'pdf'].includes(extension)) return 'Tài liệu chỉ hỗ trợ .docx, .doc hoặc .pdf.'
    if (file.size > DOCX_MAX_BYTES) return 'Tài liệu DOCX/PDF tối đa 20 MiB.'
  }
  if (contentType === 'SLIDE') {
    if (!['pdf', 'ppt', 'pptx'].includes(extension)) return 'Slide chỉ hỗ trợ .pdf, .ppt hoặc .pptx.'
    if (file.size > PDF_MAX_BYTES) return 'Tệp Slide tối đa 20 MiB.'
  }
  if (contentType === 'FILE') {
    if (extension === 'vtt' && file.size > MARKDOWN_JSON_MAX_BYTES) {
      return 'Phụ đề VTT tối đa 5 MiB.'
    }
    if ((extension === 'md' || extension === 'json') && file.size > MARKDOWN_JSON_MAX_BYTES) {
      return 'Tệp Markdown/JSON tối đa 5 MiB.'
    }
    if (file.size > GENERAL_FILE_MAX_BYTES) {
      return 'Tệp đính kèm tối đa 20 MiB.'
    }
  }
  return null
}

function uploadMimeType(contentType: ContentType, file: File): string {
  const extension = file.name.toLowerCase().split('.').pop()
  if (contentType === 'PDF' && extension === 'pdf') return 'application/pdf'
  if (contentType === 'VIDEO' && extension === 'mp4') return 'video/mp4'
  if (contentType === 'FILE' && extension === 'md') return 'text/markdown'
  if (contentType === 'FILE' && extension === 'json') return 'application/json'
  if ((contentType === 'FILE' || contentType === 'DOCUMENT') && extension === 'docx') return 'application/vnd.openxmlformats-officedocument.wordprocessingml.document'
  if (contentType === 'FILE' && extension === 'vtt') return 'text/vtt'
  return file.type || 'application/octet-stream'
}

function formatMb(bytes: number): string {
  return (bytes / (1024 * 1024)).toFixed(1)
}

const TYPE_LABEL: Record<ContentType, string> = {
  TEXT: 'Văn bản',
  LINK: 'Liên kết',
  VIDEO: 'Video',
  PDF: 'Tài liệu PDF',
  SLIDE: 'Slide',
  DOCUMENT: 'Tài liệu',
  FILE: 'File khác',
}

const TYPE_ICON: Record<ContentType, typeof Type> = {
  TEXT: Type,
  LINK: Link2,
  VIDEO: Video,
  PDF: FileText,
  SLIDE: Presentation,
  DOCUMENT: FileText,
  FILE: FileIcon,
}

interface ActiveUploadState extends UploadProgressInfo {
  controller: AbortController
  label: string
}

export function LessonItem({ lesson, courseId }: { lesson: LessonResponse; courseId: string }) {
  const [expanded, setExpanded] = useState(true)
  const queryClient = useQueryClient()
  const navigate = useNavigate()

  const contentsQuery = useQuery({
    queryKey: ['lessons', lesson.id, 'contents'],
    queryFn: () => apiClient.get<LessonContentResponse[]>(`/api/admin/lessons/${lesson.id}/contents`).then((r) => r.data),
    enabled: expanded,
    refetchInterval: (query) => {
      const items = query.state.data
      if (!items) return false
      const hasTranscoding = items.some(
        (c) => c.contentType === 'VIDEO' && (c.transcodeStatus === 'PENDING' || c.transcodeStatus === 'PROCESSING'),
      )
      return hasTranscoding ? 4000 : false
    },
  })

  const outcomesQuery = useQuery({
    queryKey: ['courses', courseId, 'learning-outcomes'],
    staleTime: 60_000,
    queryFn: () =>
      apiClient.get<LearningOutcomeResponse[]>(`/api/admin/courses/${courseId}/learning-outcomes`).then((r) => r.data),
  })

  const orderedContents = useMemo(
    () => [...(contentsQuery.data ?? [])].sort((a, b) => a.position - b.position),
    [contentsQuery.data],
  )

  const invalidateContents = () => {
    queryClient.invalidateQueries({ queryKey: ['lessons', lesson.id, 'contents'] })
    queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'publish-validation'] })
  }

  const [uploads, setUploads] = useState<Record<string, ActiveUploadState>>({})
  const [uploadErrors, setUploadErrors] = useState<Record<string, string>>({})
  const [historyFor, setHistoryFor] = useState<LessonContentResponse | null>(null)
  const [previewFor, setPreviewFor] = useState<LessonContentResponse | null>(null)
  const [draggedContentId, setDraggedContentId] = useState<string | null>(null)

  function clearUploadState(contentId: string) {
    setUploads((prev) => {
      const next = { ...prev }
      delete next[contentId]
      return next
    })
  }

  async function uploadFile(content: LessonContentResponse, file: File) {
    const validationError = validateUploadError(content.contentType, file)
    if (validationError) {
      setUploadErrors((prev) => ({ ...prev, [content.id]: validationError }))
      return
    }
    const controller = new AbortController()
    setUploadErrors((prev) => ({ ...prev, [content.id]: '' }))
    setUploads((prev) => ({
      ...prev,
      [content.id]: { percent: 0, loaded: 0, total: file.size, controller, label: file.name },
    }))
    try {
      const mimeType = uploadMimeType(content.contentType, file)
      if (file.size > MULTIPART_THRESHOLD_BYTES) {
        await uploadMultipartWithProgress({
          contentId: content.id,
          file,
          mimeType,
          signal: controller.signal,
          onProgress: (info) => {
            setUploads((prev) => {
              const cur = prev[content.id]
              if (!cur) return prev
              return { ...prev, [content.id]: { ...cur, ...info } }
            })
          },
        })
      } else {
        const { data } = await apiClient.post<UploadUrlResponse>(`/api/admin/lesson-contents/${content.id}/upload-url`, {
          fileName: file.name,
          mimeType,
          fileSize: file.size,
        })
        await uploadWithProgress(
          data.uploadUrl,
          file,
          mimeType,
          (info) => {
            setUploads((prev) => {
              const cur = prev[content.id]
              if (!cur) return prev
              return { ...prev, [content.id]: { ...cur, ...info } }
            })
          },
          controller.signal,
        )
        await apiClient.post(`/api/admin/lesson-contents/${content.id}/complete-upload`, { fileSize: file.size })
      }
      invalidateContents()
    } catch (err) {
      if (err instanceof Error && err.name === 'AbortError') {
        setUploadErrors((prev) => ({ ...prev, [content.id]: 'Đã hủy tải lên.' }))
      } else {
        setUploadErrors((prev) => ({
          ...prev,
          [content.id]: err instanceof Error && !('isAxiosError' in err) ? err.message : getApiErrorMessage(err),
        }))
      }
    } finally {
      clearUploadState(content.id)
    }
  }

  async function uploadSubtitle(content: LessonContentResponse, subFile: File) {
    const ext = subFile.name.toLowerCase().split('.').pop()
    if (ext !== 'vtt' && ext !== 'srt') {
      setUploadErrors((prev) => ({ ...prev, [content.id]: 'Phụ đề chỉ hỗ trợ tệp .vtt hoặc .srt.' }))
      return
    }
    if (subFile.size > SUBTITLE_MAX_BYTES) {
      setUploadErrors((prev) => ({ ...prev, [content.id]: 'Phụ đề tối đa 5 MiB.' }))
      return
    }
    const controller = new AbortController()
    setUploadErrors((prev) => ({ ...prev, [content.id]: '' }))
    setUploads((prev) => ({
      ...prev,
      [content.id]: { percent: 0, loaded: 0, total: subFile.size, controller, label: `Phụ đề: ${subFile.name}` },
    }))
    try {
      const mimeType = ext === 'vtt' ? 'text/vtt' : 'text/plain'
      const { data } = await apiClient.post<UploadUrlResponse>(`/api/admin/lesson-contents/${content.id}/subtitle/upload-url`, {
        fileName: subFile.name,
        mimeType,
        fileSize: subFile.size,
      })
      await uploadWithProgress(
        data.uploadUrl,
        subFile,
        mimeType,
        (info) => {
          setUploads((prev) => {
            const cur = prev[content.id]
            if (!cur) return prev
            return { ...prev, [content.id]: { ...cur, ...info } }
          })
        },
        controller.signal,
      )
      await apiClient.post(`/api/admin/lesson-contents/${content.id}/subtitle/complete-upload`, {
        objectKey: data.objectKey,
        fileName: subFile.name,
        fileSize: subFile.size,
      })
      invalidateContents()
    } catch (err) {
      if (err instanceof Error && err.name === 'AbortError') {
        setUploadErrors((prev) => ({ ...prev, [content.id]: 'Đã hủy tải phụ đề.' }))
      } else {
        setUploadErrors((prev) => ({
          ...prev,
          [content.id]: err instanceof Error && !('isAxiosError' in err) ? err.message : getApiErrorMessage(err),
        }))
      }
    } finally {
      clearUploadState(content.id)
    }
  }

  async function deleteSubtitle(contentId: string) {
    try {
      await apiClient.delete(`/api/admin/lesson-contents/${contentId}/subtitle`)
      invalidateContents()
    } catch (err) {
      setUploadErrors((prev) => ({ ...prev, [contentId]: getApiErrorMessage(err) }))
    }
  }

  // --- Add / edit content modal ---
  const [editing, setEditing] = useState<LessonContentResponse | 'new' | null>(null)
  const [contentType, setContentType] = useState<ContentType>('TEXT')
  const [title, setTitle] = useState('')
  const [textContent, setTextContent] = useState('')
  const [externalUrl, setExternalUrl] = useState('')
  const [learningOutcomeId, setLearningOutcomeId] = useState('')
  const [file, setFile] = useState<File | null>(null)
  const [formError, setFormError] = useState<string | null>(null)
  const fileInputRef = useRef<HTMLInputElement>(null)

  function openCreate() {
    setEditing('new')
    setContentType('TEXT')
    setTitle('')
    setTextContent('')
    setExternalUrl('')
    setLearningOutcomeId('')
    setFile(null)
    setFormError(null)
  }

  function openEdit(content: LessonContentResponse) {
    setEditing(content)
    setContentType(content.contentType)
    setTitle(content.title ?? '')
    setTextContent(content.textContent ?? '')
    setExternalUrl(content.externalUrl ?? '')
    setLearningOutcomeId(content.learningOutcomeId ?? '')
    setFile(null)
    setFormError(null)
  }

  const nextPosition = orderedContents.length

  const createMutation = useMutation({
    mutationFn: () =>
      apiClient.post<LessonContentResponse>(`/api/admin/lessons/${lesson.id}/contents`, {
        contentType,
        title: title || null,
        position: nextPosition,
        textContent: contentType === 'TEXT' ? textContent : null,
        externalUrl: contentType === 'LINK' ? externalUrl : null,
        learningOutcomeId: learningOutcomeId || null,
      }),
    onSuccess: (res) => {
      invalidateContents()
      setEditing(null)
      if (FILE_BASED_TYPES.includes(contentType) && file) {
        uploadFile(res.data, file)
      }
    },
    onError: (err) => setFormError(getApiErrorMessage(err)),
  })

  const updateMutation = useMutation({
    mutationFn: (content: LessonContentResponse) =>
      apiClient.patch(`/api/admin/lesson-contents/${content.id}`, {
        title: title || null,
        position: content.position,
        textContent: content.contentType === 'TEXT' ? textContent : null,
        externalUrl: content.contentType === 'LINK' ? externalUrl : null,
        learningOutcomeId: learningOutcomeId || null,
      }),
    onSuccess: () => {
      invalidateContents()
      setEditing(null)
    },
    onError: (err) => setFormError(getApiErrorMessage(err)),
  })

  const deleteMutation = useMutation({
    mutationFn: (contentId: string) => apiClient.delete(`/api/admin/lesson-contents/${contentId}`),
    onSuccess: invalidateContents,
    onError: (err) => window.alert(getApiErrorMessage(err)),
  })

  const reorderMutation = useMutation({
    mutationFn: (orderedIds: string[]) =>
      apiClient.patch(`/api/admin/lessons/${lesson.id}/contents/reorder`, { orderedIds }),
    onSuccess: invalidateContents,
    onError: (err) => window.alert(getApiErrorMessage(err)),
  })

  function moveContent(index: number, delta: -1 | 1) {
    const nextIndex = index + delta
    if (nextIndex < 0 || nextIndex >= orderedContents.length) return
    const next = [...orderedContents]
    const [moved] = next.splice(index, 1)
    next.splice(nextIndex, 0, moved)
    reorderMutation.mutate(next.map((c) => c.id))
  }

  function handleContentDrop(targetId: string) {
    if (!draggedContentId || draggedContentId === targetId) {
      setDraggedContentId(null)
      return
    }
    const fromIdx = orderedContents.findIndex((c) => c.id === draggedContentId)
    const toIdx = orderedContents.findIndex((c) => c.id === targetId)
    setDraggedContentId(null)
    if (fromIdx < 0 || toIdx < 0) return
    const next = [...orderedContents]
    const [moved] = next.splice(fromIdx, 1)
    next.splice(toIdx, 0, moved)
    reorderMutation.mutate(next.map((c) => c.id))
  }

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    if (editing === 'new' && file) {
      const validationError = validateUploadError(contentType, file)
      if (validationError) {
        setFormError(validationError)
        return
      }
    }
    if (editing === 'new') createMutation.mutate()
    else if (editing) updateMutation.mutate(editing)
  }

  const saving = createMutation.isPending || updateMutation.isPending

  // --- Completion rule modal ---
  const [ruleOpen, setRuleOpen] = useState(false)
  const [minimumTimeSeconds, setMinimumTimeSeconds] = useState(0)
  const [minVideoPercentage, setMinVideoPercentage] = useState(80)
  const [requireQuiz, setRequireQuiz] = useState(false)
  const [requireAssignment, setRequireAssignment] = useState(false)
  const [requireDocRead, setRequireDocRead] = useState(false)
  const [ruleError, setRuleError] = useState<string | null>(null)

  const ruleQuery = useQuery({
    queryKey: ['lessons', lesson.id, 'completion-rule'],
    queryFn: () => apiClient.get<LessonCompletionRuleResponse>(`/api/admin/lessons/${lesson.id}/completion-rule`).then((r) => r.data),
    enabled: ruleOpen,
  })

  useEffect(() => {
    if (ruleQuery.data) {
      setMinimumTimeSeconds(ruleQuery.data.minimumTimeSeconds)
      setMinVideoPercentage(ruleQuery.data.minVideoPercentage)
      setRequireQuiz(ruleQuery.data.requireQuiz)
      setRequireAssignment(ruleQuery.data.requireAssignment)
      setRequireDocRead(ruleQuery.data.requireDocRead ?? false)
    }
  }, [ruleQuery.data])

  const saveRuleMutation = useMutation({
    mutationFn: () =>
      apiClient.put(`/api/admin/lessons/${lesson.id}/completion-rule`, {
        minimumTimeSeconds,
        minVideoPercentage,
        requireQuiz,
        requireAssignment,
        requireDocRead,
      }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['lessons', lesson.id, 'completion-rule'] })
      setRuleOpen(false)
    },
    onError: (err) => setRuleError(getApiErrorMessage(err)),
  })

  const deleteRuleMutation = useMutation({
    mutationFn: () => apiClient.delete(`/api/admin/lessons/${lesson.id}/completion-rule`),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['lessons', lesson.id, 'completion-rule'] })
      setRuleOpen(false)
    },
    onError: (err) => setRuleError(getApiErrorMessage(err)),
  })

  return (
    <div className="border-t border-slate-200">
      <div className="flex flex-wrap items-center justify-between gap-1">
        <button
          onClick={() => setExpanded((v) => !v)}
          className="flex flex-1 items-center gap-2 px-3 py-2 text-left text-xs text-slate-500 hover:bg-slate-100"
        >
          {expanded ? <ChevronDown size={12} /> : <ChevronRight size={12} />}
          Nội dung ({orderedContents.length})
        </button>
        <div className="flex items-center gap-1 pr-2">
          <Tooltip content="Tạo quiz gắn với bài học này">
            <button
              type="button"
              onClick={() => navigate(`?tab=quizzes&lessonId=${lesson.id}`)}
              className="rounded border border-indigo-200 bg-indigo-50/70 px-2 py-1 text-[11px] font-medium text-indigo-700 hover:bg-indigo-100"
            >
              + Quiz
            </button>
          </Tooltip>
          <Tooltip content="Tạo bài tập gắn với bài học này">
            <button
              type="button"
              onClick={() => navigate(`?tab=assignments&lessonId=${lesson.id}`)}
              className="rounded border border-emerald-200 bg-emerald-50/70 px-2 py-1 text-[11px] font-medium text-emerald-700 hover:bg-emerald-100"
            >
              + Bài tập
            </button>
          </Tooltip>
          <button
            onClick={() => {
              setRuleError(null)
              setRuleOpen(true)
            }}
            className="flex items-center gap-1 px-2 py-2 text-xs text-slate-400 hover:text-slate-700"
          >
            <ListChecks size={12} /> Điều kiện hoàn thành
          </button>
        </div>
      </div>

      {expanded && (
        <div className="space-y-1.5 px-3 pb-2">
          {orderedContents.map((content, idx) => {
            const Icon = TYPE_ICON[content.contentType]
            const isFileBased = FILE_BASED_TYPES.includes(content.contentType)
            const activeUpload = uploads[content.id]
            const isUploading = Boolean(activeUpload)
            const uploadError = uploadErrors[content.id]
            const canPreview = !isFileBased || content.uploadStatus === 'AVAILABLE'
            return (
              <div
                key={content.id}
                draggable
                onDragStart={(e) => {
                  e.stopPropagation()
                  setDraggedContentId(content.id)
                }}
                onDragOver={(e) => e.preventDefault()}
                onDrop={(e) => {
                  e.stopPropagation()
                  handleContentDrop(content.id)
                }}
                onDragEnd={() => setDraggedContentId(null)}
                className={`rounded border bg-white px-3 py-2 text-sm transition ${
                  draggedContentId === content.id ? 'border-indigo-400 opacity-70' : 'border-slate-200'
                }`}
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="flex flex-wrap items-center gap-2 text-slate-700">
                    <Tooltip content="Kéo để sắp xếp">
                      <span className="cursor-grab text-slate-300 hover:text-slate-500">
                        <GripVertical size={13} />
                      </span>
                    </Tooltip>
                    <Icon size={14} className="text-slate-400" />
                    {content.title && <span className="font-medium">{content.title}</span>}
                    <span className={content.title ? 'text-xs text-slate-400' : 'font-medium text-slate-700'}>{TYPE_LABEL[content.contentType]}</span>
                    {content.learningOutcomeCode && (
                      <span className="rounded bg-indigo-50 px-1.5 py-0.5 font-mono text-[10px] font-semibold text-indigo-700">
                        {content.learningOutcomeCode}
                      </span>
                    )}
                    {isFileBased && <Badge status={content.uploadStatus} />}
                    {content.contentType === 'VIDEO' && content.transcodeStatus && (
                      <Tooltip content="Chuyển mã sang HLS để phát thích ứng theo đường truyền">
                        <span className={`rounded-full px-2 py-0.5 text-[10px] font-semibold ${content.transcodeStatus === 'READY' ? 'bg-emerald-100 text-emerald-700' : content.transcodeStatus === 'FAILED' ? 'bg-red-100 text-red-700' : 'bg-amber-100 text-amber-700'}`}>
                          {{ PENDING: 'HLS: chờ', PROCESSING: 'HLS: đang chuyển mã', READY: 'HLS sẵn sàng', FAILED: 'HLS lỗi' }[content.transcodeStatus]}
                        </span>
                      </Tooltip>
                    )}
                    {content.contentType === 'VIDEO' && content.transcodeStatus === 'FAILED' && (
                      <button
                        className="text-[11px] text-blue-600 hover:underline"
                        onClick={() => apiClient.post(`/api/admin/lesson-contents/${content.id}/transcode`).then(() => invalidateContents())}
                      >
                        Thử lại
                      </button>
                    )}
                  </div>
                  <div className="flex items-center gap-1">
                    {canPreview && (
                      <Tooltip content="Xem trước nội dung">
                        <button
                          type="button"
                          onClick={() => setPreviewFor(content)}
                          className="inline-flex items-center gap-1 rounded border border-slate-200 px-1.5 py-0.5 text-xs text-slate-600 hover:bg-slate-50"
                        >
                          <Eye size={12} /> Xem trước
                        </button>
                      </Tooltip>
                    )}
                    <button
                      type="button"
                      disabled={idx === 0 || reorderMutation.isPending}
                      onClick={() => moveContent(idx, -1)}
                      className="p-1 text-slate-400 hover:text-slate-700 disabled:opacity-30"
                      aria-label="Chuyển nội dung lên"
                    >
                      <ArrowUp size={12} />
                    </button>
                    <button
                      type="button"
                      disabled={idx === orderedContents.length - 1 || reorderMutation.isPending}
                      onClick={() => moveContent(idx, 1)}
                      className="p-1 text-slate-400 hover:text-slate-700 disabled:opacity-30"
                      aria-label="Chuyển nội dung xuống"
                    >
                      <ArrowDown size={12} />
                    </button>
                    <Tooltip content="Lịch sử chỉnh sửa">
                      <button onClick={() => setHistoryFor(content)} className="p-1 text-slate-400 hover:text-slate-700" aria-label="Lịch sử">
                        <History size={13} />
                      </button>
                    </Tooltip>
                    <button onClick={() => openEdit(content)} className="p-1 text-slate-400 hover:text-slate-700" aria-label="Sửa">
                      <Pencil size={13} />
                    </button>
                    <button
                      onClick={() => deleteMutation.mutate(content.id)}
                      className="p-1 text-slate-400 hover:text-red-600"
                      aria-label="Xóa"
                    >
                      <Trash2 size={13} />
                    </button>
                  </div>
                </div>

                {content.contentType === 'LINK' && content.externalUrl && (
                  <a href={content.externalUrl} target="_blank" rel="noreferrer" className="mt-1 block truncate text-xs text-blue-600 hover:underline">
                    {content.externalUrl}
                  </a>
                )}

                {isFileBased && content.uploadStatus === 'AVAILABLE' && (
                  <div className="mt-1.5 flex flex-wrap items-center gap-3 text-xs text-slate-500">
                    <span className="text-slate-400">
                      {content.fileName} · {content.fileSize ? `${Math.round(content.fileSize / 1024)} KB` : ''}
                    </span>
                    <label className="inline-flex cursor-pointer items-center gap-1 rounded border border-indigo-200 bg-indigo-50/70 px-2 py-0.5 text-xs font-medium text-indigo-700 hover:bg-indigo-100">
                      <RefreshCw size={11} /> Thay file
                      <input
                        type="file"
                        accept={FILE_ACCEPT[content.contentType]}
                        className="hidden"
                        disabled={isUploading}
                        onChange={(e) => {
                          const f = e.target.files?.[0]
                          if (f) uploadFile(content, f)
                          e.target.value = ''
                        }}
                      />
                    </label>
                  </div>
                )}

                {content.contentType === 'VIDEO' && (
                  <div className="mt-1.5 flex flex-wrap items-center gap-2 text-xs text-slate-500">
                    {content.vttFileName ? (
                      <>
                        <span>Phụ đề: <strong className="text-slate-700">{content.vttFileName}</strong></span>
                        <button
                          type="button"
                          onClick={() => deleteSubtitle(content.id)}
                          className="text-red-600 hover:underline"
                        >
                          Xóa phụ đề
                        </button>
                      </>
                    ) : (
                      <span>Chưa có phụ đề</span>
                    )}
                    <label className="cursor-pointer text-indigo-600 hover:underline">
                      {content.vttFileName ? 'Thay phụ đề (.vtt/.srt)' : '+ Tải phụ đề (.vtt/.srt ≤ 5MB)'}
                      <input
                        type="file"
                        accept=".vtt,.srt"
                        className="hidden"
                        disabled={isUploading}
                        onChange={(e) => {
                          const f = e.target.files?.[0]
                          if (f) uploadSubtitle(content, f)
                          e.target.value = ''
                        }}
                      />
                    </label>
                  </div>
                )}

                {isFileBased && content.uploadStatus !== 'AVAILABLE' && (
                  <div className="mt-2 flex items-center gap-2">
                    <label className="inline-flex cursor-pointer items-center gap-1 rounded border border-dashed border-slate-300 px-2 py-1 text-xs text-slate-500 hover:border-slate-400">
                      <Upload size={12} />
                      {isUploading ? 'Đang tải lên...' : 'Chọn & tải file lên'}
                      <input
                        type="file"
                        accept={FILE_ACCEPT[content.contentType]}
                        className="hidden"
                        disabled={isUploading}
                        onChange={(e) => {
                          const f = e.target.files?.[0]
                          if (f) uploadFile(content, f)
                          e.target.value = ''
                        }}
                      />
                    </label>
                  </div>
                )}

                {activeUpload && (
                  <div className="mt-2 rounded border border-indigo-100 bg-indigo-50/50 p-2">
                    <div className="mb-1 flex items-center justify-between text-xs text-slate-700">
                      <span className="truncate font-medium">{activeUpload.label}</span>
                      <div className="flex items-center gap-2 shrink-0">
                        <span>
                          {formatMb(activeUpload.loaded)} / {formatMb(activeUpload.total)} MB ({activeUpload.percent}%)
                          {activeUpload.totalParts && activeUpload.totalParts > 1
                            ? ` · Phần ${activeUpload.completedParts ?? 0}/${activeUpload.totalParts}`
                            : ''}
                        </span>
                        <button
                          type="button"
                          onClick={() => activeUpload.controller.abort()}
                          className="inline-flex items-center gap-0.5 text-rose-600 hover:underline"
                        >
                          <X size={12} /> Hủy
                        </button>
                      </div>
                    </div>
                    <div className="h-1.5 w-full overflow-hidden rounded-full bg-slate-200">
                      <div
                        className="h-full bg-indigo-600 transition-all duration-150"
                        style={{ width: `${activeUpload.percent}%` }}
                      />
                    </div>
                  </div>
                )}

                {uploadError && <p className="mt-1 text-xs text-red-600">{uploadError}</p>}
              </div>
            )
          })}

          <Button size="sm" variant="secondary" onClick={openCreate}>
            <Plus size={14} /> Thêm nội dung
          </Button>
        </div>
      )}

      <Modal title={editing === 'new' ? 'Thêm nội dung' : 'Sửa nội dung'} open={editing !== null} onClose={() => setEditing(null)}>
        <form onSubmit={handleSubmit}>
          {editing === 'new' && (
            <>
              <label className="mb-1 block text-sm font-medium text-slate-700">Loại nội dung</label>
              <select
                value={contentType}
                onChange={(e) => {
                  setContentType(e.target.value as ContentType)
                  setFile(null)
                }}
                className="mb-4 h-10 w-full rounded-md border border-slate-300 px-3 text-sm"
              >
                {Object.entries(TYPE_LABEL).map(([value, label]) => (
                  <option key={value} value={value}>
                    {label}
                  </option>
                ))}
              </select>
            </>
          )}

          <label className="mb-1 block text-sm font-medium text-slate-700">Tiêu đề (tùy chọn)</label>
          <Input value={title} onChange={(e) => setTitle(e.target.value)} className="mb-4" />

          <label className="mb-1 block text-sm font-medium text-slate-700">Gắn chuẩn đầu ra (LO, tùy chọn)</label>
          <select
            value={learningOutcomeId}
            onChange={(e) => setLearningOutcomeId(e.target.value)}
            className="mb-4 h-10 w-full rounded-md border border-slate-300 px-3 text-sm"
          >
            <option value="">— Không gắn chuẩn đầu ra —</option>
            {outcomesQuery.data?.map((lo) => (
              <option key={lo.id} value={lo.id}>
                {lo.code} — {lo.title}
              </option>
            ))}
          </select>

          {contentType === 'TEXT' && (
            <>
              <label className="mb-1 block text-sm font-medium text-slate-700">Nội dung văn bản (hỗ trợ Markdown)</label>
              <textarea
                required
                value={textContent}
                onChange={(e) => setTextContent(e.target.value)}
                rows={12}
                className="mb-1 w-full rounded-md border border-slate-300 px-3 py-2 font-mono text-sm"
              />
              <p className="mb-4 text-xs text-slate-400">
                Dùng <code>## Tiêu đề</code> (tạo mục lục "Trên trang này"), <code>**đậm**</code>, <code>- danh sách</code>, <code>```code```</code>, bảng <code>| a | b |</code>,
                và hộp chú ý <code>&gt; [!NOTE]</code> / <code>[!TIP]</code> / <code>[!WARNING]</code>.
              </p>
            </>
          )}

          {contentType === 'LINK' && (
            <>
              <label className="mb-1 block text-sm font-medium text-slate-700">Đường dẫn (URL)</label>
              <Input
                required
                type="url"
                value={externalUrl}
                onChange={(e) => setExternalUrl(e.target.value)}
                placeholder="https://..."
                className="mb-4"
              />
            </>
          )}

          {editing === 'new' && FILE_BASED_TYPES.includes(contentType) && (
            <>
              <label className="mb-1 block text-sm font-medium text-slate-700">Chọn file ({TYPE_LABEL[contentType]})</label>
              <input
                ref={fileInputRef}
                type="file"
                accept={FILE_ACCEPT[contentType]}
                onChange={(e) => setFile(e.target.files?.[0] ?? null)}
                className="mb-4 block w-full text-sm"
              />
              <p className="mb-4 text-xs text-slate-400">
                Video MP4 tối đa 2 GiB · PDF/DOCX/Slide tối đa 20 MiB · Markdown/JSON tối đa 5 MiB.
              </p>
            </>
          )}

          {formError && <p className="mb-4 text-sm text-red-600">{formError}</p>}

          <div className="flex justify-end gap-2">
            <Button type="button" variant="secondary" onClick={() => setEditing(null)}>
              Hủy
            </Button>
            <Button type="submit" disabled={saving}>
              {saving ? 'Đang lưu...' : 'Lưu'}
            </Button>
          </div>
        </form>
      </Modal>

      <Modal title="Điều kiện hoàn thành bài học" open={ruleOpen} onClose={() => setRuleOpen(false)}>
        {ruleQuery.isLoading ? (
          <p className="text-sm text-slate-400">Đang tải...</p>
        ) : (
          <div>
            <p className="mb-4 text-xs text-slate-500">
              Học sinh chỉ có thể đánh dấu bài học này "hoàn thành" khi đáp ứng đủ các điều kiện dưới đây. Để trống/0 nghĩa
              là không yêu cầu.
            </p>

            <label className="mb-1 block text-sm font-medium text-slate-700">Thời gian học tối thiểu (giây)</label>
            <Input
              type="number"
              min={0}
              value={minimumTimeSeconds}
              onChange={(e) => setMinimumTimeSeconds(Number(e.target.value))}
              className="mb-4"
            />

            <label className="mb-1 block text-sm font-medium text-slate-700">
              % video tối thiểu đã xem
            </label>
            <Input
              type="number"
              min={0}
              max={100}
              value={minVideoPercentage}
              onChange={(e) => setMinVideoPercentage(Number(e.target.value))}
              className="mb-4"
            />

            <label className="mb-3 flex items-center gap-2 text-sm text-slate-700">
              <input type="checkbox" checked={requireQuiz} onChange={(e) => setRequireQuiz(e.target.checked)} />
              Bắt buộc đã làm quiz gắn với bài học này
            </label>
            <label className="mb-3 flex items-center gap-2 text-sm text-slate-700">
              <input type="checkbox" checked={requireAssignment} onChange={(e) => setRequireAssignment(e.target.checked)} />
              Bắt buộc đã nộp bài tập gắn với bài học này
            </label>
            <label className="mb-4 flex items-center gap-2 text-sm text-slate-700">
              <input type="checkbox" checked={requireDocRead} onChange={(e) => setRequireDocRead(e.target.checked)} />
              Bắt buộc học sinh xác nhận đã đọc tài liệu
            </label>

            <p className="mb-4 text-xs text-slate-400">
              Áp dụng cho video HLS/MP4/YouTube gắn trong bài học; học sinh cần xem đạt ngưỡng % mới có thể hoàn thành.
            </p>

            {ruleError && <p className="mb-4 text-sm text-red-600">{ruleError}</p>}

            <div className="flex justify-between gap-2">
              {ruleQuery.data?.configured ? (
                <Button type="button" variant="danger" disabled={deleteRuleMutation.isPending} onClick={() => deleteRuleMutation.mutate()}>
                  Xóa điều kiện
                </Button>
              ) : (
                <span />
              )}
              <div className="flex gap-2">
                <Button type="button" variant="secondary" onClick={() => setRuleOpen(false)}>
                  Hủy
                </Button>
                <Button type="button" disabled={saveRuleMutation.isPending} onClick={() => saveRuleMutation.mutate()}>
                  {saveRuleMutation.isPending ? 'Đang lưu...' : 'Lưu'}
                </Button>
              </div>
            </div>
          </div>
        )}
      </Modal>
      {historyFor && <ContentHistoryModal contentId={historyFor.id} title={historyFor.title || 'Nội dung'} onClose={() => setHistoryFor(null)} />}
      {previewFor && <ContentPreviewModal content={previewFor} onClose={() => setPreviewFor(null)} />}
    </div>
  )
}
