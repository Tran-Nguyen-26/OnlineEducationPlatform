import { useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Pencil, Plus, Trash2 } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import type { AssignmentResponse, CourseContentResponse } from '../../../types/api'
import { Button } from '../../../components/ui/Button'
import { Input } from '../../../components/ui/Input'
import { Modal } from '../../../components/ui/Modal'

function toDatetimeLocal(iso: string | null): string {
  if (!iso) return ''
  const d = new Date(iso)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
}

export function AssignmentsTab({ courseId }: { courseId: string }) {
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
  const [maxSubmissions, setMaxSubmissions] = useState('1')
  const [allowLateSubmission, setAllowLateSubmission] = useState(false)
  const [allowText, setAllowText] = useState(true)
  const [allowFiles, setAllowFiles] = useState(true)
  const [blindGrading, setBlindGrading] = useState(true)
  const [error, setError] = useState<string | null>(null)

  function openCreate() {
    setEditing('new')
    setTitle('')
    setLessonId('')
    setInstructions('')
    setDeadline('')
    setMaxScore('100')
    setMaxSubmissions('1')
    setAllowLateSubmission(false)
    setAllowText(true)
    setAllowFiles(true)
    setError(null)
  }

  function openEdit(assignment: AssignmentResponse) {
    setEditing(assignment)
    setTitle(assignment.title)
    setLessonId(assignment.lessonId ?? '')
    setInstructions(assignment.instructions ?? '')
    setDeadline(toDatetimeLocal(assignment.deadline))
    setMaxScore(String(assignment.maxScore))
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
  })

  const createMutation = useMutation({
    mutationFn: () => apiClient.post(`/api/admin/courses/${courseId}/assignments`, payload()),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'assignments'] })
      setEditing(null)
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  const updateMutation = useMutation({
    mutationFn: (id: string) => apiClient.patch(`/api/admin/assignments/${id}`, payload()),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'assignments'] })
      setEditing(null)
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  const deleteMutation = useMutation({
    mutationFn: (id: string) => apiClient.delete(`/api/admin/assignments/${id}`),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'assignments'] }),
    onError: (err) => window.alert(getApiErrorMessage(err)),
  })

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    if (editing === 'new') createMutation.mutate()
    else if (editing) updateMutation.mutate(editing.id)
  }

  const saving = createMutation.isPending || updateMutation.isPending

  return (
    <div>
      <div className="mb-4 flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <p className="text-sm leading-6 text-slate-600">Bài tập học sinh nộp (văn bản và/hoặc file), giáo viên chấm điểm.</p>
        <Button size="sm" onClick={openCreate} className="self-start sm:shrink-0">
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
                <div className="font-medium text-slate-900">{assignment.title}</div>
                {assignment.instructions && <p className="mt-1 text-sm text-slate-600">{assignment.instructions}</p>}
                <p className="mt-2 text-xs leading-5 text-slate-600">
                  Điểm tối đa: {assignment.maxScore} · Nộp tối đa {assignment.maxSubmissions} lần
                  {assignment.deadline && ` · Hạn: ${new Date(assignment.deadline).toLocaleString('vi-VN')}`}
                </p>
              </div>
              <div className="flex shrink-0 items-center gap-1">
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

      <Modal title={editing === 'new' ? 'Tạo bài tập' : 'Sửa bài tập'} open={editing !== null} onClose={() => setEditing(null)}>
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

          <div className="mb-4 grid grid-cols-3 gap-3">
            <div>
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
