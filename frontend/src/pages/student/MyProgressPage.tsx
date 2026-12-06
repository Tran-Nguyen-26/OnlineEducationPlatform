import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router-dom'
import { GraduationCap } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import type { MyProgressResponse } from '../../types/api'
import { Badge } from '../../components/Badge'
import { Button } from '../../components/ui/Button'
import { Modal } from '../../components/ui/Modal'
import { ProgressRing } from '../../components/ui/ProgressRing'
import { coverFor } from '../../lib/cover'

export function MyProgressPage() {
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const progressQuery = useQuery({
    queryKey: ['student', 'progress'],
    queryFn: () => apiClient.get<MyProgressResponse[]>('/api/enrollments/progress').then((r) => r.data),
  })

  const [withdrawing, setWithdrawing] = useState<MyProgressResponse | null>(null)
  const [withdrawError, setWithdrawError] = useState<string | null>(null)

  const withdrawMutation = useMutation({
    mutationFn: (enrollmentId: string) => apiClient.post(`/api/enrollments/${enrollmentId}/withdraw`),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['student', 'progress'] })
      queryClient.invalidateQueries({ queryKey: ['student', 'courses'] })
      setWithdrawing(null)
    },
    onError: (err) => setWithdrawError(getApiErrorMessage(err)),
  })

  const items = progressQuery.data ?? []
  const overallPercent = items.length === 0 ? 0
    : Math.round((items.reduce((sum, i) => sum + i.percent, 0) / items.length) * 10) / 10

  return (
    <div className="mx-auto max-w-[1320px]">
      <p className="mb-1 text-xs font-bold tracking-[0.12em] text-indigo-700 uppercase">Lộ trình của bạn</p>
      <h1 className="text-3xl font-extrabold tracking-tight text-slate-950">Khóa học của tôi</h1>
      <p className="mb-6 mt-2 text-sm text-slate-600">Theo dõi tiến độ, trạng thái ghi danh và học phí của các khóa học.</p>

      {progressQuery.isLoading && <div className="mb-5 animate-pulse rounded-2xl bg-white p-5 text-sm text-slate-500">Đang tải tiến độ học tập…</div>}
      {progressQuery.isError && <p role="alert" className="mb-5 rounded-2xl border border-rose-200 bg-rose-50 p-4 text-sm text-rose-800">{getApiErrorMessage(progressQuery.error)}</p>}

      {items.length > 0 && (
        <div className="mb-6 rounded-2xl border border-indigo-100 bg-white p-5 shadow-[0_4px_18px_rgb(73_56_161/0.05)]">
          <div className="mb-1 flex items-center justify-between text-sm">
            <span className="font-semibold text-slate-700">Tiến độ trung bình</span>
            <span className="font-bold text-indigo-800">{overallPercent}%</span>
          </div>
          <div className="h-2.5 overflow-hidden rounded-full bg-indigo-100">
            <div className="h-full rounded-full bg-indigo-700 transition-all duration-700" style={{ width: `${overallPercent}%` }} />
          </div>
        </div>
      )}

      <div className="grid gap-5 md:grid-cols-2 xl:grid-cols-3">
        {items.map((item) => (
          <div key={item.enrollmentId} className="overflow-hidden rounded-2xl border border-indigo-100 bg-white shadow-[0_4px_18px_rgb(73_56_161/0.05)] transition hover:-translate-y-0.5 hover:shadow-[0_10px_28px_rgb(73_56_161/0.1)]">
            <div className={`relative h-32 overflow-hidden bg-gradient-to-br ${coverFor(item.subjectName)}`}><div className="absolute inset-0 opacity-45 [background:radial-gradient(circle_at_78%_20%,white,transparent_48%)]" /><div className="absolute -right-5 -bottom-16 h-44 w-44 rounded-full border border-white/25" /><div className="absolute -right-1 -bottom-12 h-32 w-32 rounded-full border border-white/20" /><span className="absolute top-3 left-4 rounded-full bg-white/95 px-2.5 py-1 text-[11px] font-bold text-slate-800">{item.subjectName}</span><GraduationCap className="absolute right-6 bottom-4 text-white/75" size={38} strokeWidth={1.5} />{item.status === 'COMPLETED' && <span className="absolute right-3 top-3 rounded-full bg-emerald-800 px-2.5 py-1 text-[10px] font-bold text-white">ĐÃ HOÀN THÀNH</span>}{item.status === 'WAITLISTED' && <span className="absolute right-3 top-3 rounded-full bg-blue-900/90 px-2.5 py-1 text-[10px] font-bold text-white">DANH SÁCH CHỜ</span>}</div>
            <div className="p-4 sm:p-5">
              <div className="flex flex-wrap items-start justify-between gap-2">
                <h2 className="min-w-0 flex-1 text-lg font-bold leading-snug text-slate-950">{item.courseTitle}</h2>
                <div className="flex flex-wrap items-center gap-1.5">
                {item.paymentStatus !== 'NOT_APPLICABLE' && <Badge status={item.paymentStatus} />}
                <Badge status={item.status} />
              </div>
            </div>
            {item.feeAmount != null && (
              <p className="mt-1 text-xs text-slate-500">
                Học phí: {item.feeAmount.toLocaleString('vi-VN')} đ — đã đóng {(item.totalPaid ?? 0).toLocaleString('vi-VN')} đ
              </p>
            )}

            <div className="mt-4 flex items-center gap-3 rounded-xl bg-[#f4f3ff] p-3.5">
              <ProgressRing value={item.percent} size={58} stroke={7} />
              <div className="min-w-0 flex-1">
                <div className="mb-1.5 text-sm text-slate-600">{item.completedLessons}/{item.totalLessons} bài học đã hoàn thành</div>
                <div className="h-2 overflow-hidden rounded-full bg-slate-100">
                  <div className="h-full rounded-full bg-gradient-to-r from-indigo-500 via-violet-500 to-teal-400 transition-all duration-700" style={{ width: `${item.percent}%` }} />
                </div>
              </div>
            </div>

            {item.status === 'WAITLISTED' && (
              <p className="mt-2 text-xs text-blue-600">Khóa đã đầy — bạn đang ở danh sách chờ, sẽ tự động vào học khi có chỗ trống.</p>
            )}

            <div className="mt-4 flex flex-wrap gap-2">
              {(item.status === 'ACTIVE' || item.status === 'COMPLETED') && (
                <Button variant="secondary" size="sm" onClick={() => navigate(`/student/courses/${item.courseId}`)}>
                  Tiếp tục học
                </Button>
              )}
              {item.status === 'COMPLETED' && (
                <Button variant="secondary" size="sm" onClick={() => navigate(`/student/certificates/${item.enrollmentId}`)}>
                  Xem chứng chỉ
                </Button>
              )}
              {(item.status === 'ACTIVE' || item.status === 'WAITLISTED') && (
                <Button
                  variant="ghost"
                  size="sm"
                  className="text-red-600 hover:bg-red-50"
                  onClick={() => {
                    setWithdrawing(item)
                    setWithdrawError(null)
                  }}
                >
                  {item.status === 'WAITLISTED' ? 'Rời danh sách chờ' : 'Rút khỏi khóa học'}
                </Button>
              )}
            </div>
            </div>
          </div>
        ))}
        {!progressQuery.isLoading && !progressQuery.isError && items.length === 0 && (
          <div className="rounded-2xl border border-dashed border-indigo-200 bg-white px-5 py-10 text-center md:col-span-2 xl:col-span-3"><p className="text-sm text-slate-600">Chưa ghi danh khóa học nào.</p><Button variant="secondary" className="mt-3" onClick={() => navigate('/student/explore')}>Khám phá khóa học</Button></div>
        )}
      </div>

      <Modal title="Rút khỏi khóa học" open={withdrawing !== null} onClose={() => setWithdrawing(null)}>
        <p className="mb-4 text-sm text-slate-600">
          Bạn sắp rút khỏi khóa <strong>{withdrawing?.courseTitle}</strong>. Bạn sẽ mất quyền truy cập nội dung khóa học
          này; để học lại, bạn cần một mã mời còn hiệu lực.
        </p>
        {withdrawError && <p className="mb-4 text-sm text-red-600">{withdrawError}</p>}
        <div className="flex justify-end gap-2">
          <Button type="button" variant="secondary" onClick={() => setWithdrawing(null)}>
            Hủy
          </Button>
          <Button
            variant="danger"
            disabled={withdrawMutation.isPending}
            onClick={() => withdrawing && withdrawMutation.mutate(withdrawing.enrollmentId)}
          >
            {withdrawMutation.isPending ? 'Đang xử lý...' : 'Xác nhận rút khóa'}
          </Button>
        </div>
      </Modal>
    </div>
  )
}
