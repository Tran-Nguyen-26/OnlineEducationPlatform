import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { Award } from 'lucide-react'
import { apiClient } from '../../lib/apiClient'
import { TiltCard } from '../../components/ui/TiltCard'
import type { MyCertificateResponse } from '../../types/api'

export function CertificatesPage() {
  const certsQuery = useQuery({
    queryKey: ['student', 'certificates'],
    queryFn: () => apiClient.get<MyCertificateResponse[]>('/api/users/me/certificates').then((r) => r.data),
  })
  const rows = certsQuery.data ?? []

  return (
    <div className="mx-auto max-w-[1320px]">
      <p className="mb-1 text-xs font-bold tracking-[0.12em] text-indigo-700 uppercase">Thành tựu học tập</p>
      <h1 className="text-3xl font-extrabold tracking-tight text-slate-950">Chứng chỉ</h1>
      <p className="mb-6 mt-2 text-sm text-slate-600">Chứng chỉ được cấp khi trung tâm xác nhận bạn hoàn thành khóa học.</p>
      {certsQuery.isLoading && <div className="grid gap-5 sm:grid-cols-2 xl:grid-cols-3">{[1, 2, 3].map((n) => <div key={n} className="h-64 animate-pulse rounded-2xl bg-white" />)}</div>}
      {certsQuery.isError && <p className="rounded-2xl border border-rose-200 bg-rose-50 p-4 text-sm text-rose-800">Không thể tải chứng chỉ.</p>}
      <div className="grid gap-5 sm:grid-cols-2 xl:grid-cols-3">
        {!certsQuery.isLoading && !certsQuery.isError && rows.map((c) => (
          <TiltCard key={c.certificateNumber} max={6} className="h-full">
            <Link to={`/student/certificates/${c.enrollmentId}`} className="surface block h-full min-h-64 overflow-hidden rounded-2xl border-indigo-100 transition hover:border-indigo-300">
              <div className="relative bg-gradient-to-br from-indigo-700 via-violet-700 to-indigo-500 p-5 text-white">
                <Award size={28} className="text-amber-300" />
                <div className="mt-3 text-xs font-semibold tracking-widest uppercase opacity-80">Chứng chỉ hoàn thành</div>
                <div className="absolute top-0 right-0 h-24 w-24 rounded-full bg-white/10 blur-xl" />
              </div>
              <div className="p-5">
                <div className="font-bold text-slate-900">{c.courseTitle}</div>
                <div className="text-xs text-slate-400">{c.subjectName}</div>
                <div className="mt-3 font-mono text-xs text-slate-600">{c.certificateNumber}</div>
                <div className="mt-1 text-xs text-slate-500">Cấp ngày {new Date(c.issuedAt).toLocaleDateString('vi-VN')}</div>
                <div className="mt-4 inline-flex min-h-10 items-center text-sm font-semibold text-indigo-700">Xem / In →</div>
              </div>
            </Link>
          </TiltCard>
        ))}
        {!certsQuery.isLoading && !certsQuery.isError && rows.length === 0 && <p className="rounded-2xl border border-dashed border-indigo-200 bg-white p-7 text-sm text-slate-600 sm:col-span-2 xl:col-span-3">Chưa có chứng chỉ nào.</p>}
      </div>
    </div>
  )
}
