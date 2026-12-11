import { useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import type {
  ContentFlagCategory,
  ContentFlagResponse,
  ContentFlagStatus,
  ContentFlagTargetType,
  PageResponse,
} from '../../types/api'
import { Badge } from '../../components/Badge'
import { Button } from '../../components/ui/Button'
import { Modal } from '../../components/ui/Modal'

const CATEGORY_LABEL: Record<ContentFlagCategory, string> = {
  CONTENT_ERROR: 'Sai sót nội dung',
  RUBRIC_ISSUE: 'Lỗi Rubric / tiêu chí',
  BROKEN_MEDIA: 'Video / tài liệu lỗi',
  OTHER: 'Vấn đề khác',
}

const TARGET_LABEL: Record<ContentFlagTargetType, string> = {
  LESSON: 'Bài học',
  LESSON_CONTENT: 'Nội dung bài học',
  QUIZ: 'Quiz',
  ASSIGNMENT: 'Bài tập',
  RUBRIC: 'Rubric',
}

const STATUS_ACTIONS: { value: ContentFlagStatus; label: string }[] = [
  { value: 'IN_REVIEW', label: 'Đang xem xét (IN_REVIEW)' },
  { value: 'RESOLVED', label: 'Đã xử lý xong (RESOLVED)' },
  { value: 'DISMISSED', label: 'Bỏ qua / Không hợp lệ (DISMISSED)' },
]

export function ContentFlagsPage() {
  const queryClient = useQueryClient()
  const [statusFilter, setStatusFilter] = useState<ContentFlagStatus | ''>('')
  const [selectedFlag, setSelectedFlag] = useState<ContentFlagResponse | null>(null)
  const [nextStatus, setNextStatus] = useState<ContentFlagStatus>('RESOLVED')
  const [resolutionNote, setResolutionNote] = useState('')
  const [modalError, setModalError] = useState<string | null>(null)

  const flagsQuery = useQuery({
    queryKey: ['admin', 'content-flags', statusFilter],
    queryFn: async () => {
      const res = await apiClient.get<ContentFlagResponse[] | PageResponse<ContentFlagResponse>>(
        '/api/admin/content-flags',
        { params: statusFilter ? { status: statusFilter } : undefined },
      )
      return Array.isArray(res.data) ? res.data : res.data.items
    },
  })

  const updateMutation = useMutation({
    mutationFn: () =>
      apiClient.patch(`/api/admin/content-flags/${selectedFlag!.id}`, {
        status: nextStatus,
        resolutionNote: resolutionNote.trim() || null,
        version: selectedFlag!.version,
      }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['admin', 'content-flags'] })
      setSelectedFlag(null)
      setResolutionNote('')
      setModalError(null)
    },
    onError: (err) => setModalError(getApiErrorMessage(err)),
  })

  function openResolveModal(flag: ContentFlagResponse) {
    setSelectedFlag(flag)
    setNextStatus(flag.status === 'OPEN' ? 'IN_REVIEW' : 'RESOLVED')
    setResolutionNote(flag.resolutionNote ?? '')
    setModalError(null)
  }

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    if (!selectedFlag) return
    updateMutation.mutate()
  }

  const flags = flagsQuery.data ?? []

  return (
    <div>
      <div className="mb-6 flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-extrabold tracking-tight text-slate-900">Báo lỗi nội dung &amp; Rubric</h1>
          <p className="text-sm text-slate-500">
            Tiếp nhận và xử lý phản hồi từ giáo viên về nội dung bài giảng, media lỗi hoặc rubric chấm điểm.
          </p>
        </div>
        <select
          value={statusFilter}
          onChange={(e) => setStatusFilter(e.target.value as ContentFlagStatus | '')}
          className="h-9 rounded-md border border-slate-300 px-3 text-sm"
          aria-label="Lọc trạng thái báo lỗi"
        >
          <option value="">Tất cả trạng thái</option>
          <option value="OPEN">Đang chờ xử lý (OPEN)</option>
          <option value="IN_REVIEW">Đang xem xét (IN_REVIEW)</option>
          <option value="RESOLVED">Đã xử lý (RESOLVED)</option>
          <option value="DISMISSED">Đã bỏ qua (DISMISSED)</option>
        </select>
      </div>

      {flagsQuery.isError && (
        <p className="mb-4 text-sm text-rose-600">{getApiErrorMessage(flagsQuery.error)}</p>
      )}

      <div className="overflow-hidden rounded-lg border border-slate-200 bg-white">
        <table className="w-full text-left text-sm">
          <thead className="bg-slate-50 text-slate-500">
            <tr>
              <th className="px-4 py-3 font-medium">Thời gian</th>
              <th className="px-4 py-3 font-medium">Đối tượng / Khóa học</th>
              <th className="px-4 py-3 font-medium">Loại lỗi &amp; Mô tả</th>
              <th className="px-4 py-3 font-medium">Người báo cáo</th>
              <th className="px-4 py-3 font-medium">Trạng thái</th>
              <th className="px-4 py-3 text-right font-medium">Thao tác</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {flagsQuery.isLoading && (
              <tr>
                <td className="px-4 py-6 text-slate-400" colSpan={6}>
                  Đang tải...
                </td>
              </tr>
            )}
            {flags.map((flag) => (
              <tr key={flag.id} className="hover:bg-slate-50">
                <td className="px-4 py-3 text-xs text-slate-500">
                  {new Date(flag.createdAt).toLocaleString('vi-VN')}
                </td>
                <td className="px-4 py-3">
                  <div className="font-medium text-slate-900">{TARGET_LABEL[flag.targetType] ?? flag.targetType}</div>
                  <Link
                    to={`/admin/courses/${flag.courseId}?tab=content`}
                    className="text-xs text-indigo-600 hover:underline"
                  >
                    Mở khóa học ({flag.courseId.slice(0, 8)}…)
                  </Link>
                </td>
                <td className="px-4 py-3">
                  <div className="text-xs font-semibold text-slate-700">
                    {CATEGORY_LABEL[flag.category] ?? flag.category}
                  </div>
                  <p className="mt-0.5 max-w-md text-slate-700">{flag.description}</p>
                  {flag.resolutionNote && (
                    <p className="mt-1 text-xs text-slate-500">Ghi chú xử lý: {flag.resolutionNote}</p>
                  )}
                </td>
                <td className="px-4 py-3 text-xs text-slate-600">
                  {flag.reportedByName || flag.reportedByEmail || flag.reportedBy}
                </td>
                <td className="px-4 py-3">
                  <Badge status={flag.status} />
                </td>
                <td className="px-4 py-3 text-right">
                  <Button size="sm" variant="secondary" onClick={() => openResolveModal(flag)}>
                    Cập nhật / Xử lý
                  </Button>
                </td>
              </tr>
            ))}
            {!flagsQuery.isLoading && flags.length === 0 && (
              <tr>
                <td className="px-4 py-6 text-center text-slate-400" colSpan={6}>
                  Không có báo lỗi nội dung nào.
                </td>
              </tr>
            )}
          </tbody>
        </table>
      </div>

      <Modal title="Xử lý báo lỗi nội dung" open={selectedFlag !== null} onClose={() => setSelectedFlag(null)}>
        {selectedFlag && (
          <form onSubmit={handleSubmit}>
            <div className="mb-4 rounded-md border border-slate-200 bg-slate-50 p-3 text-xs text-slate-700">
              <div className="font-semibold">
                {TARGET_LABEL[selectedFlag.targetType]} · {CATEGORY_LABEL[selectedFlag.category]}
              </div>
              <p className="mt-1">{selectedFlag.description}</p>
            </div>

            <label className="mb-1 block text-sm font-medium text-slate-700">Trạng thái mới</label>
            <select
              value={nextStatus}
              onChange={(e) => setNextStatus(e.target.value as ContentFlagStatus)}
              className="mb-4 h-10 w-full rounded-md border border-slate-300 px-3 text-sm"
            >
              {STATUS_ACTIONS.map((opt) => (
                <option key={opt.value} value={opt.value}>
                  {opt.label}
                </option>
              ))}
            </select>

            <label className="mb-1 block text-sm font-medium text-slate-700">Ghi chú xử lý</label>
            <textarea
              rows={3}
              value={resolutionNote}
              onChange={(e) => setResolutionNote(e.target.value)}
              placeholder="Mô tả nội dung đã chỉnh sửa hoặc lý do bỏ qua..."
              className="mb-4 w-full rounded-md border border-slate-300 px-3 py-2 text-sm"
            />

            {modalError && <p className="mb-4 text-sm text-rose-600">{modalError}</p>}

            <div className="flex justify-end gap-2">
              <Button type="button" variant="secondary" onClick={() => setSelectedFlag(null)}>
                Hủy
              </Button>
              <Button type="submit" disabled={updateMutation.isPending}>
                {updateMutation.isPending ? 'Đang lưu...' : 'Xác nhận'}
              </Button>
            </div>
          </form>
        )}
      </Modal>
    </div>
  )
}
