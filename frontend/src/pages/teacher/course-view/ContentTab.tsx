import { useState, type FormEvent } from 'react'
import { useMutation } from '@tanstack/react-query'
import {
  ChevronDown,
  ChevronRight,
  File as FileIcon,
  FileText,
  Flag,
  Link2,
  Loader2,
  Presentation,
  Type,
  Video,
} from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import type {
  ContentFlagCategory,
  ContentFlagResponse,
  ContentFlagTargetType,
  ContentItem,
  ContentLesson,
  ContentType,
  CourseContentResponse,
  ViewUrlResponse,
} from '../../../types/api'
import { Button } from '../../../components/ui/Button'
import { Modal } from '../../../components/ui/Modal'
import { CourseQaTab } from '../../../components/CourseQaTab'

const FLAG_CATEGORIES: { value: ContentFlagCategory; label: string }[] = [
  { value: 'CONTENT_ERROR', label: 'Lỗi nội dung học liệu' },
  { value: 'RUBRIC_ISSUE', label: 'Lỗi Rubric / Tiêu chí chấm điểm' },
  { value: 'BROKEN_MEDIA', label: 'Lỗi video / tài liệu hỏng' },
  { value: 'OTHER', label: 'Khác' },
]

interface FlagTarget {
  targetType: ContentFlagTargetType
  targetId: string
  label: string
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

function ContentView({ content, onFlag }: { content: ContentItem; onFlag: (target: FlagTarget) => void }) {
  const [opening, setOpening] = useState(false)
  const Icon = TYPE_ICON[content.contentType]

  async function openFile() {
    setOpening(true)
    try {
      const { data } = await apiClient.get<ViewUrlResponse>(`/api/lesson-contents/${content.id}/view-url`)
      window.open(data.viewUrl, '_blank', 'noopener')
    } finally {
      setOpening(false)
    }
  }

  return (
    <div className="rounded-md border border-slate-200 bg-white p-4">
      <div className="mb-2 flex items-center justify-between gap-2">
        <div className="flex items-center gap-2 text-sm font-medium text-slate-800">
          <Icon size={16} className="text-slate-400" />
          {content.title || 'Nội dung'}
        </div>
        <button
          type="button"
          onClick={() =>
            onFlag({
              targetType: 'LESSON_CONTENT',
              targetId: content.id,
              label: content.title || content.fileName || 'Nội dung bài học',
            })
          }
          className="inline-flex items-center gap-1 rounded-md border border-amber-200 bg-amber-50 px-2 py-1 text-xs font-medium text-amber-800 hover:bg-amber-100"
        >
          <Flag size={12} /> Báo lỗi nội dung / Rubric
        </button>
      </div>
      {content.contentType === 'TEXT' && <p className="whitespace-pre-wrap text-sm text-slate-600">{content.textContent}</p>}
      {content.contentType === 'LINK' && content.externalUrl && (
        <a href={content.externalUrl} target="_blank" rel="noreferrer" className="text-sm text-blue-600 hover:underline">
          {content.externalUrl}
        </a>
      )}
      {content.contentType === 'VIDEO' && (
        <p className="text-xs text-slate-500">
          Video được phát qua trình phát HLS trong giao diện học tập ({content.fileName ?? 'HLS stream'}).
        </p>
      )}
      {content.contentType !== 'TEXT' && content.contentType !== 'LINK' && content.contentType !== 'VIDEO' && (
        content.uploadStatus === 'AVAILABLE' ? (
          <Button size="sm" variant="secondary" disabled={opening} onClick={openFile}>
            {opening ? <Loader2 size={14} className="animate-spin" /> : null}
            Xem / Tải xuống {content.fileName ? `(${content.fileName})` : ''}
          </Button>
        ) : (
          <p className="text-xs text-slate-400">Nội dung đang được chuẩn bị...</p>
        )
      )}
    </div>
  )
}

function LessonPanel({
  courseId,
  lesson,
  onFlag,
}: {
  courseId: string
  lesson: ContentLesson
  onFlag: (target: FlagTarget) => void
}) {
  return (
    <div>
      <div className="mb-1 flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-lg font-semibold text-slate-900">{lesson.title}</h2>
        <Button
          type="button"
          size="sm"
          variant="secondary"
          onClick={() => onFlag({ targetType: 'LESSON', targetId: lesson.id, label: lesson.title })}
        >
          <Flag size={13} /> Báo lỗi nội dung / Rubric
        </Button>
      </div>
      {lesson.description && <p className="mb-4 text-sm text-slate-500">{lesson.description}</p>}
      <div className="space-y-3">
        {lesson.contents.map((content) => (
          <ContentView key={content.id} content={content} onFlag={onFlag} />
        ))}
        {lesson.contents.length === 0 && <p className="text-sm text-slate-400">Chưa có nội dung.</p>}
      </div>

      <div className="mt-6">
        <h3 className="mb-2 text-sm font-semibold text-slate-700">Hỏi đáp về bài học này</h3>
        <CourseQaTab courseId={courseId} lessonId={lesson.id} compact />
      </div>
    </div>
  )
}

export function ContentTab({ content }: { content: CourseContentResponse }) {
  const allLessons = content.modules.flatMap((m) => m.lessons)
  const [selectedLessonId, setSelectedLessonId] = useState<string | null>(allLessons[0]?.id ?? null)
  const [expandedModules, setExpandedModules] = useState<Set<string>>(new Set(content.modules.map((m) => m.id)))
  const [flagTarget, setFlagTarget] = useState<FlagTarget | null>(null)
  const [targetType, setTargetType] = useState<ContentFlagTargetType>('LESSON')
  const [category, setCategory] = useState<ContentFlagCategory>('CONTENT_ERROR')
  const [description, setDescription] = useState('')
  const [flagError, setFlagError] = useState<string | null>(null)
  const [flagSuccess, setFlagSuccess] = useState<string | null>(null)

  const flagMutation = useMutation({
    mutationFn: () => {
      if (!flagTarget) throw new Error('Thiếu đối tượng báo lỗi')
      return apiClient.post<ContentFlagResponse>(`/api/instructors/courses/${content.courseId}/content-flags`, {
        targetType,
        targetId: flagTarget.targetId,
        category,
        description: description.trim(),
      })
    },
    onSuccess: () => {
      setFlagTarget(null)
      setDescription('')
      setFlagError(null)
      setFlagSuccess('Đã gửi báo lỗi nội dung cho Admin xử lý.')
    },
    onError: (err) => setFlagError(getApiErrorMessage(err)),
  })

  function openFlagModal(target: FlagTarget) {
    setFlagTarget(target)
    setTargetType(target.targetType)
    setCategory('CONTENT_ERROR')
    setDescription('')
    setFlagError(null)
    setFlagSuccess(null)
  }

  function handleFlagSubmit(e: FormEvent) {
    e.preventDefault()
    if (!description.trim()) return
    flagMutation.mutate()
  }

  function toggleModule(id: string) {
    setExpandedModules((prev) => {
      const next = new Set(prev)
      if (next.has(id)) next.delete(id)
      else next.add(id)
      return next
    })
  }

  const selectedLesson = allLessons.find((l) => l.id === selectedLessonId) ?? null

  return (
    <div className="space-y-4">
      {flagSuccess && (
        <div className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-2 text-sm text-emerald-800">
          {flagSuccess}
        </div>
      )}
      <div className="grid grid-cols-1 gap-6 md:grid-cols-[280px_1fr]">
        <div className="space-y-2">
          {content.modules.map((module) => (
            <div key={module.id} className="rounded-lg border border-slate-200 bg-white">
              <button
                onClick={() => toggleModule(module.id)}
                className="flex w-full items-center gap-2 px-3 py-2 text-left text-sm font-medium text-slate-800"
              >
                {expandedModules.has(module.id) ? <ChevronDown size={14} /> : <ChevronRight size={14} />}
                {module.title}
              </button>
              {expandedModules.has(module.id) && (
                <div className="border-t border-slate-100 py-1">
                  {module.lessons.map((lesson) => (
                    <button
                      key={lesson.id}
                      onClick={() => setSelectedLessonId(lesson.id)}
                      className={`flex w-full items-center px-3 py-2 text-left text-sm ${
                        lesson.id === selectedLessonId ? 'bg-slate-100 font-medium text-slate-900' : 'text-slate-600 hover:bg-slate-50'
                      }`}
                    >
                      {lesson.title}
                    </button>
                  ))}
                </div>
              )}
            </div>
          ))}
          {content.modules.length === 0 && <p className="text-sm text-slate-400">Khóa học chưa có nội dung.</p>}
        </div>

        <div>
          {selectedLesson ? (
            <LessonPanel courseId={content.courseId} lesson={selectedLesson} onFlag={openFlagModal} />
          ) : (
            <p className="text-slate-400">Chọn một bài học.</p>
          )}
        </div>
      </div>

      <Modal title="Báo lỗi nội dung / Rubric" open={flagTarget !== null} onClose={() => setFlagTarget(null)}>
        <form onSubmit={handleFlagSubmit} className="space-y-3">
          {flagTarget && (
            <div className="rounded-md bg-slate-50 px-3 py-2 text-xs text-slate-600">
              Đối tượng: <strong className="text-slate-900">{flagTarget.label}</strong>
            </div>
          )}
          <div>
            <label htmlFor="flag-target-type" className="mb-1 block text-xs font-medium text-slate-700">
              Phạm vi báo lỗi
            </label>
            <select
              id="flag-target-type"
              value={targetType}
              onChange={(e) => setTargetType(e.target.value as ContentFlagTargetType)}
              className="h-9 w-full rounded-md border border-slate-300 bg-white px-2.5 text-sm"
            >
              <option value="LESSON">Bài học</option>
              <option value="LESSON_CONTENT">Tài liệu / Video</option>
              <option value="QUIZ">Bài kiểm tra</option>
              <option value="ASSIGNMENT">Bài tập</option>
              <option value="RUBRIC">Tiêu chí Rubric</option>
              <option value="QA">Hỏi đáp Q&amp;A</option>
            </select>
          </div>
          <div>
            <label htmlFor="flag-category" className="mb-1 block text-xs font-medium text-slate-700">
              Loại vấn đề
            </label>
            <select
              id="flag-category"
              value={category}
              onChange={(e) => setCategory(e.target.value as ContentFlagCategory)}
              className="h-9 w-full rounded-md border border-slate-300 bg-white px-2.5 text-sm"
            >
              {FLAG_CATEGORIES.map((c) => (
                <option key={c.value} value={c.value}>{c.label}</option>
              ))}
            </select>
          </div>
          <div>
            <label htmlFor="flag-description" className="mb-1 block text-xs font-medium text-slate-700">
              Mô tả chi tiết lỗi
            </label>
            <textarea
              id="flag-description"
              required
              rows={3}
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              placeholder="Mô tả nội dung sai sót, video hỏng, hoặc bất hợp lý trong Rubric..."
              className="w-full rounded-md border border-slate-300 px-3 py-2 text-sm"
            />
          </div>
          {flagError && <p className="text-xs text-red-600">{flagError}</p>}
          <div className="flex justify-end gap-2 pt-1">
            <Button type="button" variant="secondary" onClick={() => setFlagTarget(null)}>
              Hủy
            </Button>
            <Button type="submit" disabled={flagMutation.isPending || !description.trim()}>
              {flagMutation.isPending ? 'Đang gửi...' : 'Gửi báo lỗi'}
            </Button>
          </div>
        </form>
      </Modal>
    </div>
  )
}
