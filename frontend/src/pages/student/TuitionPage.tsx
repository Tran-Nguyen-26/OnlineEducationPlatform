import { useQuery } from '@tanstack/react-query'
import { apiClient } from '../../lib/apiClient'
import type { MyProgressResponse } from '../../types/api'
import { Badge } from '../../components/Badge'
import { CircleDollarSign } from 'lucide-react'

const vnd = (n: number | null) => (n == null ? '—' : n.toLocaleString('vi-VN') + ' đ')

export function TuitionPage() {
  const query = useQuery({
    queryKey: ['student', 'progress'],
    queryFn: () => apiClient.get<MyProgressResponse[]>('/api/enrollments/progress').then((r) => r.data),
  })
  const rows = (query.data ?? []).filter((p) => p.paymentStatus !== 'NOT_APPLICABLE' && p.status !== 'WITHDRAWN' && p.status !== 'REMOVED')
  const totalFee = rows.reduce((s, r) => s + (r.feeAmount ?? 0), 0)
  const totalPaid = rows.reduce((s, r) => s + (r.totalPaid ?? 0), 0)

  return (
    <div className="mx-auto max-w-[1200px]">
      <p className="mb-1 text-xs font-bold tracking-[0.12em] text-indigo-700 uppercase">Thanh toán & đối soát</p>
      <h1 className="text-3xl font-extrabold tracking-tight text-slate-950">Học phí</h1>
      <p className="mb-5 mt-2 text-sm text-slate-600">Các khoản thanh toán do trung tâm ghi nhận. Thanh toán trực tiếp tại trung tâm.</p>
      {query.isLoading && <div className="mb-4 animate-pulse rounded-2xl bg-white p-4 text-sm text-slate-500">Đang tải thông tin học phí…</div>}
      {query.isError && <p className="mb-4 rounded-2xl border border-rose-200 bg-rose-50 p-4 text-sm text-rose-800">Không thể tải thông tin học phí. Vui lòng thử lại sau.</p>}
      <div className="mb-5 grid gap-3 text-sm sm:grid-cols-3">
        <div className="rounded-2xl border border-indigo-100 bg-white p-4 shadow-sm"><div className="text-slate-600">Tổng học phí</div><div className="mt-1 text-xl font-bold text-slate-950">{vnd(totalFee)}</div></div>
        <div className="rounded-2xl border border-indigo-100 bg-white p-4 shadow-sm"><div className="text-slate-600">Đã đóng</div><div className="mt-1 text-xl font-bold text-emerald-800">{vnd(totalPaid)}</div></div>
        <div className="rounded-2xl border border-indigo-100 bg-white p-4 shadow-sm"><div className="text-slate-600">Còn lại</div><div className="mt-1 text-xl font-bold text-amber-900">{vnd(Math.max(totalFee - totalPaid, 0))}</div></div>
      </div>
      <div className="overflow-hidden rounded-2xl border border-indigo-100 bg-white shadow-[0_4px_18px_rgb(73_56_161/0.05)]">
        <div className="hidden overflow-x-auto lg:block"><table className="w-full min-w-[760px] text-left text-sm">
          <thead className="bg-[#f4f3ff] text-slate-600"><tr><th className="px-5 py-3.5 font-semibold">Khóa học</th><th className="px-5 py-3.5 font-semibold">Học phí</th><th className="px-5 py-3.5 font-semibold">Đã đóng</th><th className="px-5 py-3.5 font-semibold">Còn lại</th><th className="px-5 py-3.5 font-semibold">Trạng thái</th></tr></thead>
          <tbody className="divide-y divide-indigo-50">
            {rows.map((r) => <tr key={r.enrollmentId}><td className="px-5 py-4 font-semibold text-slate-950">{r.courseTitle}</td><td className="px-5 py-4">{vnd(r.feeAmount)}</td><td className="px-5 py-4 text-emerald-800">{vnd(r.totalPaid)}</td><td className="px-5 py-4">{vnd(Math.max((r.feeAmount ?? 0) - (r.totalPaid ?? 0), 0))}</td><td className="px-5 py-4"><Badge status={r.paymentStatus} /></td></tr>)}
            {!query.isLoading && !query.isError && rows.length === 0 && <tr><td className="px-5 py-8 text-center text-slate-500" colSpan={5}>Không có khoản học phí nào.</td></tr>}
          </tbody>
        </table></div>
        <div className="space-y-3 p-3 lg:hidden">
          {rows.map((r) => <article key={r.enrollmentId} className="rounded-xl border border-indigo-100 bg-white p-4">
            <div className="flex items-start gap-2"><span className="mt-0.5 flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-emerald-50 text-emerald-800"><CircleDollarSign size={18} /></span><div className="min-w-0 flex-1"><h2 className="font-bold leading-snug text-slate-950">{r.courseTitle}</h2><div className="mt-1"><Badge status={r.paymentStatus} /></div></div></div>
            <dl className="mt-3 grid grid-cols-2 gap-x-3 gap-y-2 border-t border-indigo-50 pt-3 text-xs"><div><dt className="text-slate-500">Học phí</dt><dd className="mt-0.5 font-semibold text-slate-900">{vnd(r.feeAmount)}</dd></div><div><dt className="text-slate-500">Đã đóng</dt><dd className="mt-0.5 font-semibold text-emerald-800">{vnd(r.totalPaid)}</dd></div><div className="col-span-2"><dt className="text-slate-500">Còn lại</dt><dd className="mt-0.5 font-semibold text-amber-900">{vnd(Math.max((r.feeAmount ?? 0) - (r.totalPaid ?? 0), 0))}</dd></div></dl>
          </article>)}
          {!query.isLoading && !query.isError && rows.length === 0 && <p className="p-5 text-center text-sm text-slate-500">Không có khoản học phí nào.</p>}
        </div>
      </div>
    </div>
  )
}
