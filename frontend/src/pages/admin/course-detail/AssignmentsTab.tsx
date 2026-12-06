import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useSearchParams } from 'react-router-dom'
import { ArrowDown, ArrowUp, ListOrdered, Pencil, Plus, Trash2 } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import type { AssignmentResponse, CourseContentResponse, RubricCriterionResponse } from '../../../types/api'
import { Button } from '../../../components/ui/Button'
import { Input } from '../../../components/ui/Input'
import { Modal } from '../../../components/ui/Modal'

function toDatetimeLocal(iso: string | null): string {
  if (!iso) return ''
  const d = new Date(iso)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
}

interface RubricDraft {
  id: string
  title: string
  description: string
  maxPoints: string
}

export function AssignmentsTab({ courseId }: { courseId: string }) {
  const [searchParams, setSearchParams] = useSearchParams()
  const urlLessonId = searchParams.get('lessonId') ?? ''
  const queryClient = useQueryClient()
  const assignmentsQuery = useQuery({
    queryKey: ['courses', courseId, 'assignments'],
    queryFn: () => apiClient.get<AssignmentResponse[]>(`/api/admin/courses/${courseId}/assignments`).then((r) => r.data),
  })

  const [editing, setEditing] = useState<AssignmentResponse | 'new' | null>(null)
  const contentQuery = useQuery({
    enabled: editing !== null,
    queryKey: ['courses', courseId, 'content-outline'],
    queryFn: () => apiClient.get<CourseContentResponse>(`/api/courses/${courseId}/content`).then((r) => r.data),
  })
  const lessons = (contentQuery.data?.modules ?? []).flatMap((m) => m.lessons.map((l) => ({ id: l.id, label: `${m.title} › ${l.title}` })))
  const [title, setTitle] = useState('')
  const [lessonId, setLessonId] = useState('')
  const [instructions, setInstructions] = useState('')
  const [deadline, setDeadline] = useState('')
  const [maxScore, setMaxScore] = useState('100')
  const [weightPercent, setWeightPercent] = useState('')
  const [maxSubmissions, setMaxSubmissions] = useState('1')
  const [allowLateSubmission, setAllowLateSubmission] = useState(false)
  const [allowText, setAllowText] = useState(true)
  const [allowFiles, setAllowFiles] = useState(true)
  const [blindGrading, setBlindGrading] = useState(true)
  const [error, setError] = useState<string | null>(null)

  const openCreate = useCallback((preselectedLessonId = '') => {
    setEditing('new')
    setTitle('')
    setLessonId(preselectedLessonId)
    setInstructions('')
    setDeadline('')
    setMaxScore('100')
    setWeightPercent('')
    setMaxSubmissions('1')
    setAllowLateSubmission(false)
    setAllowText(true)
    setAllowFiles(true)
    setBlindGrading(true)
    setError(null)
  }, [])

  const closeEditingModal = useCallback(() => {
    setEditing(null)
    if (searchParams.has('lessonId')) {
      setSearchParams(
        (prev) => {
          const next = new URLSearchParams(prev)
          next.delete('lessonId')
          return next
        },
        { replace: true },
      )
    }
  }, [searchParams, setSearchParams])

  useEffect(() => {
    if (urlLessonId) {
      openCreate(urlLessonId)
    }
  }, [urlLessonId, openCreate])

  function openEdit(assignment: AssignmentResponse) {
    setEditing(assignment)
    setTitle(assignment.title)
    setLessonId(assignment.lessonId ?? '')
    setInstructions(assignment.instructions ?? '')
    setDeadline(toDatetimeLocal(assignment.deadline))
    setMaxScore(String(assignment.maxScore))
    setWeightPercent(assignment.weightPercent != null ? String(assignment.weightPercent) : '')
    setMaxSubmissions(String(assignment.maxSubmissions))
    setAllowLateSubmission(assignment.allowLateSubmission)
    setAllowText(assignment.allowText)
    setAllowFiles(assignment.allowFiles)
    setBlindGrading(assignment.blindGrading ?? true)
    setError(null)
  }

  const payload = () => ({
    title,
    lessonId: lessonId || null,
    instructions: instructions || null,
    deadline: deadline ? new Date(deadline).toISOString() : null,
    maxSubmissions: Number(maxSubmissions) || 1,
    allowLateSubmission,
    allowText,
    allowFiles,
    blindGrading,
    maxScore: Number(maxScore) || 100,
    weightPercent: weightPercent !== '' ? Number(weightPercent) : null,
  })

  const invalidateAssignments = () => {
    queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'assignments'] })
    queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'publish-validation'] })
  }

  const createMutation = useMutation({
    mutationFn: () => apiClient.post(`/api/admin/courses/${courseId}/assignments`, payload()),
    onSuccess: () => {
      invalidateAssignments()
      closeEditingModal()
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  const updateMutation = useMutation({
    mutationFn: (id: string) => apiClient.patch(`/api/admin/assignments/${id}`, payload()),
    onSuccess: () => {
      invalidateAssignments()
      closeEditingModal()
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  const deleteMutation = useMutation({
    mutationFn: (id: string) => apiClient.delete(`/api/admin/assignments/${id}`),
    onSuccess: invalidateAssignments,
    onError: (err) => window.alert(getApiErrorMessage(err)),
  })

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    if (editing === 'new') createMutation.mutate()
    else if (editing) updateMutation.mutate(editing.id)
  }

  const saving = createMutation.isPending || updateMutation.isPending

  // --- Rubric Editor Modal ---
  const [rubricFor, setRubricFor] = useState<AssignmentResponse | null>(null)
  const [criteria, setCriteria] = useState<RubricDraft[]>([])
  const [rubricError, setRubricError] = useState<string | null>(null)

  const rubricQuery = useQuery({
    queryKey: ['admin', 'assignments', rubricFor?.id, 'rubric'],
    queryFn: () =>
      apiClient.get<RubricCriterionResponse[]>(`/api/admin/assignments/${rubricFor!.id}/rubric`).then((r) => r.data),
    enabled: Boolean(rubricFor),
  })

  useEffect(() => {
    if (!rubricFor) return
    if (rubricQuery.data) {
      const sorted = [...rubricQuery.data].sort((a, b) => a.position - b.position)
      setCriteria(
        sorted.map((c) => ({
          id: c.id,
          title: c.title,
          description: c.description ?? '',
          maxPoints: String(c.maxPoints),
        })),
      )
    }
  }, [rubricFor, rubricQuery.data])

  const saveRubricMutation = useMutation({
    mutationFn: () =>
      apiClient.put(
        `/api/admin/assignments/${rubricFor!.id}/rubric`,
        criteria.map((c) => ({
          title: c.title.trim(),
          description: c.description.trim() || null,
          maxPoints: Number(c.maxPoints) || 0,
        })),
      ),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['admin', 'assignments', rubricFor?.id, 'rubric'] })
      setRubricFor(null)
    },
    onError: (err) => setRubricError(getApiErrorMessage(err)),
  })

  function addCriterion() {
    setCriteria((prev) => [
      ...prev,
      { id: `draft-${Date.now()}-${prev.length}`, title: '', description: '', maxPoints: '10' },
    ])
  }

  function moveCriterion(index: number, delta: -1 | 1) {
    const nextIndex = index + delta
    if (nextIndex < 0 || nextIndex >= criteria.length) return
    const next = [...criteria]
    const [moved] = next.splice(index, 1)
    next.splice(nextIndex, 0, moved)
    setCriteria(next)
  }

  const totalRubricPoints = criteria.reduce((sum, c) => sum + (Number(c.maxPoints) || 0), 0)

  return (
    <div>
      <div className="mb-4 flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <p className="text-sm leading-6 text-slate-600">Bài tập học sinh nộp (văn bản và/hoặc file), giáo viên chấm điểm theo Rubric.</p>
        <Button size="sm" onClick={() => openCreate()} className="self-start sm:shrink-0">
          <Plus size={16} /> Tạo bài tập
        </Button>
      </div>

      {assignmentsQuery.isLoading && <p role="status" className="surface p-6 text-sm text-slate-600">Đang tải bài tập...</p>}
      {assignmentsQuery.isError && (
        <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 p-5 text-sm text-rose-800">
          Không thể tải bài tập: {getApiErrorMessage(assignmentsQuery.error)}
          <Button type="button" variant="secondary" size="sm" className="mt-3 flex" onClick={() => void assignmentsQuery.refetch()}>Thử lại</Button>
        </div>
      )}
      {assignmentsQuery.data?.length === 0 && (
        <p className="rounded-xl border border-dashed border-slate-300 bg-white p-8 text-center text-sm text-slate-600">
          Chưa có bài tập nào.
        </p>
      )}

      <div className="space-y-3">
        {assignmentsQuery.data?.map((assignment) => (
          <div key={assignment.id} className="surface px-4 py-4 sm:px-5">
            <div className="flex items-start justify-between gap-3">
              <div className="min-w-0">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="font-medium text-slate-900">{assignment.title}</span>
                  {assignment.weightPercent != null && (
                    <span className="rounded-full bg-slate-100 px-2 py-0.5 text-xs font-medium text-slate-700">
                      Trọng số: {assignment.weightPercent}%
                    </span>
                  )}
                </div>
                {assignment.instructions && <p className="mt-1 text-sm text-slate-600">{assignment.instructions}</p>}
                <p className="mt-2 text-xs leading-5 text-slate-600">
                  Điểm tối đa: {assignment.maxScore} · Nộp tối đa {assignment.maxSubmissions} lần
                  {assignment.deadline && ` · Hạn: ${new Date(assignment.deadline).toLocaleString('vi-VN')}`}
                </p>
              </div>
              <div className="flex shrink-0 items-center gap-1">
                <button
                  type="button"
                  onClick={() => {
                    setCriteria([])
                    setRubricError(null)
                    setRubricFor(assignment)
                  }}
                  className="mr-1 inline-flex items-center gap-1 rounded-lg border border-indigo-200 bg-indigo-50 px-2.5 py-1 text-xs font-medium text-indigo-700 hover:bg-indigo-100"
                >
                  <ListOrdered size={13} /> Rubric
                </button>
                <button onClick={() => openEdit(assignment)} className="inline-flex h-8 w-8 items-center justify-center rounded-lg text-slate-600 hover:bg-indigo-50 hover:text-indigo-700 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500" aria-label={`Sửa bài tập ${assignment.title}`}>
                  <Pencil size={16} />
                </button>
                <button
                  onClick={() => deleteMutation.mutate(assignment.id)}
                  className="inline-flex h-8 w-8 items-center justify-center rounded-lg text-slate-600 hover:bg-rose-50 hover:text-rose-700 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500"
                  aria-label={`Xóa bài tập ${assignment.title}`}
                >
                  <Trash2 size={16} />
                </button>
              </div>
            </div>
          </div>
        ))}
      </div>

      {/* Create / Edit Assignment Modal */}
      <Modal title={editing === 'new' ? 'Tạo bài tập' : 'Sửa bài tập'} open={editing !== null} onClose={closeEditingModal}>
        <form onSubmit={handleSubmit}>
          <label className="mb-1 block text-sm font-medium text-slate-700">Tên bài tập</label>
          <Input required value={title} onChange={(e) => setTitle(e.target.value)} className="mb-4" />

          <label className="mb-1 block text-sm font-medium text-slate-700">Gắn với bài học (tùy chọn)</label>
          <select
            value={lessonId}
            onChange={(e) => setLessonId(e.target.value)}
            className="mb-4 h-9 w-full rounded-md border border-slate-300 bg-white px-2.5 text-sm"
          >
            <option value="">— Không gắn bài học cụ thể —</option>
            {lessons.map((l) => (
              <option key={l.id} value={l.id}>{l.label}</option>
            ))}
          </select>

          <label className="mb-1 block text-sm font-medium text-slate-700">Hướng dẫn</label>
          <textarea
            value={instructions}
            onChange={(e) => setInstructions(e.target.value)}
            rows={3}
            className="mb-4 w-full rounded-md border border-slate-300 px-3 py-2 text-sm"
          />

          <div className="mb-4 grid grid-cols-2 gap-3 sm:grid-cols-4">
            <div className="sm:col-span-2">
              <label className="mb-1 block text-sm font-medium text-slate-700">Hạn nộp</label>
              <Input type="datetime-local" value={deadline} onChange={(e) => setDeadline(e.target.value)} />
            </div>
            <div>
              <label className="mb-1 block text-sm font-medium text-slate-700">Điểm tối đa</label>
              <Input type="number" min={1} value={maxScore} onChange={(e) => setMaxScore(e.target.value)} />
            </div>
            <div>
              <label className="mb-1 block text-sm font-medium text-slate-700">Số lần nộp</label>
              <Input type="number" min={1} value={maxSubmissions} onChange={(e) => setMaxSubmissions(e.target.value)} />
            </div>
          </div>

          <div className="mb-4">
            <label className="mb-1 block text-sm font-medium text-slate-700">Trọng số điểm (% — tùy chọn)</label>
            <Input
              type="number"
              min={0}
              max={100}
              step={0.01}
              value={weightPercent}
              onChange={(e) => setWeightPercent(e.target.value)}
              placeholder="VD: 20"
            />
          </div>

          <div className="mb-4 space-y-2">
            <label className="flex items-center gap-2 text-sm text-slate-700">
              <input type="checkbox" checked={allowText} onChange={(e) => setAllowText(e.target.checked)} />
              Cho phép nộp bằng văn bản
            </label>
            <label className="flex items-center gap-2 text-sm text-slate-700">
              <input type="checkbox" checked={allowFiles} onChange={(e) => setAllowFiles(e.target.checked)} />
              Cho phép nộp file
            </label>
            <label className="flex items-center gap-2 text-sm text-slate-700">
              <input type="checkbox" checked={allowLateSubmission} onChange={(e) => setAllowLateSubmission(e.target.checked)} />
              Cho phép nộp muộn
            </label>
            <label className="flex items-center gap-2 text-sm text-slate-700">
              <input type="checkbox" checked={blindGrading} onChange={(e) => setBlindGrading(e.target.checked)} />
              Chấm ẩn danh (giáo viên không thấy tên/email học viên)
            </label>
          </div>

          {error && <p className="mb-4 text-sm text-red-600">{error}</p>}

          <div className="flex justify-end gap-2">
            <Button type="button" variant="secondary" onClick={closeEditingModal}>
              Hủy
            </Button>
            <Button type="submit" disabled={saving}>
              {saving ? 'Đang lưu...' : 'Lưu'}
            </Button>
          </div>
        </form>
      </Modal>

      {/* Rubric Editor Modal */}
      <Modal
        title={`Rubric chấm điểm — ${rubricFor?.title ?? ''}`}
        open={rubricFor !== null}
        onClose={() => setRubricFor(null)}
        size="xl"
      >
        {rubricQuery.isLoading ? (
          <p className="py-4 text-sm text-slate-400">Đang tải rubric...</p>
        ) : (
          <form
            onSubmit={(e) => {
              e.preventDefault()
              saveRubricMutation.mutate()
            }}
          >
            <div className="mb-3 flex items-center justify-between text-xs text-slate-600">
              <span>
                Tổng điểm tiêu chí: <strong className="text-slate-900">{totalRubricPoints}</strong> / {rubricFor?.maxScore ?? 100}
              </span>
              <Button type="button" size="sm" variant="secondary" onClick={addCriterion}>
                <Plus size={14} /> Thêm tiêu chí
              </Button>
            </div>

            <div className="max-h-80 space-y-2 overflow-y-auto pr-1">
              {criteria.map((c, idx) => (
                <div key={c.id} className="rounded-md border border-slate-200 bg-slate-50 p-3">
                  <div className="mb-2 flex items-center gap-2">
                    <span className="text-xs font-semibold text-slate-500">#{idx + 1}</span>
                    <Input
                      required
                      value={c.title}
                      onChange={(e) =>
                        setCriteria((prev) => prev.map((x, i) => (i === idx ? { ...x, title: e.target.value } : x)))
                      }
                      placeholder="Tên tiêu chí (VD: Cấu trúc & logic)"
                      className="h-8 flex-1 text-sm"
                    />
                    <Input
                      required
                      type="number"
                      min={0.25}
                      step={0.25}
                      value={c.maxPoints}
                      onChange={(e) =>
                        setCriteria((prev) => prev.map((x, i) => (i === idx ? { ...x, maxPoints: e.target.value } : x)))
                      }
                      placeholder="Điểm"
                      className="h-8 w-24 text-sm"
                    />
                    <button
                      type="button"
                      disabled={idx === 0}
                      onClick={() => moveCriterion(idx, -1)}
                      className="p-1 text-slate-400 hover:text-slate-700 disabled:opacity-30"
                      aria-label="Lên"
                    >
                      <ArrowUp size={14} />
                    </button>
                    <button
                      type="button"
                      disabled={idx === criteria.length - 1}
                      onClick={() => moveCriterion(idx, 1)}
                      className="p-1 text-slate-400 hover:text-slate-700 disabled:opacity-30"
                      aria-label="Xuống"
                    >
                      <ArrowDown size={14} />
                    </button>
                    <button
                      type="button"
                      onClick={() => setCriteria((prev) => prev.filter((_, i) => i !== idx))}
                      className="p-1 text-slate-400 hover:text-rose-600"
                      aria-label="Xóa tiêu chí"
                    >
                      <Trash2 size={14} />
                    </button>
                  </div>
                  <Input
                    value={c.description}
                    onChange={(e) =>
                      setCriteria((prev) => prev.map((x, i) => (i === idx ? { ...x, description: e.target.value } : x)))
                    }
                    placeholder="Mô tả mức đạt điểm (tùy chọn)"
                    className="h-8 text-xs"
                  />
                </div>
              ))}
              {criteria.length === 0 && (
                <p className="rounded border border-dashed border-slate-300 p-4 text-center text-xs text-slate-400">
                  Chưa có tiêu chí nào. Bấm "Thêm tiêu chí" để thiết lập rubric.
                </p>
              )}
            </div>

            {rubricError && <p className="mt-3 text-sm text-rose-600">{rubricError}</p>}

            <div className="mt-4 flex justify-end gap-2">
              <Button type="button" variant="secondary" onClick={() => setRubricFor(null)}>
                Hủy
              </Button>
              <Button type="submit" disabled={saveRubricMutation.isPending}>
                {saveRubricMutation.isPending ? 'Đang lưu...' : 'Lưu Rubric'}
              </Button>
            </div>
          </form>
        )}
      </Modal>
    </div>
  )
}
