import { useEffect, useMemo, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ArrowDown, ArrowUp, Ban, Download, FileSpreadsheet, ListChecks, Pencil, Plus, QrCode, RefreshCw, Settings2, Ticket, Trash2, UsersRound } from 'lucide-react'
import QRCode from 'qrcode'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import { Tooltip } from '../../../components/ui/Tooltip'
import { downloadCsv } from '../../../lib/csv'
import type {
  AdminUserResponse,
  BatchInviteCodeResponse,
  BloomLevel,
  CourseInstructorResponse,
  CourseLifecycleStatus,
  CoursePrerequisiteResponse,
  CourseResponse,
  InviteCodeResponse,
  InviteCodeType,
  LearningMode,
  LearningOutcomeResponse,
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

const BLOOM_OPTIONS: { value: BloomLevel; label: string }[] = [
  { value: 'REMEMBER', label: 'Nhớ (REMEMBER)' },
  { value: 'UNDERSTAND', label: 'Hiểu (UNDERSTAND)' },
  { value: 'APPLY', label: 'Vận dụng (APPLY)' },
]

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
  const learningOutcomesQuery = useQuery({
    queryKey: ['courses', courseId, 'learning-outcomes'],
    queryFn: () =>
      apiClient.get<LearningOutcomeResponse[]>(`/api/admin/courses/${courseId}/learning-outcomes`).then((r) => r.data),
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

  // --- Course edit modal ---
  const [editOpen, setEditOpen] = useState(false)
  const [editVersion, setEditVersion] = useState<number | undefined>(undefined)
  const [editSubjectId, setEditSubjectId] = useState('')
  const [editTitle, setEditTitle] = useState('')
  const [editDescription, setEditDescription] = useState('')
  const [editCapacity, setEditCapacity] = useState('')
  const [editLearningMode, setEditLearningMode] = useState<LearningMode>('SEQUENTIAL')
  const [editAccessPeriodDays, setEditAccessPeriodDays] = useState('')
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
    setEditLearningMode(course.learningMode ?? 'SEQUENTIAL')
    setEditAccessPeriodDays(course.accessPeriodDays != null ? String(course.accessPeriodDays) : '')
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
        accessPeriodDays: editAccessPeriodDays ? Number(editAccessPeriodDays) : null,
        feeAmount: editFeeAmount ? Number(editFeeAmount) : null,
        quizWeightPercent: Number(editQuizWeight),
        passingPercent: editPassing ? Number(editPassing) : null,
        version: editVersion,
      }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['courses', courseId] })
      queryClient.invalidateQueries({ queryKey: ['courses'] })
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'publish-validation'] })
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
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'publish-validation'] })
      setStatusError(null)
    },
    onError: (err) => setStatusError(getApiErrorMessage(err)),
  })

  // --- Instructors ---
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
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'publish-validation'] })
      setAssignOpen(false)
    },
    onError: (err) => setAssignError(getApiErrorMessage(err)),
  })

  const unassignMutation = useMutation({
    mutationFn: (instructorId: string) => apiClient.delete(`/api/admin/courses/${courseId}/instructors/${instructorId}`),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'instructors'] })
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'publish-validation'] })
    },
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

  // --- Learning Outcomes (M02) ---
  const [loEditing, setLoEditing] = useState<LearningOutcomeResponse | 'new' | null>(null)
  const [loCode, setLoCode] = useState('')
  const [loTitle, setLoTitle] = useState('')
  const [loDescription, setLoDescription] = useState('')
  const [loBloom, setLoBloom] = useState<BloomLevel>('UNDERSTAND')
  const [loError, setLoError] = useState<string | null>(null)

  const orderedOutcomes = useMemo(
    () => [...(learningOutcomesQuery.data ?? [])].sort((a, b) => a.position - b.position),
    [learningOutcomesQuery.data],
  )

  function openCreateLo() {
    setLoEditing('new')
    setLoCode(`LO${orderedOutcomes.length + 1}`)
    setLoTitle('')
    setLoDescription('')
    setLoBloom('UNDERSTAND')
    setLoError(null)
  }

  function openEditLo(lo: LearningOutcomeResponse) {
    setLoEditing(lo)
    setLoCode(lo.code)
    setLoTitle(lo.title)
    setLoDescription(lo.description ?? '')
    setLoBloom(lo.bloomLevel)
    setLoError(null)
  }

  const invalidateLos = () => {
    queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'learning-outcomes'] })
    queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'publish-validation'] })
  }

  const saveLoMutation = useMutation({
    mutationFn: () => {
      const payload = {
        code: loCode.trim(),
        title: loTitle.trim(),
        description: loDescription.trim() || null,
        bloomLevel: loBloom,
        position: loEditing === 'new' ? orderedOutcomes.length : loEditing!.position,
      }
      return loEditing === 'new'
        ? apiClient.post(`/api/admin/courses/${courseId}/learning-outcomes`, payload)
        : apiClient.patch(`/api/admin/courses/${courseId}/learning-outcomes/${loEditing!.id}`, payload)
    },
    onSuccess: () => {
      invalidateLos()
      setLoEditing(null)
    },
    onError: (err) => setLoError(getApiErrorMessage(err)),
  })

  const deleteLoMutation = useMutation({
    mutationFn: (loId: string) => apiClient.delete(`/api/admin/courses/${courseId}/learning-outcomes/${loId}`),
    onSuccess: invalidateLos,
    onError: (err) => window.alert(getApiErrorMessage(err)),
  })

  const reorderLoMutation = useMutation({
    mutationFn: (orderedIds: string[]) =>
      apiClient.patch(`/api/admin/courses/${courseId}/learning-outcomes/reorder`, { orderedIds }),
    onSuccess: invalidateLos,
    onError: (err) => window.alert(getApiErrorMessage(err)),
  })

  function moveLo(index: number, delta: -1 | 1) {
    const nextIndex = index + delta
    if (nextIndex < 0 || nextIndex >= orderedOutcomes.length) return
    const next = [...orderedOutcomes]
    const [moved] = next.splice(index, 1)
    next.splice(nextIndex, 0, moved)
    reorderLoMutation.mutate(next.map((item) => item.id))
  }

  // --- Prerequisites ---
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

  // --- Invite Codes (single, batch, CSV, QR, revoke, reissue) ---
  const [codeMaxUses, setCodeMaxUses] = useState('')
  const [codeActionError, setCodeActionError] = useState<string | null>(null)

  const generateCodeMutation = useMutation({
    mutationFn: () => apiClient.post(`/api/admin/courses/${courseId}/invite-codes`, { maxUses: Number(codeMaxUses) > 0 ? Number(codeMaxUses) : null }),
    onSuccess: () => {
      setCodeActionError(null)
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'invite-codes'] })
    },
    onError: (err) => setCodeActionError(getApiErrorMessage(err)),
  })

  const [batchOpen, setBatchOpen] = useState(false)
  const [batchCount, setBatchCount] = useState('10')
  const [batchCodeType, setBatchCodeType] = useState<InviteCodeType>('ENROLLMENT')
  const [batchExtensionDays, setBatchExtensionDays] = useState('30')
  const [batchMaxUses, setBatchMaxUses] = useState('1')
  const [batchExpiresAt, setBatchExpiresAt] = useState('')
  const [batchResult, setBatchResult] = useState<BatchInviteCodeResponse | null>(null)
  const [batchError, setBatchError] = useState<string | null>(null)

  function openBatchModal() {
    setBatchCount('10')
    setBatchCodeType('ENROLLMENT')
    setBatchExtensionDays('30')
    setBatchMaxUses('1')
    setBatchExpiresAt('')
    setBatchResult(null)
    setBatchError(null)
    setBatchOpen(true)
  }

  const batchMutation = useMutation({
    mutationFn: () =>
      apiClient
        .post<BatchInviteCodeResponse>(`/api/admin/courses/${courseId}/invite-codes/batch`, {
          count: Number(batchCount) || 1,
          codeType: batchCodeType,
          extensionDays: batchCodeType === 'EXTENSION' ? Number(batchExtensionDays) || 1 : null,
          maxUses: batchMaxUses ? Number(batchMaxUses) : null,
          expiresAt: batchExpiresAt ? new Date(batchExpiresAt).toISOString() : null,
        })
        .then((r) => r.data),
    onSuccess: (data) => {
      setBatchResult(data)
      setBatchError(null)
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'invite-codes'] })
    },
    onError: (err) => setBatchError(getApiErrorMessage(err)),
  })

  const [revokeTarget, setRevokeTarget] = useState<InviteCodeResponse | null>(null)
  const [revokeReason, setRevokeReason] = useState('')
  const [revokeError, setRevokeError] = useState<string | null>(null)

  const revokeMutation = useMutation({
    mutationFn: ({ codeId, reason }: { codeId: string; reason: string }) =>
      apiClient.patch(`/api/admin/courses/${courseId}/invite-codes/${codeId}/revoke`, { reason: reason || null }),
    onSuccess: () => {
      setRevokeTarget(null)
      setRevokeReason('')
      setRevokeError(null)
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'invite-codes'] })
    },
    onError: (err) => setRevokeError(getApiErrorMessage(err)),
  })

  const reissueMutation = useMutation({
    mutationFn: (codeId: string) =>
      apiClient.post<InviteCodeResponse>(`/api/admin/courses/${courseId}/invite-codes/${codeId}/reissue`),
    onSuccess: () => {
      setCodeActionError(null)
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'invite-codes'] })
    },
    onError: (err) => setCodeActionError(getApiErrorMessage(err)),
  })

  const [qrCodeTarget, setQrCodeTarget] = useState<InviteCodeResponse | null>(null)
  const [qrDataUrl, setQrDataUrl] = useState<string>('')
  const [qrCopied, setQrCopied] = useState(false)

  const qrEnrollPath = qrCodeTarget ? `/student/explore?courseId=${courseId}&code=${encodeURIComponent(qrCodeTarget.code)}` : ''
  const qrFullUrl = qrEnrollPath && typeof window !== 'undefined' ? `${window.location.origin}${qrEnrollPath}` : qrEnrollPath

  useEffect(() => {
    if (!qrCodeTarget || !qrFullUrl) {
      setQrDataUrl('')
      return
    }
    let cancelled = false
    QRCode.toDataURL(qrFullUrl, { width: 256, margin: 2 })
      .then((url) => {
        if (!cancelled) setQrDataUrl(url)
      })
      .catch(() => {
        if (!cancelled) setQrDataUrl('')
      })
    return () => {
      cancelled = true
    }
  }, [qrCodeTarget, qrFullUrl])

  async function handleExportInviteCsv() {
    setCodeActionError(null)
    try {
      const res = await apiClient.get(`/api/admin/courses/${courseId}/invite-codes/export`, { responseType: 'blob' })
      const url = URL.createObjectURL(res.data as Blob)
      const a = document.createElement('a')
      a.href = url
      a.download = `invite-codes-${courseId}.csv`
      document.body.appendChild(a)
      a.click()
      a.remove()
      URL.revokeObjectURL(url)
    } catch {
      const codes = inviteCodesQuery.data ?? []
      downloadCsv(`invite-codes-${courseId}.csv`, [
        ['Mã', 'Loại', 'Gia hạn (ngày)', 'Đã dùng', 'Tối đa', 'Trạng thái', 'Hết hạn', 'Link tham gia'],
        ...codes.map((c) => [
          c.code,
          c.codeType ?? 'ENROLLMENT',
          c.extensionDays ?? '',
          c.usedCount,
          c.maxUses ?? 'Không giới hạn',
          c.active ? 'ACTIVE' : 'DISABLED',
          c.expiresAt ?? '',
          `${window.location.origin}/student/explore?courseId=${courseId}&code=${encodeURIComponent(c.code)}`,
        ]),
      ])
    }
  }

  function downloadBatchCsv(data: BatchInviteCodeResponse) {
    downloadCsv(`invite-batch-${data.batchId.slice(0, 8)}.csv`, [
      ['Mã', 'Loại', 'Gia hạn (ngày)', 'Tối đa', 'Hết hạn', 'Link QR'],
      ...data.codes.map((c) => [
        c.code,
        c.codeType ?? data.codeType,
        c.extensionDays ?? '',
        c.maxUses ?? 'Không giới hạn',
        c.expiresAt ?? '',
        `${window.location.origin}/student/explore?courseId=${courseId}&code=${encodeURIComponent(c.code)}`,
      ]),
    ])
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

      {/* Learning Outcomes (LO & Bloom) */}
      <section className="surface p-5 sm:p-6">
        <div className="mb-4 flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
          <div>
            <h2 className="text-lg font-bold text-slate-900">Chuẩn đầu ra (Learning Outcomes &amp; Bloom)</h2>
            <p className="text-xs text-slate-500">
              Khi khóa học có chuẩn đầu ra, hệ thống kiểm tra độ phủ bài học và câu hỏi trước khi công khai.
            </p>
          </div>
          <Button size="sm" onClick={openCreateLo} className="self-start sm:self-auto">
            <Plus size={16} /> Thêm chuẩn đầu ra
          </Button>
        </div>
        <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white">
          <table className="w-full text-left text-sm">
            <thead className="bg-slate-50 text-slate-600">
              <tr>
                <th className="px-4 py-3 font-medium">Mã LO</th>
                <th className="px-4 py-3 font-medium">Nội dung chuẩn đầu ra</th>
                <th className="px-4 py-3 font-medium">Mức Bloom</th>
                <th className="px-4 py-3 text-right font-medium">Thao tác</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {orderedOutcomes.map((lo, idx) => (
                <tr key={lo.id}>
                  <td className="px-4 py-3 font-mono font-semibold text-indigo-700">{lo.code}</td>
                  <td className="px-4 py-3">
                    <div className="font-medium text-slate-900">{lo.title}</div>
                    {lo.description && <div className="text-xs text-slate-500">{lo.description}</div>}
                  </td>
                  <td className="px-4 py-3">
                    <Badge status={lo.bloomLevel} />
                  </td>
                  <td className="px-4 py-3 text-right">
                    <div className="inline-flex items-center gap-1">
                      <button
                        type="button"
                        disabled={idx === 0 || reorderLoMutation.isPending}
                        onClick={() => moveLo(idx, -1)}
                        className="p-1 text-slate-400 hover:text-slate-700 disabled:opacity-30"
                        aria-label="Lên"
                      >
                        <ArrowUp size={14} />
                      </button>
                      <button
                        type="button"
                        disabled={idx === orderedOutcomes.length - 1 || reorderLoMutation.isPending}
                        onClick={() => moveLo(idx, 1)}
                        className="p-1 text-slate-400 hover:text-slate-700 disabled:opacity-30"
                        aria-label="Xuống"
                      >
                        <ArrowDown size={14} />
                      </button>
                      <button
                        type="button"
                        onClick={() => openEditLo(lo)}
                        className="p-1 text-slate-400 hover:text-slate-700"
                        aria-label="Sửa LO"
                      >
                        <Pencil size={14} />
                      </button>
                      <button
                        type="button"
                        onClick={() => deleteLoMutation.mutate(lo.id)}
                        className="p-1 text-slate-400 hover:text-red-600"
                        aria-label="Xóa LO"
                      >
                        <Trash2 size={14} />
                      </button>
                    </div>
                  </td>
                </tr>
              ))}
              {orderedOutcomes.length === 0 && (
                <tr>
                  <td className="px-4 py-6 text-slate-600" colSpan={4}>
                    Chưa có chuẩn đầu ra nào.
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
      </section>

      {/* Assigned instructors */}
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

      {/* Invite codes */}
      <section className="surface p-5 sm:p-6">
        <div className="mb-4 flex flex-col gap-4 lg:flex-row lg:items-center lg:justify-between">
          <div className="flex items-center gap-3">
            <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-teal-50 text-teal-700"><Ticket size={19} aria-hidden="true" /></span>
            <h2 className="text-lg font-bold text-slate-900">Mã kích hoạt &amp; gia hạn khóa học</h2>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <input
              type="number"
              min={1}
              value={codeMaxUses}
              onChange={(e) => setCodeMaxUses(e.target.value)}
              placeholder="Số lượt dùng (trống = ∞)"
              className="h-9 w-48 rounded-lg border border-slate-300 bg-white px-3 text-sm text-slate-800 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500"
              aria-label="Số lượt dùng tối đa của mã"
            />
            <Button size="sm" disabled={generateCodeMutation.isPending} onClick={() => generateCodeMutation.mutate()}>
              <Plus size={16} /> Sinh mã mới
            </Button>
            <Button size="sm" variant="secondary" onClick={openBatchModal}>
              <FileSpreadsheet size={15} /> Sinh hàng loạt (CSV/QR)
            </Button>
            <Button size="sm" variant="secondary" onClick={handleExportInviteCsv}>
              <Download size={15} /> Xuất CSV
            </Button>
          </div>
        </div>
        {codeActionError && <p role="alert" className="mb-3 rounded-lg bg-rose-50 px-3 py-2 text-sm text-rose-700">{codeActionError}</p>}
        <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white">
          <table className="w-full text-left text-sm">
            <thead className="bg-slate-50 text-slate-600">
              <tr>
                <th className="px-4 py-3 font-medium">Mã</th>
                <th className="px-4 py-3 font-medium">Loại</th>
                <th className="px-4 py-3 font-medium">Trạng thái</th>
                <th className="px-4 py-3 text-right font-medium">Thao tác</th>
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
                  <td className="px-4 py-3">
                    <div className="font-mono font-medium text-slate-900">{code.code}</div>
                    {code.reissuedFromId && (
                      <div className="text-[11px] text-slate-400">Cấp lại từ mã cũ</div>
                    )}
                    {code.revokedReason && (
                      <div className="text-[11px] text-rose-600">Lý do thu hồi: {code.revokedReason}</div>
                    )}
                  </td>
                  <td className="px-4 py-3 text-xs text-slate-600">
                    {code.codeType === 'EXTENSION' ? (
                      <span className="rounded-full bg-amber-50 px-2 py-0.5 font-medium text-amber-800">
                        Gia hạn (+{code.extensionDays ?? 0} ngày)
                      </span>
                    ) : (
                      <span className="rounded-full bg-indigo-50 px-2 py-0.5 font-medium text-indigo-700">
                        Ghi danh
                      </span>
                    )}
                  </td>
                  <td className="px-4 py-3">
                    <Badge status={code.active ? 'ACTIVE' : 'DISABLED'} />
                    <span className="ml-2 text-xs text-slate-600">
                      {code.usedCount}/{code.maxUses ?? '∞'} lượt
                    </span>
                    {code.expiresAt && (
                      <div className="mt-0.5 text-[11px] text-slate-400">
                        Hạn: {new Date(code.expiresAt).toLocaleDateString('vi-VN')}
                      </div>
                    )}
                  </td>
                  <td className="px-4 py-3 text-right">
                    <div className="inline-flex items-center gap-2">
                      <Tooltip content="Xem mã QR">
                        <button
                          type="button"
                          onClick={() => {
                            setQrCopied(false)
                            setQrCodeTarget(code)
                          }}
                          className="inline-flex items-center gap-1 rounded border border-slate-200 px-2 py-1 text-xs text-slate-600 hover:bg-slate-50"
                        >
                          <QrCode size={13} /> QR
                        </button>
                      </Tooltip>
                      {code.active && (
                        <button
                          type="button"
                          onClick={() => {
                            setRevokeReason('')
                            setRevokeError(null)
                            setRevokeTarget(code)
                          }}
                          className="inline-flex items-center gap-1 rounded border border-rose-200 px-2 py-1 text-xs text-rose-600 hover:bg-rose-50"
                        >
                          <Ban size={13} /> Thu hồi
                        </button>
                      )}
                      <button
                        type="button"
                        disabled={reissueMutation.isPending}
                        onClick={() => reissueMutation.mutate(code.id)}
                        className="inline-flex items-center gap-1 rounded border border-indigo-200 px-2 py-1 text-xs text-indigo-700 hover:bg-indigo-50 disabled:opacity-50"
                      >
                        <RefreshCw size={13} /> Cấp lại
                      </button>
                    </div>
                  </td>
                </tr>
              ))}
              {inviteCodesQuery.data?.length === 0 && (
                <tr>
                  <td className="px-4 py-6 text-slate-600" colSpan={4}>
                    Chưa có mã nào — sinh mã để gửi cho học sinh.
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
      </section>

      {/* Prerequisites */}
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

      {/* Learning Outcome Modal */}
      <Modal
        title={loEditing === 'new' ? 'Thêm chuẩn đầu ra (LO)' : 'Sửa chuẩn đầu ra (LO)'}
        open={loEditing !== null}
        onClose={() => setLoEditing(null)}
      >
        <form
          onSubmit={(e) => {
            e.preventDefault()
            saveLoMutation.mutate()
          }}
        >
          <div className="mb-4 grid grid-cols-2 gap-3">
            <div>
              <label className="mb-1 block text-sm font-medium text-slate-700">Mã LO (duy nhất)</label>
              <Input required maxLength={32} value={loCode} onChange={(e) => setLoCode(e.target.value)} placeholder="LO1" />
            </div>
            <div>
              <label className="mb-1 block text-sm font-medium text-slate-700">Mức nhận thức Bloom</label>
              <select
                value={loBloom}
                onChange={(e) => setLoBloom(e.target.value as BloomLevel)}
                className="h-10 w-full rounded-md border border-slate-300 px-3 text-sm"
              >
                {BLOOM_OPTIONS.map((opt) => (
                  <option key={opt.value} value={opt.value}>
                    {opt.label}
                  </option>
                ))}
              </select>
            </div>
          </div>

          <label className="mb-1 block text-sm font-medium text-slate-700">Tiêu đề chuẩn đầu ra</label>
          <Input required value={loTitle} onChange={(e) => setLoTitle(e.target.value)} className="mb-4" placeholder="VD: Hiểu và vận dụng cấu trúc dữ liệu cơ bản" />

          <label className="mb-1 block text-sm font-medium text-slate-700">Mô tả chi tiết (tùy chọn)</label>
          <textarea
            rows={3}
            value={loDescription}
            onChange={(e) => setLoDescription(e.target.value)}
            className="mb-4 w-full rounded-md border border-slate-300 px-3 py-2 text-sm"
          />

          {loError && <p className="mb-4 text-sm text-red-600">{loError}</p>}
          <div className="flex justify-end gap-2">
            <Button type="button" variant="secondary" onClick={() => setLoEditing(null)}>
              Hủy
            </Button>
            <Button type="submit" disabled={saveLoMutation.isPending}>
              {saveLoMutation.isPending ? 'Đang lưu...' : 'Lưu'}
            </Button>
          </div>
        </form>
      </Modal>

      {/* Batch Invite Code Modal */}
      <Modal title="Sinh mã kích hoạt hàng loạt" open={batchOpen} onClose={() => setBatchOpen(false)} size="xl">
        <form
          onSubmit={(e) => {
            e.preventDefault()
            batchMutation.mutate()
          }}
        >
          <div className="mb-4 grid grid-cols-2 gap-3">
            <div>
              <label className="mb-1 block text-sm font-medium text-slate-700">Số lượng mã (1–500)</label>
              <Input type="number" min={1} max={500} required value={batchCount} onChange={(e) => setBatchCount(e.target.value)} />
            </div>
            <div>
              <label className="mb-1 block text-sm font-medium text-slate-700">Loại mã</label>
              <select
                value={batchCodeType}
                onChange={(e) => setBatchCodeType(e.target.value as InviteCodeType)}
                className="h-10 w-full rounded-md border border-slate-300 px-3 text-sm"
              >
                <option value="ENROLLMENT">Ghi danh khóa học (ENROLLMENT)</option>
                <option value="EXTENSION">Gia hạn thời gian học (EXTENSION)</option>
              </select>
            </div>
            {batchCodeType === 'EXTENSION' && (
              <div>
                <label className="mb-1 block text-sm font-medium text-slate-700">Số ngày gia hạn</label>
                <Input type="number" min={1} required value={batchExtensionDays} onChange={(e) => setBatchExtensionDays(e.target.value)} />
              </div>
            )}
            <div>
              <label className="mb-1 block text-sm font-medium text-slate-700">Lượt dùng tối đa / mã</label>
              <Input type="number" min={1} value={batchMaxUses} onChange={(e) => setBatchMaxUses(e.target.value)} placeholder="Trống = không giới hạn" />
            </div>
            <div>
              <label className="mb-1 block text-sm font-medium text-slate-700">Hạn sử dụng mã (tùy chọn)</label>
              <Input type="datetime-local" value={batchExpiresAt} onChange={(e) => setBatchExpiresAt(e.target.value)} />
            </div>
          </div>

          {batchError && <p className="mb-3 text-sm text-red-600">{batchError}</p>}

          <div className="flex justify-end gap-2">
            <Button type="button" variant="secondary" onClick={() => setBatchOpen(false)}>
              Đóng
            </Button>
            <Button type="submit" disabled={batchMutation.isPending}>
              {batchMutation.isPending ? 'Đang tạo lô mã...' : 'Tạo lô mã'}
            </Button>
          </div>
        </form>

        {batchResult && (
          <div className="mt-5 border-t border-slate-200 pt-4">
            <div className="mb-2 flex items-center justify-between">
              <span className="text-sm font-semibold text-emerald-700">
                Đã tạo thành công {batchResult.count} mã ({batchResult.codeType})
              </span>
              <Button size="sm" variant="secondary" onClick={() => downloadBatchCsv(batchResult)}>
                <Download size={14} /> Tải CSV lô này
              </Button>
            </div>
            <div className="max-h-56 overflow-y-auto rounded-md border border-slate-200">
              <table className="w-full text-left text-xs">
                <thead className="bg-slate-50 text-slate-500">
                  <tr>
                    <th className="px-3 py-2">Mã</th>
                    <th className="px-3 py-2">Lượt tối đa</th>
                    <th className="px-3 py-2 text-right">QR</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {batchResult.codes.map((c) => (
                    <tr key={c.id}>
                      <td className="px-3 py-1.5 font-mono font-medium">{c.code}</td>
                      <td className="px-3 py-1.5 text-slate-500">{c.maxUses ?? '∞'}</td>
                      <td className="px-3 py-1.5 text-right">
                        <button
                          type="button"
                          onClick={() => {
                            setQrCopied(false)
                            setQrCodeTarget(c)
                          }}
                          className="text-indigo-600 hover:underline"
                        >
                          Xem QR
                        </button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
        )}
      </Modal>

      {/* QR Code Modal */}
      <Modal title={`Mã QR — ${qrCodeTarget?.code ?? ''}`} open={qrCodeTarget !== null} onClose={() => setQrCodeTarget(null)} size="md">
        {qrCodeTarget && (
          <div className="flex flex-col items-center text-center">
            {qrDataUrl ? (
              <img src={qrDataUrl} alt={`QR code ${qrCodeTarget.code}`} className="mb-3 h-56 w-56 rounded-lg border border-slate-200 p-2" />
            ) : (
              <p className="mb-3 text-sm text-slate-400">Đang tạo mã QR...</p>
            )}
            <p className="mb-1 font-mono text-base font-bold text-slate-900">{qrCodeTarget.code}</p>
            <p className="mb-4 break-all rounded bg-slate-50 px-3 py-2 text-xs text-slate-600">{qrFullUrl}</p>
            <div className="flex flex-wrap justify-center gap-2">
              <Button
                type="button"
                variant="secondary"
                size="sm"
                onClick={() => {
                  navigator.clipboard?.writeText(qrFullUrl).then(() => setQrCopied(true)).catch(() => undefined)
                }}
              >
                {qrCopied ? 'Đã sao chép link!' : 'Sao chép link tham gia'}
              </Button>
              {qrDataUrl && (
                <a
                  href={qrDataUrl}
                  download={`qr-${qrCodeTarget.code}.png`}
                  className="inline-flex h-8 items-center gap-1 rounded-lg bg-brand-gradient px-3 text-sm font-semibold text-white"
                >
                  <Download size={14} /> Tải ảnh QR
                </a>
              )}
            </div>
          </div>
        )}
      </Modal>

      {/* Revoke Code Modal */}
      <Modal title={`Thu hồi mã ${revokeTarget?.code ?? ''}`} open={revokeTarget !== null} onClose={() => setRevokeTarget(null)} size="md">
        <form
          onSubmit={(e) => {
            e.preventDefault()
            if (revokeTarget) revokeMutation.mutate({ codeId: revokeTarget.id, reason: revokeReason })
          }}
        >
          <label className="mb-1 block text-sm font-medium text-slate-700">Lý do thu hồi</label>
          <Input
            required
            value={revokeReason}
            onChange={(e) => setRevokeReason(e.target.value)}
            placeholder="VD: Phát nhầm lớp / hết hạn chiến dịch"
            className="mb-4"
          />
          {revokeError && <p className="mb-3 text-sm text-red-600">{revokeError}</p>}
          <div className="flex justify-end gap-2">
            <Button type="button" variant="secondary" onClick={() => setRevokeTarget(null)}>
              Hủy
            </Button>
            <Button type="submit" variant="danger" disabled={revokeMutation.isPending}>
              {revokeMutation.isPending ? 'Đang thu hồi...' : 'Xác nhận thu hồi'}
            </Button>
          </div>
        </form>
      </Modal>

      {/* Assign Instructor Modal */}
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

      {/* Edit Course Modal */}
      <Modal title="Sửa thông tin khóa học" open={editOpen} onClose={() => setEditOpen(false)} size="wide">
        <form onSubmit={handleEditSubmit} className="space-y-4">
          <section className="rounded-2xl border border-slate-200 bg-slate-50/60 p-4 sm:p-5">
            <h3 className="mb-5 border-l-3 border-indigo-500 pl-3 text-base font-semibold text-slate-900">Thông tin cơ bản</h3>
            <div className="grid gap-x-5 gap-y-4 sm:grid-cols-2">
              <div className="min-w-0">
                <label htmlFor="edit-course-subject" className="mb-2 block text-sm font-medium text-slate-700">Lĩnh vực</label>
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
                <label htmlFor="edit-course-access-days" className="mb-2 block text-sm font-medium text-slate-700">Thời hạn truy cập (ngày) <span className="text-xs font-normal text-slate-500">(tùy chọn)</span></label>
                <Input id="edit-course-access-days" type="number" min={1} value={editAccessPeriodDays} onChange={(e) => setEditAccessPeriodDays(e.target.value)} placeholder="VD: 180" className="h-11" />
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
