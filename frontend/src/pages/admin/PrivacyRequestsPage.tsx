import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import type { PageResponse, PrivacyRequestResponse, PrivacyRequestStatus } from '../../types/api'
import { Badge } from '../../components/Badge'
import { Button } from '../../components/ui/Button'
import { Modal } from '../../components/ui/Modal'

export function PrivacyRequestsPage() {
  const queryClient = useQueryClient()
  const [status, setStatus] = useState<PrivacyRequestStatus | ''>('PENDING')
  const [page, setPage] = useState(0)
  const [error, setError] = useState<string | null>(null)
  const [rejectTarget, setRejectTarget] = useState<PrivacyRequestResponse | null>(null)
  const [rejectNote, setRejectNote] = useState('')

  const params = new URLSearchParams({ page: String(page), size: '20' })
  if (status) params.set('status', status)

  const query = useQuery({
    queryKey: ['admin', 'privacy-requests', status, page],
    queryFn: () =>
      apiClient.get<PageResponse<PrivacyRequestResponse>>(`/api/admin/privacy-requests?${params.toString()}`).then((r) => r.data),
  })

  const approve = useMutation({
    mutationFn: (id: string) => apiClient.post(`/api/admin/privacy-requests/${id}/approve`, {}),
    onSuccess: () => {
      setError(null)
      queryClient.invalidateQueries({ queryKey: ['admin', 'privacy-requests'] })
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  const reject = useMutation({
    mutationFn: ({ id, note }: { id: string; note: string }) =>
      apiClient.post(`/api/admin/privacy-requests/${id}/reject`, { adminNote: note }),
    onSuccess: () => {
      setRejectTarget(null)
      setRejectNote('')
      setError(null)
      queryClient.invalidateQueries({ queryKey: ['admin', 'privacy-requests'] })
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  const result = query.data

  return (
    <div>
      <div className="mb-6 flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-extrabold tracking-tight text-slate-900">Yêu cầu quyền riêng tư (Luật 91/2025)</h1>
          <p className="text-sm text-slate-500">Phê duyệt ẩn danh hóa dữ liệu cá nhân hoặc theo dõi tự khóa tài khoản.</p>
        </div>
        <select
          value={status}
          onChange={(e) => { setStatus(e.target.value as PrivacyRequestStatus | ''); setPage(0) }}
          className="h-9 rounded-md border border-slate-300 px-3 text-sm"
        >
          <option value="">Tất cả trạng thái</option>
          <option value="PENDING">Đang chờ</option>
          <option value="APPROVED">Đã phê duyệt</option>
          <option value="REJECTED">Bị từ chối</option>
          <option value="CANCELLED">Đã hủy</option>
        </select>
      </div>

      {error && <p className="mb-4 text-sm text-red-600">{error}</p>}

      <div className="overflow-hidden rounded-lg border border-slate-200 bg-white">
        <table className="w-full text-left text-sm">
          <thead className="bg-slate-50 text-slate-500">
            <tr>
              <th className="px-4 py-3 font-medium">Người dùng</th>
              <th className="px-4 py-3 font-medium">Loại yêu cầu</th>
              <th className="px-4 py-3 font-medium">Trạng thái</th>
              <th className="px-4 py-3 font-medium">Lý do</th>
              <th className="px-4 py-3 font-medium">Thời gian</th>
              <th className="px-4 py-3" />
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {query.isLoading && <tr><td className="px-4 py-6 text-slate-400" colSpan={6}>Đang tải...</td></tr>}
            {result?.items.map((r) => (
              <tr key={r.id}>
                <td className="px-4 py-3 font-medium text-slate-900">
                  <Link to={`/admin/users/${r.userId}`} className="hover:underline">{r.userEmail}</Link>
                </td>
                <td className="px-4 py-3">{r.requestType === 'DELETE' ? 'Xóa / ẩn danh PII' : 'Tự khóa tài khoản'}</td>
                <td className="px-4 py-3"><Badge status={r.status} /></td>
                <td className="px-4 py-3 text-slate-600">{r.reason ?? '—'}</td>
                <td className="px-4 py-3 text-xs text-slate-500">{new Date(r.requestedAt).toLocaleString('vi-VN')}</td>
                <td className="px-4 py-3 text-right">
                  {r.status === 'PENDING' && r.requestType === 'DELETE' && (
                    <div className="flex justify-end gap-2">
                      <Button
                        size="sm"
                        variant="danger"
                        disabled={approve.isPending}
                        onClick={() => {
                          if (window.confirm('Phê duyệt ẩn danh hóa dữ liệu cá nhân? Hành động KHÔNG thể hoàn tác.')) {
                            approve.mutate(r.id)
                          }
                        }}
                      >
                        Phê duyệt xóa PII
                      </Button>
                      <Button
                        size="sm"
                        variant="secondary"
                        onClick={() => { setRejectNote(''); setRejectTarget(r) }}
                      >
                        Từ chối
                      </Button>
                    </div>
                  )}
                </td>
              </tr>
            ))}
            {result?.items.length === 0 && (
              <tr><td className="px-4 py-6 text-slate-400" colSpan={6}>Không có yêu cầu nào.</td></tr>
            )}
          </tbody>
        </table>
      </div>

      <Modal title="Từ chối yêu cầu xóa dữ liệu" open={rejectTarget !== null} onClose={() => setRejectTarget(null)}>
        <form
          onSubmit={(e) => {
            e.preventDefault()
            if (rejectTarget) reject.mutate({ id: rejectTarget.id, note: rejectNote })
          }}
        >
          <label className="mb-1 block text-sm font-medium text-slate-700">Lý do từ chối</label>
          <textarea
            required
            rows={3}
            value={rejectNote}
            onChange={(e) => setRejectNote(e.target.value)}
            className="mb-4 w-full rounded-md border border-slate-300 px-3 py-2 text-sm"
          />
          <div className="flex justify-end gap-2">
            <Button type="button" variant="secondary" onClick={() => setRejectTarget(null)}>Hủy</Button>
            <Button type="submit" disabled={reject.isPending}>Xác nhận từ chối</Button>
          </div>
        </form>
      </Modal>
    </div>
  )
}
