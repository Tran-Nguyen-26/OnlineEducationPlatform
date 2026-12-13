import { useQuery } from '@tanstack/react-query'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import type { AppealResponse } from '../../types/api'
import { Badge } from '../../components/Badge'
import { useCourseTasks } from './useCourseTasks'

export function GradesPage() {
  const { tasks, progress, loading, error } = useCourseTasks({ statuses: ['ACTIVE', 'COMPLETED', 'ARCHIVED_STATIC'] })
  const appeals = useQuery({
    queryKey: ['student', 'appeals'],
    queryFn: () => apiClient.get<AppealResponse[]>('/api/appeals/mine').then((r) => r.data),
  })

  return (
    <div className="mx-auto max-w-[1200px]">
      <p className="mb-1 text-xs font-bold tracking-[0.12em] text-indigo-700 uppercase">Kết quả học tập</p>
      <h1 className="text-3xl font-extrabold tracking-tight text-slate-950">Điểm số</h1>
      <p className="mb-5 mt-2 text-sm text-slate-600">Điểm quiz (theo chính sách tính điểm của từng quiz) và điểm bài tập đã được chấm, theo từng khóa.</p>
      {loading && <div className="mb-4 animate-pulse rounded-2xl bg-white p-4 text-sm text-slate-500">Đang tải điểm học tập…</div>}
      {error && <p role="alert" className="mb-4 rounded-2xl border border-rose-200 bg-rose-50 p-4 text-sm text-rose-800">{getApiErrorMessage(error)}</p>}
      <div className="grid gap-4 md:grid-cols-2">
        {progress.filter((p) => p.status === 'ACTIVE' || p.status === 'COMPLETED' || p.status === 'ARCHIVED_STATIC').map((course) => {
          const rows = tasks.filter((t) => t.courseId === course.courseId && t.score != null)
          return (
            <section key={course.enrollmentId} className="overflow-hidden rounded-2xl border border-indigo-100 bg-white shadow-[0_4px_18px_rgb(73_56_161/0.05)]">
              <h2 className="border-b border-indigo-100 bg-[#f4f3ff] px-4 py-3.5 font-bold text-slate-950 sm:px-5">{course.courseTitle}</h2>
              <div className="p-4 sm:p-5">
              {rows.length === 0 ? (
                <p className="text-sm text-slate-500">{error ? 'Chưa thể tải điểm của khóa học này.' : 'Chưa có điểm nào.'}</p>
              ) : (
                <>
                <table className="hidden w-full text-left text-sm sm:table">
                  <tbody className="divide-y divide-indigo-50">
                    {rows.map((t) => (
                      <tr key={t.key}>
                        <td className="py-3 pr-3 text-slate-500">{t.kind === 'QUIZ' ? 'Quiz' : 'Bài tập'}</td>
                        <td className="py-3 text-slate-900">{t.title}</td>
                        <td className="py-3 pl-3 text-right font-bold text-indigo-800">{t.maxScore ? `${t.score}/${t.maxScore}` : t.score}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
                <div className="space-y-2 sm:hidden">{rows.map((t) => <div key={t.key} className="rounded-xl bg-[#f7f6ff] p-3"><div className="text-[11px] font-semibold text-indigo-700">{t.kind === 'QUIZ' ? 'Quiz' : 'Bài tập'}</div><div className="mt-1 text-sm font-medium leading-snug text-slate-900">{t.title}</div><div className="mt-1 text-right text-sm font-bold text-indigo-800">{t.maxScore ? `${t.score}/${t.maxScore}` : t.score}</div></div>)}</div>
                </>
              )}
              </div>
            </section>
          )
        })}
      </div>

      <h2 className="mt-9 text-xl font-bold text-slate-950">Yêu cầu phúc khảo của tôi</h2>
      <p className="mb-4 mt-1 text-sm text-slate-600">Muốn xem lại một điểm? Mở bài tập hoặc lịch sử quiz trong khóa học và chọn "Phúc khảo".</p>
      <div className="space-y-2">
        {appeals.data?.map((a) => (
          <div key={a.id} className="rounded-2xl border border-indigo-100 bg-white p-4 text-sm shadow-sm sm:p-5">
            <div className="flex flex-wrap items-start justify-between gap-2">
              <div className="min-w-0 font-semibold leading-snug text-slate-950">{a.targetTitle} <span className="font-normal text-slate-500">· {a.courseTitle}</span></div>
              <Badge status={a.status} />
            </div>
            <p className="mt-1 text-slate-600">Lý do: {a.reason}</p>
            {a.response && <p className="mt-1 text-slate-700"><span className="font-medium">Phản hồi:</span> {a.response}</p>}
          </div>
        ))}
        {appeals.isLoading && <p className="text-sm text-slate-500">Đang tải yêu cầu phúc khảo…</p>}
        {appeals.isError && <p className="rounded-xl bg-rose-50 p-3 text-sm text-rose-800">Không thể tải yêu cầu phúc khảo.</p>}
        {appeals.data?.length === 0 && <p className="rounded-2xl border border-dashed border-indigo-200 bg-white p-5 text-sm text-slate-600">Bạn chưa gửi yêu cầu phúc khảo nào.</p>}
      </div>
    </div>
  )
}
