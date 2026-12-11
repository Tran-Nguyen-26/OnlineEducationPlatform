import { useMemo, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ArrowDown, ArrowUp, ChevronDown, ChevronRight, GripVertical, Pencil, Plus, Trash2 } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import type { LearningOutcomeResponse, LessonResponse, ModuleResponse } from '../../../types/api'
import { Button } from '../../../components/ui/Button'
import { Input } from '../../../components/ui/Input'
import { Modal } from '../../../components/ui/Modal'
import { Tooltip } from '../../../components/ui/Tooltip'
import { LessonItem } from './LessonItem'

export function ModuleItem({ module, courseId }: { module: ModuleResponse; courseId: string }) {
  const [expanded, setExpanded] = useState(true)
  const queryClient = useQueryClient()

  const lessonsQuery = useQuery({
    queryKey: ['modules', module.id, 'lessons'],
    queryFn: () => apiClient.get<LessonResponse[]>(`/api/admin/modules/${module.id}/lessons`).then((r) => r.data),
    enabled: expanded,
  })

  const outcomesQuery = useQuery({
    queryKey: ['courses', courseId, 'learning-outcomes'],
    queryFn: () =>
      apiClient.get<LearningOutcomeResponse[]>(`/api/admin/courses/${courseId}/learning-outcomes`).then((r) => r.data),
  })

  const orderedLessons = useMemo(
    () => [...(lessonsQuery.data ?? [])].sort((a, b) => a.position - b.position),
    [lessonsQuery.data],
  )

  const [editing, setEditing] = useState<LessonResponse | 'new' | null>(null)
  const [title, setTitle] = useState('')
  const [description, setDescription] = useState('')
  const [required, setRequired] = useState(true)
  const [learningOutcomeId, setLearningOutcomeId] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [draggedLessonId, setDraggedLessonId] = useState<string | null>(null)

  function openCreate() {
    setEditing('new')
    setTitle('')
    setDescription('')
    setRequired(true)
    setLearningOutcomeId('')
    setError(null)
  }

  function openEdit(lesson: LessonResponse) {
    setEditing(lesson)
    setTitle(lesson.title)
    setDescription(lesson.description ?? '')
    setRequired(lesson.required)
    setLearningOutcomeId(lesson.learningOutcomeId ?? '')
    setError(null)
  }

  const nextPosition = orderedLessons.length

  const invalidateLessons = () => {
    queryClient.invalidateQueries({ queryKey: ['modules', module.id, 'lessons'] })
    queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'publish-validation'] })
  }

  const createMutation = useMutation({
    mutationFn: () =>
      apiClient.post(`/api/admin/modules/${module.id}/lessons`, {
        title,
        description: description || null,
        position: nextPosition,
        required,
        learningOutcomeId: learningOutcomeId || null,
      }),
    onSuccess: () => {
      invalidateLessons()
      setEditing(null)
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  const updateMutation = useMutation({
    mutationFn: (lesson: LessonResponse) =>
      apiClient.patch(`/api/admin/lessons/${lesson.id}`, {
        title,
        description: description || null,
        position: lesson.position,
        required,
        learningOutcomeId: learningOutcomeId || null,
      }),
    onSuccess: () => {
      invalidateLessons()
      setEditing(null)
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  const deleteMutation = useMutation({
    mutationFn: (lessonId: string) => apiClient.delete(`/api/admin/lessons/${lessonId}`),
    onSuccess: invalidateLessons,
    onError: (err) => window.alert(getApiErrorMessage(err)),
  })

  const reorderMutation = useMutation({
    mutationFn: (orderedIds: string[]) =>
      apiClient.patch(`/api/admin/modules/${module.id}/lessons/reorder`, { orderedIds }),
    onSuccess: invalidateLessons,
    onError: (err) => window.alert(getApiErrorMessage(err)),
  })

  function moveLesson(index: number, delta: -1 | 1) {
    const nextIndex = index + delta
    if (nextIndex < 0 || nextIndex >= orderedLessons.length) return
    const next = [...orderedLessons]
    const [moved] = next.splice(index, 1)
    next.splice(nextIndex, 0, moved)
    reorderMutation.mutate(next.map((l) => l.id))
  }

  function handleLessonDrop(targetId: string) {
    if (!draggedLessonId || draggedLessonId === targetId) {
      setDraggedLessonId(null)
      return
    }
    const fromIdx = orderedLessons.findIndex((l) => l.id === draggedLessonId)
    const toIdx = orderedLessons.findIndex((l) => l.id === targetId)
    setDraggedLessonId(null)
    if (fromIdx < 0 || toIdx < 0) return
    const next = [...orderedLessons]
    const [moved] = next.splice(fromIdx, 1)
    next.splice(toIdx, 0, moved)
    reorderMutation.mutate(next.map((l) => l.id))
  }

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    if (editing === 'new') createMutation.mutate()
    else if (editing) updateMutation.mutate(editing)
  }

  const saving = createMutation.isPending || updateMutation.isPending

  return (
    <div className="border-t border-slate-100">
      <button
        onClick={() => setExpanded((v) => !v)}
        className="flex w-full items-center gap-2 px-4 py-2 text-left text-sm text-slate-600 hover:bg-slate-50"
      >
        {expanded ? <ChevronDown size={14} /> : <ChevronRight size={14} />}
        Bài học ({orderedLessons.length})
      </button>

      {expanded && (
        <div className="space-y-2 px-4 pb-3">
          {orderedLessons.map((lesson, idx) => (
            <div
              key={lesson.id}
              draggable
              onDragStart={(e) => {
                e.stopPropagation()
                setDraggedLessonId(lesson.id)
              }}
              onDragOver={(e) => e.preventDefault()}
              onDrop={(e) => {
                e.stopPropagation()
                handleLessonDrop(lesson.id)
              }}
              onDragEnd={() => setDraggedLessonId(null)}
              className={`rounded-md border bg-slate-50 transition ${
                draggedLessonId === lesson.id ? 'border-indigo-400 opacity-70' : 'border-slate-100'
              }`}
            >
              <div className="flex items-center justify-between px-3 py-2">
                <div className="flex flex-1 items-center gap-2">
                  <Tooltip content="Kéo để sắp xếp bài học">
                    <span className="cursor-grab text-slate-300 hover:text-slate-500">
                      <GripVertical size={14} />
                    </span>
                  </Tooltip>
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="text-sm font-medium text-slate-800">{lesson.title}</span>
                    {!lesson.required && <span className="text-xs text-slate-400">(không bắt buộc)</span>}
                    {lesson.learningOutcomeCode && (
                      <span className="rounded bg-indigo-50 px-1.5 py-0.5 font-mono text-[11px] font-semibold text-indigo-700">
                        {lesson.learningOutcomeCode}
                      </span>
                    )}
                  </div>
                </div>
                <div className="flex items-center gap-1">
                  <button
                    type="button"
                    disabled={idx === 0 || reorderMutation.isPending}
                    onClick={() => moveLesson(idx, -1)}
                    className="p-1 text-slate-400 hover:text-slate-700 disabled:opacity-30"
                    aria-label="Chuyển bài lên"
                  >
                    <ArrowUp size={13} />
                  </button>
                  <button
                    type="button"
                    disabled={idx === orderedLessons.length - 1 || reorderMutation.isPending}
                    onClick={() => moveLesson(idx, 1)}
                    className="p-1 text-slate-400 hover:text-slate-700 disabled:opacity-30"
                    aria-label="Chuyển bài xuống"
                  >
                    <ArrowDown size={13} />
                  </button>
                  <button onClick={() => openEdit(lesson)} className="p-1 text-slate-400 hover:text-slate-700" aria-label="Sửa">
                    <Pencil size={14} />
                  </button>
                  <button
                    onClick={() => deleteMutation.mutate(lesson.id)}
                    className="p-1 text-slate-400 hover:text-red-600"
                    aria-label="Xóa"
                  >
                    <Trash2 size={14} />
                  </button>
                </div>
              </div>
              <LessonItem lesson={lesson} courseId={courseId} />
            </div>
          ))}

          <Button size="sm" variant="secondary" onClick={openCreate}>
            <Plus size={14} /> Thêm bài học
          </Button>
        </div>
      )}

      <Modal title={editing === 'new' ? 'Thêm bài học' : 'Sửa bài học'} open={editing !== null} onClose={() => setEditing(null)}>
        <form onSubmit={handleSubmit}>
          <label className="mb-1 block text-sm font-medium text-slate-700">Tên bài học</label>
          <Input required value={title} onChange={(e) => setTitle(e.target.value)} className="mb-4" />
          <label className="mb-1 block text-sm font-medium text-slate-700">Mô tả</label>
          <Input value={description} onChange={(e) => setDescription(e.target.value)} className="mb-4" />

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

          <label className="mb-4 flex items-center gap-2 text-sm text-slate-700">
            <input type="checkbox" checked={required} onChange={(e) => setRequired(e.target.checked)} />
            Bắt buộc hoàn thành
          </label>
          {error && <p className="mb-4 text-sm text-red-600">{error}</p>}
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
    </div>
  )
}
