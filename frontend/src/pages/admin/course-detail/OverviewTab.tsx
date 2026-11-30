import { useMemo, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ListChecks, Pencil, Plus, Settings2, Ticket, Trash2, UsersRound } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import type {
  AdminUserResponse,
  CourseInstructorResponse,
  CourseLifecycleStatus,
  CoursePrerequisiteResponse,
  CourseResponse,
  InviteCodeResponse,
  LearningMode,
  SubjectResponse,
} from '../../../types/api'
import { Button } from '../../../components/ui/Button'
import { Input } from '../../../components/ui/Input'
import { Modal } from '../../../components/ui/Modal'
import { Badge } from '../../../components/Badge'

function toDateTimeLocal(iso: string | null): string {
  if (!iso) return ''
  const d = new Date(iso)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
}

const NEXT_STATUSES: Record<CourseLifecycleStatus, CourseLifecycleStatus[]> = {
  DRAFT: ['PUBLISHED', 'DISABLED'],
  PUBLISHED: ['ARCHIVED', 'DISABLED'],
  ARCHIVED: ['PUBLISHED', 'DISABLED'],
  DISABLED: ['PUBLISHED'],
}

const STATUS_LABEL: Record<CourseLifecycleStatus, string> = {
  DRAFT: 'Lưu nháp',
  PUBLISHED: 'Công khai',
  ARCHIVED: 'Lưu trữ',
  DISABLED: 'Tạm ngưng',
}

export function OverviewTab({ course }: { course: CourseResponse }) {
  const courseId = course.id
  const queryClient = useQueryClient()

  const instructorsQuery = useQuery({
    queryKey: ['courses', courseId, 'instructors'],
    queryFn: () =>
      apiClient.get<CourseInstructorResponse[]>(`/api/admin/courses/${courseId}/instructors`).then((r) => r.data),
  })
  const inviteCodesQuery = useQuery({
    queryKey: ['courses', courseId, 'invite-codes'],
    queryFn: () => apiClient.get<InviteCodeResponse[]>(`/api/admin/courses/${courseId}/invite-codes`).then((r) => r.data),
  })
  const instructorUsersQuery = useQuery({
    queryKey: ['users', 'INSTRUCTOR'],
    queryFn: () => apiClient.get<AdminUserResponse[]>('/api/admin/users?role=INSTRUCTOR').then((r) => r.data),
  })
  const subjectsQuery = useQuery({
    queryKey: ['subjects'],
    queryFn: () => apiClient.get<SubjectResponse[]>('/api/admin/subjects').then((r) => r.data),
  })
  const allCoursesQuery = useQuery({
    queryKey: ['courses'],
    queryFn: () => apiClient.get<CourseResponse[]>('/api/admin/courses').then((r) => r.data),
  })
  const prerequisitesQuery = useQuery({
    queryKey: ['courses', courseId, 'prerequisites'],
    queryFn: () => apiClient.get<CoursePrerequisiteResponse[]>(`/api/admin/courses/${courseId}/prerequisites`).then((r) => r.data),
  })

  const [editOpen, setEditOpen] = useState(false)
  const [editVersion, setEditVersion] = useState<number | undefined>(undefined)
  const [editSubjectId, setEditSubjectId] = useState('')
  const [editTitle, setEditTitle] = useState('')
  const [editDescription, setEditDescription] = useState('')
  const [editCapacity, setEditCapacity] = useState('')
  const [editLearningMode, setEditLearningMode] = useState<LearningMode>('FREE_NAVIGATION')
  const [editStartAt, setEditStartAt] = useState('')
  const [editEndAt, setEditEndAt] = useState('')
  const [editFeeAmount, setEditFeeAmount] = useState('')
  const [editQuizWeight, setEditQuizWeight] = useState('50')
  const [editPassing, setEditPassing] = useState('')
  const [editError, setEditError] = useState<string | null>(null)

  function openEdit() {
    setEditVersion(course.version) // sent back on save: a 409 means someone else edited the course meanwhile
    setEditSubjectId(course.subjectId)
    setEditTitle(course.title)
    setEditDescription(course.description ?? '')
    setEditCapacity(course.capacity != null ? String(course.capacity) : '')
    setEditLearningMode(course.learningMode)
    setEditStartAt(toDateTimeLocal(course.startAt))
    setEditEndAt(toDateTimeLocal(course.endAt))
    setEditFeeAmount(course.feeAmount != null ? String(course.feeAmount) : '')
    setEditQuizWeight(String(course.quizWeightPercent ?? 50))
    setEditPassing(course.passingPercent != null ? String(course.passingPercent) : '')
    setEditError(null)
    setEditOpen(true)
  }

  const editMutation = useMutation({
    mutationFn: () =>
      apiClient.patch(`/api/admin/courses/${courseId}`, {
        subjectId: editSubjectId,
        title: editTitle,
        description: editDescription || null,
        capacity: editCapacity ? Number(editCapacity) : null,
        startAt: editStartAt ? new Date(editStartAt).toISOString() : null,
        endAt: editEndAt ? new Date(editEndAt).toISOString() : null,
        learningMode: editLearningMode,
        feeAmount: editFeeAmount ? Number(editFeeAmount) : null,
        quizWeightPercent: Number(editQuizWeight),
        passingPercent: editPassing ? Number(editPassing) : null,
        version: editVersion,
      }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['courses', courseId] })
      queryClient.invalidateQueries({ queryKey: ['courses'] })
      setEditOpen(false)
    },
    onError: (err) => setEditError(getApiErrorMessage(err)),
  })

  function handleEditSubmit(e: FormEvent) {
    e.preventDefault()
    editMutation.mutate()
  }

  const [statusError, setStatusError] = useState<string | null>(null)
  const statusMutation = useMutation({
    mutationFn: (status: CourseLifecycleStatus) => apiClient.patch(`/api/admin/courses/${courseId}/status`, { status }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['courses', courseId] })
      queryClient.invalidateQueries({ queryKey: ['courses'] })
      setStatusError(null)
    },
    onError: (err) => setStatusError(getApiErrorMessage(err)),
  })

  const [assignOpen, setAssignOpen] = useState(false)
  const [selectedInstructorId, setSelectedInstructorId] = useState('')
  const [assignError, setAssignError] = useState<string | null>(null)

  const unassignedInstructors = useMemo(() => {
    const assignedIds = new Set(instructorsQuery.data?.map((i) => i.instructorId))
    return instructorUsersQuery.data?.filter((u) => !assignedIds.has(u.id)) ?? []
  }, [instructorUsersQuery.data, instructorsQuery.data])

  const assignMutation = useMutation({
    mutationFn: () => apiClient.post(`/api/admin/courses/${courseId}/instructors`, { instructorId: selectedInstructorId }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'instructors'] })
      setAssignOpen(false)
    },
    onError: (err) => setAssignError(getApiErrorMessage(err)),
  })

  const unassignMutation = useMutation({
    mutationFn: (instructorId: string) => apiClient.delete(`/api/admin/courses/${courseId}/instructors/${instructorId}`),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'instructors'] }),
  })

  const [selectedPrereqId, setSelectedPrereqId] = useState('')
  const [prereqError, setPrereqError] = useState<string | null>(null)

  const availablePrereqCourses = useMemo(() => {
    const already = new Set(prerequisitesQuery.data?.map((p) => p.prerequisiteCourseId))
    return (allCoursesQuery.data ?? []).filter((c) => c.id !== courseId && !already.has(c.id))
  }, [allCoursesQuery.data, prerequisitesQuery.data, courseId])

  const addPrereqMutation = useMutation({
    mutationFn: () => apiClient.post(`/api/admin/courses/${courseId}/prerequisites`, { prerequisiteCourseId: selectedPrereqId }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'prerequisites'] })
      setSelectedPrereqId('')
      setPrereqError(null)
    },
    onError: (err) => setPrereqError(getApiErrorMessage(err)),
  })

  const removePrereqMutation = useMutation({
    mutationFn: (prerequisiteCourseId: string) =>
      apiClient.delete(`/api/admin/courses/${courseId}/prerequisites/${prerequisiteCourseId}`),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'prerequisites'] }),
  })

  const [codeMaxUses, setCodeMaxUses] = useState('')
  const generateCodeMutation = useMutation({
    mutationFn: () => apiClient.post(`/api/admin/courses/${courseId}/invite-codes`, { maxUses: Number(codeMaxUses) > 0 ? Number(codeMaxUses) : null }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'invite-codes'] }),
  })

  const deactivateCodeMutation = useMutation({
    mutationFn: (codeId: string) => apiClient.patch(`/api/admin/courses/${courseId}/invite-codes/${codeId}/deactivate`),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'invite-codes'] }),
  })

  function openAssign() {
    setSelectedInstructorId(unassignedInstructors[0]?.id ?? '')
    setAssignError(null)
    setAssignOpen(true)
  }

  function handleAssignSubmit(e: FormEvent) {
    e.preventDefault()
    if (selectedInstructorId) assignMutation.mutate()
  }

  return (
    <div className="space-y-5">
      <section className="surface p-5 sm:p-6">
        <div className="flex flex-col gap-4 lg:flex-row lg:items-start lg:justify-between">
          <div className="flex items-start gap-3">
            <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-indigo-50 text-indigo-700"><Settings2 size={19} aria-hidden="true" /></span>
            <div>
              <h2 className="text-lg font-bold text-slate-900">Quản lý khóa học</h2>
              <p className="mt-1 text-sm text-slate-600">Cập nhật thông tin và trạng thái hiển thị của khóa học.</p>
            </div>
          </div>
          <div className="flex flex-wrap gap-2">
            <Button variant="secondary" size="sm" onClick={openEdit}>
              <Pencil size={16} /> Sửa thông tin
            </Button>
            {NEXT_STATUSES[course.lifecycleStatus].map((status) => (
              <Button
                key={status}
                variant="secondary"
                size="sm"
                disabled={statusMutation.isPending}
                onClick={() => statusMutation.mutate(status)}
              >
                Chuyển sang: {STATUS_LABEL[status]}
              </Button>
            ))}
          </div>
        </div>
        {statusError && <p role="alert" className="mt-4 rounded-lg bg-rose-50 px-3 py-2 text-sm text-rose-700">{statusError}</p>}
      </section>

      <section className="surface p-5 sm:p-6">
        <div className="mb-4 flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
          <div className="flex items-center gap-3">
            <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-violet-50 text-violet-700"><UsersRound size={19} aria-hidden="true" /></span>
            <h2 className="text-lg font-bold text-slate-900">Giáo viên được gán</h2>
          </div>
          <Button size="sm" onClick={openAssign} className="self-start sm:self-auto">
            <Plus size={16} /> Gán giáo viên
          </Button>
        </div>
        <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white">
          <table className="w-full text-left text-sm">
            <thead className="bg-slate-50 text-slate-600">
              <tr>
                <th className="px-4 py-3 font-medium">Giáo viên</th>
                <th className="px-4 py-3 font-medium">Email</th>
                <th className="px-4 py-3" />
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {instructorsQuery.isLoading && (
                <tr><td className="px-4 py-6 text-slate-600" colSpan={3}>Đang tải giáo viên...</td></tr>
              )}
              {instructorsQuery.isError && (
                <tr><td className="px-4 py-6 text-rose-700" colSpan={3}>
                  <span role="alert">Không thể tải giáo viên: {getApiErrorMessage(instructorsQuery.error)}</span>
                  <Button type="button" variant="secondary" size="sm" className="mt-2 flex" onClick={() => void instructorsQuery.refetch()}>Thử lại</Button>
                </td></tr>
              )}
              {instructorsQuery.data?.map((instructor) => (
                <tr key={instructor.instructorId}>
                  <td className="px-4 py-3 font-medium text-slate-900">{instructor.fullName ?? '—'}</td>
                  <td className="px-4 py-3 text-slate-600">{instructor.email}</td>
                  <td className="px-4 py-3 text-right">
                    <button
                      onClick={() => unassignMutation.mutate(instructor.instructorId)}
                      className="inline-flex h-8 w-8 items-center justify-center rounded-lg text-slate-600 transition hover:bg-rose-50 hover:text-rose-700 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500"
                      aria-label="Bỏ gán"
                    >
                      <Trash2 size={16} />
                    </button>
                  </td>
                </tr>
              ))}
              {instructorsQuery.data?.length === 0 && (
                <tr>
                  <td className="px-4 py-6 text-slate-600" colSpan={3}>
                    Chưa gán giáo viên nào.
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
      </section>

      <section className="surface p-5 sm:p-6">
        <div className="mb-4 flex flex-col gap-4 lg:flex-row lg:items-center lg:justify-between">
          <div className="flex items-center gap-3">
            <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-teal-50 text-teal-700"><Ticket size={19} aria-hidden="true" /></span>
            <h2 className="text-lg font-bold text-slate-900">Mã kích hoạt khóa học</h2>
          </div>
          <div className="flex w-full flex-col gap-2 sm:flex-row lg:w-auto">
            <input
              type="number" min={1} value={codeMaxUses} onChange={(e) => setCodeMaxUses(e.target.value)}
              placeholder="Số lượt dùng (trống = không giới hạn)"
              className="h-9 w-full rounded-lg border border-slate-300 bg-white px-3 text-sm text-slate-800 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500 sm:w-64"
              aria-label="Số lượt dùng tối đa của mã"
            />
            <Button size="sm" disabled={generateCodeMutation.isPending} onClick={() => generateCodeMutation.mutate()}>
              <Plus size={16} /> Sinh mã mới
            </Button>
          </div>
        </div>
        <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white">
          <table className="w-full text-left text-sm">
            <thead className="bg-slate-50 text-slate-600">
              <tr>
                <th className="px-4 py-3 font-medium">Mã</th>
                <th className="px-4 py-3 font-medium">Trạng thái</th>
                <th className="px-4 py-3" />
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {inviteCodesQuery.isLoading && (
                <tr><td className="px-4 py-6 text-slate-600" colSpan={3}>Đang tải mã kích hoạt...</td></tr>
              )}
              {inviteCodesQuery.isError && (
                <tr><td className="px-4 py-6 text-rose-700" colSpan={3}>
                  <span role="alert">Không thể tải mã kích hoạt: {getApiErrorMessage(inviteCodesQuery.error)}</span>
                  <Button type="button" variant="secondary" size="sm" className="mt-2 flex" onClick={() => void inviteCodesQuery.refetch()}>Thử lại</Button>
                </td></tr>
              )}
              {inviteCodesQuery.data?.map((code) => (
                <tr key={code.id}>
                  <td className="px-4 py-3 font-mono font-medium text-slate-900">{code.code}</td>
                  <td className="px-4 py-3">
                    <Badge status={code.active ? 'ACTIVE' : 'DISABLED'} />
                    <span className="ml-2 text-xs text-slate-600">
                      {code.usedCount}/{code.maxUses ?? '∞'} lượt
                    </span>
                  </td>
                  <td className="px-4 py-3 text-right">
                    {code.active && (
                      <button
                        onClick={() => deactivateCodeMutation.mutate(code.id)}
                        className="rounded-md px-2 py-1 text-sm font-medium text-slate-600 hover:bg-rose-50 hover:text-rose-700 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500"
                      >
                        Tạm ngưng
                      </button>
                    )}
                  </td>
                </tr>
              ))}
              {inviteCodesQuery.data?.length === 0 && (
                <tr>
                  <td className="px-4 py-6 text-slate-600" colSpan={3}>
                    Chưa có mã nào — sinh mã để gửi cho học sinh.
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
      </section>

      <section className="surface p-5 sm:p-6">
        <div className="mb-3 flex items-center gap-3">
          <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-amber-50 text-amber-700"><ListChecks size={19} aria-hidden="true" /></span>
          <h2 className="text-lg font-bold text-slate-900">Điều kiện tiên quyết</h2>
        </div>
        <p className="mb-4 text-sm text-slate-600">
          Học sinh phải hoàn thành các khóa học dưới đây trước khi có thể ghi danh khóa này.
        </p>
        <div className="mb-3 flex flex-wrap gap-2">
          {prerequisitesQuery.isLoading && <span className="text-sm text-slate-600">Đang tải điều kiện tiên quyết...</span>}
          {prerequisitesQuery.isError && <div className="flex flex-col items-start gap-2 text-sm text-rose-700">
            <span role="alert">Không thể tải điều kiện tiên quyết: {getApiErrorMessage(prerequisitesQuery.error)}</span>
            <Button type="button" variant="secondary" size="sm" onClick={() => void prerequisitesQuery.refetch()}>Thử lại</Button>
          </div>}
          {prerequisitesQuery.data?.map((p) => (
            <span
              key={p.prerequisiteCourseId}
              className="inline-flex max-w-full items-center gap-2 rounded-full bg-slate-100 px-3 py-1 text-sm text-slate-700"
            >
              <span className="min-w-0 break-words">{p.prerequisiteCourseTitle}</span>
              <button
                onClick={() => removePrereqMutation.mutate(p.prerequisiteCourseId)}
                className="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-full text-slate-600 hover:bg-rose-100 hover:text-rose-700 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500"
                aria-label="Xóa điều kiện"
              >
                <Trash2 size={13} />
              </button>
            </span>
          ))}
          {prerequisitesQuery.data?.length === 0 && (
            <span className="text-sm text-slate-600">Không yêu cầu điều kiện tiên quyết nào.</span>
          )}
        </div>
        <div className="flex flex-col gap-2 sm:flex-row sm:items-center">
          <select
            value={selectedPrereqId}
            onChange={(e) => setSelectedPrereqId(e.target.value)}
            aria-label="Chọn khóa học tiên quyết"
            className="h-9 w-full min-w-0 rounded-lg border border-slate-300 bg-white px-3 text-sm text-slate-800 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500 sm:w-72"
          >
            <option value="">Chọn khóa học...</option>
            {availablePrereqCourses.map((c) => (
              <option key={c.id} value={c.id}>
                {c.title}
              </option>
            ))}
          </select>
          <Button
            size="sm"
            variant="secondary"
            disabled={!selectedPrereqId || addPrereqMutation.isPending}
            onClick={() => addPrereqMutation.mutate()}
          >
            <Plus size={14} /> Thêm điều kiện
          </Button>
        </div>
        {prereqError && <p role="alert" className="mt-3 rounded-lg bg-rose-50 px-3 py-2 text-sm text-rose-700">{prereqError}</p>}
      </section>

      <Modal title="Gán giáo viên" open={assignOpen} onClose={() => setAssignOpen(false)}>
        <form onSubmit={handleAssignSubmit}>
          {unassignedInstructors.length === 0 ? (
            <p className="mb-4 text-sm text-slate-500">Không còn giáo viên nào để gán (tất cả đã được gán hoặc chưa có giáo viên).</p>
          ) : (
            <select
              required
              value={selectedInstructorId}
              onChange={(e) => setSelectedInstructorId(e.target.value)}
              className="mb-4 h-10 w-full rounded-md border border-slate-300 px-3 text-sm"
            >
              {unassignedInstructors.map((u) => (
                <option key={u.id} value={u.id}>
                  {u.fullName ?? u.email} ({u.email})
                </option>
              ))}
            </select>
          )}
          {assignError && <p className="mb-4 text-sm text-red-600">{assignError}</p>}
          <div className="flex justify-end gap-2">
            <Button type="button" variant="secondary" onClick={() => setAssignOpen(false)}>
              Hủy
            </Button>
            <Button type="submit" disabled={assignMutation.isPending || unassignedInstructors.length === 0}>
              {assignMutation.isPending ? 'Đang gán...' : 'Gán'}
            </Button>
          </div>
        </form>
      </Modal>

      <Modal title="Sửa thông tin khóa học" open={editOpen} onClose={() => setEditOpen(false)} size="wide">
        <form onSubmit={handleEditSubmit} className="space-y-4">
          <section className="rounded-2xl border border-slate-200 bg-slate-50/60 p-4 sm:p-5">
            <h3 className="mb-5 border-l-3 border-indigo-500 pl-3 text-base font-semibold text-slate-900">Thông tin cơ bản</h3>
            <div className="grid gap-x-5 gap-y-4 sm:grid-cols-2">
              <div className="min-w-0">
                <label htmlFor="edit-course-subject" className="mb-2 block text-sm font-medium text-slate-700">Môn học</label>
                <select
                  id="edit-course-subject"
                  required
                  value={editSubjectId}
                  onChange={(e) => setEditSubjectId(e.target.value)}
                  className="h-11 w-full rounded-lg border border-slate-300 bg-white px-3 text-sm outline-none transition focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/15"
                >
                  {subjectsQuery.data?.map((s) => (
                    <option key={s.id} value={s.id}>{s.name}</option>
                  ))}
                </select>
              </div>
              <div className="min-w-0">
                <label htmlFor="edit-course-title" className="mb-2 block text-sm font-medium text-slate-700">Tên khóa học</label>
                <Input id="edit-course-title" required value={editTitle} onChange={(e) => setEditTitle(e.target.value)} className="h-11" />
              </div>
              <div className="min-w-0 sm:col-span-2">
                <label htmlFor="edit-course-description" className="mb-2 block text-sm font-medium text-slate-700">Mô tả / giới thiệu</label>
                <textarea
                  id="edit-course-description"
                  rows={3}
                  value={editDescription}
                  onChange={(e) => setEditDescription(e.target.value)}
                  className="min-h-28 w-full resize-y rounded-lg border border-slate-300 bg-white px-3 py-3 text-sm outline-none transition placeholder:text-slate-400 focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/15"
                />
              </div>
              <div className="min-w-0 sm:col-span-2">
                <label htmlFor="edit-course-learning-mode" className="mb-2 block text-sm font-medium text-slate-700">Chế độ học</label>
                <select
                  id="edit-course-learning-mode"
                  value={editLearningMode}
                  onChange={(e) => setEditLearningMode(e.target.value as LearningMode)}
                  className="h-11 w-full rounded-lg border border-slate-300 bg-white px-3 text-sm outline-none transition focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/15"
                >
                  <option value="FREE_NAVIGATION">Tự do (học bài bất kỳ thứ tự)</option>
                  <option value="SEQUENTIAL">Tuần tự (phải học theo thứ tự)</option>
                </select>
              </div>
            </div>
          </section>

          <section className="rounded-2xl border border-slate-200 bg-slate-50/60 p-4 sm:p-5">
            <h3 className="mb-5 border-l-3 border-indigo-500 pl-3 text-base font-semibold text-slate-900">Quy mô và thời gian</h3>
            <div className="grid gap-x-5 gap-y-4 sm:grid-cols-2">
              <div className="min-w-0">
                <label htmlFor="edit-course-capacity" className="mb-2 block text-sm font-medium text-slate-700">Sĩ số tối đa <span className="text-xs font-normal text-slate-500">(tùy chọn)</span></label>
                <Input id="edit-course-capacity" type="number" min={1} value={editCapacity} onChange={(e) => setEditCapacity(e.target.value)} placeholder="Không giới hạn" className="h-11" />
              </div>
              <div className="min-w-0">
                <label htmlFor="edit-course-fee" className="mb-2 block text-sm font-medium text-slate-700">Học phí (VNĐ) <span className="text-xs font-normal text-slate-500">(tùy chọn)</span></label>
                <Input id="edit-course-fee" type="number" min={0} step={1000} value={editFeeAmount} onChange={(e) => setEditFeeAmount(e.target.value)} placeholder="0 = Miễn phí" className="h-11" />
              </div>
              <div className="min-w-0">
                <label htmlFor="edit-course-start" className="mb-2 block text-sm font-medium text-slate-700">Khai giảng <span className="text-xs font-normal text-slate-500">(tùy chọn)</span></label>
                <Input id="edit-course-start" type="datetime-local" value={editStartAt} onChange={(e) => setEditStartAt(e.target.value)} className="h-11 min-w-0" />
              </div>
              <div className="min-w-0">
                <label htmlFor="edit-course-end" className="mb-2 block text-sm font-medium text-slate-700">Kết thúc <span className="text-xs font-normal text-slate-500">(tùy chọn)</span></label>
                <Input id="edit-course-end" type="datetime-local" value={editEndAt} onChange={(e) => setEditEndAt(e.target.value)} className="h-11 min-w-0" />
              </div>
            </div>
          </section>

          <section className="rounded-2xl border border-slate-200 bg-slate-50/60 p-4 sm:p-5">
            <h3 className="mb-5 border-l-3 border-indigo-500 pl-3 text-base font-semibold text-slate-900">Đánh giá kết quả</h3>
            <div className="grid gap-x-5 gap-y-4 sm:grid-cols-2">
              <div className="min-w-0">
                <label htmlFor="edit-course-quiz-weight" className="mb-2 block text-sm font-medium text-slate-700">Trọng số quiz (%)</label>
                <Input id="edit-course-quiz-weight" type="number" min={0} max={100} value={editQuizWeight} onChange={(e) => setEditQuizWeight(e.target.value)} className="h-11" />
                <p className="mt-2 text-xs leading-5 text-slate-500">Phần còn lại dành cho bài tập.</p>
              </div>
              <div className="min-w-0">
                <label htmlFor="edit-course-passing" className="mb-2 block text-sm font-medium text-slate-700">Điểm đạt tối thiểu (%)</label>
                <Input id="edit-course-passing" type="number" min={0} max={100} value={editPassing} onChange={(e) => setEditPassing(e.target.value)} placeholder="Để trống nếu không áp dụng" className="h-11" />
              </div>
            </div>
            <p className="mt-4 border-t border-slate-200 pt-3 text-xs leading-5 text-slate-500">Chứng chỉ chỉ cấp khi học sinh tự hoàn thành khóa và đạt điểm này (Admin vẫn có thể hoàn thành thủ công).</p>
          </section>

          {editError && <p role="alert" className="rounded-lg bg-red-50 px-3 py-2 text-sm text-red-700">{editError}</p>}

          <div className="flex flex-col-reverse gap-2 pt-2 sm:flex-row sm:justify-end">
            <Button type="button" variant="secondary" onClick={() => setEditOpen(false)} className="w-full sm:w-auto">Hủy</Button>
            <Button type="submit" disabled={editMutation.isPending} className="w-full sm:w-auto">
              {editMutation.isPending ? 'Đang lưu...' : 'Lưu thay đổi'}
            </Button>
          </div>
        </form>
      </Modal>
    </div>
  )
}
