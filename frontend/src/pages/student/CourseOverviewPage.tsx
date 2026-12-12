import { useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { ArrowLeft, Award, CalendarDays, Check, CheckCircle2, ClipboardCheck, Clock3, FileQuestion, KeyRound, Layers, Percent, Users } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import type { CourseOverview, MyEnrollmentResponse } from '../../types/api'
import { UserAvatar } from '../../components/UserAvatar'
import { PhaseBadge } from '../../components/PhaseBadge'
import { Button } from '../../components/ui/Button'
import { Input } from '../../components/ui/Input'

const fmt = (iso: string | null) => (iso ? new Date(iso).toLocaleDateString('vi-VN') : null)

/** Public course details and invite-code enrollment. */
export function CourseOverviewPage() {
  const { courseId } = useParams<{ courseId: string }>()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [code, setCode] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [waitlisted, setWaitlisted] = useState(false)

  const query = useQuery({
    queryKey: ['student', 'overview', courseId],
    queryFn: () => apiClient.get<CourseOverview>(`/api/courses/${courseId}/overview`).then((r) => r.data),
  })
  const enroll = useMutation({
    mutationFn: () => apiClient.post<MyEnrollmentResponse>('/api/enrollments', { courseId, inviteCode: code }),
    onSuccess: (res) => {
      queryClient.invalidateQueries({ queryKey: ['student'] })
      if (res.data.status === 'WAITLISTED') setWaitlisted(true)
      else navigate(`/student/courses/${courseId}`)
    },
    onError: (e) => setError(getApiErrorMessage(e)),
  })

  if (query.isLoading) return <div className="mx-auto max-w-[1200px]"><div className="h-64 animate-pulse rounded-3xl bg-white" /><div className="mt-5 grid gap-5 lg:grid-cols-[1fr_340px]"><div className="h-96 animate-pulse rounded-3xl bg-white" /><div className="h-72 animate-pulse rounded-3xl bg-white" /></div></div>
  if (query.isError || !query.data) return <div className="mx-auto max-w-3xl rounded-3xl border border-rose-200 bg-rose-50 p-6 text-rose-900"><p className="font-semibold">{query.isError ? getApiErrorMessage(query.error) : 'Không tìm thấy khóa học.'}</p><Link to="/student/my-courses" className="mt-3 inline-flex min-h-10 items-center gap-2 font-semibold text-indigo-800 hover:underline"><ArrowLeft size={16} /> Quay lại danh mục khóa học</Link></div>

  const c = query.data
  const mine = c.myStatus
  const dates = c.startAt || c.endAt ? `${fmt(c.startAt) ?? 'Chưa bắt đầu'} – ${fmt(c.endAt) ?? 'Chưa kết thúc'}` : null
  function submit(e: FormEvent) { e.preventDefault(); setError(null); enroll.mutate() }

  return (
    <div className="mx-auto max-w-[1240px]">
      <Link to="/student/my-courses" className="mb-4 inline-flex min-h-10 items-center gap-2 rounded-lg px-1 text-sm font-semibold text-slate-600 hover:text-indigo-800 focus-visible:outline-2 focus-visible:outline-indigo-600"><ArrowLeft size={16} /> Danh sách khóa học</Link>

      <section className="relative overflow-hidden rounded-[28px] bg-gradient-to-br from-indigo-800 via-indigo-700 to-violet-700 p-5 text-white shadow-[0_16px_40px_rgb(55_48_163/0.2)] sm:p-8 lg:p-10">
        <div className="pointer-events-none absolute -top-24 right-[-2rem] h-72 w-72 rounded-full bg-violet-300/20 blur-3xl" />
        <div className="pointer-events-none absolute right-[18%] bottom-[-8rem] h-64 w-64 rounded-full bg-sky-300/10 blur-3xl" />
        <div className="relative max-w-4xl">
          <div className="flex flex-wrap items-center gap-2"><span className="rounded-full bg-white/15 px-3 py-1 text-xs font-bold tracking-wide ring-1 ring-white/20">{c.subjectName}</span><PhaseBadge phase={c.phase} /></div>
          <h1 className="mt-4 max-w-3xl text-3xl font-extrabold leading-tight tracking-tight sm:text-4xl">{c.title}</h1>
          {c.description && <p className="mt-4 max-w-3xl text-sm leading-7 text-indigo-50 sm:text-base">{c.description}</p>}
          <div className="mt-6 flex flex-wrap gap-2.5 text-xs font-medium text-white/95 sm:text-sm">
            {dates && <span className="inline-flex min-h-9 items-center gap-2 rounded-xl bg-white/10 px-3 ring-1 ring-white/15"><CalendarDays size={15} />{dates}</span>}
            <span className="inline-flex min-h-9 items-center gap-2 rounded-xl bg-white/10 px-3 ring-1 ring-white/15"><Users size={15} />{c.enrolledCount}{c.capacity ? `/${c.capacity}` : ''} học viên</span>
            <span className="inline-flex min-h-9 items-center gap-2 rounded-xl bg-white/10 px-3 ring-1 ring-white/15"><Layers size={15} />{c.lessonCount} bài học</span>
            {c.instructors[0] && <span className="inline-flex min-h-9 items-center gap-2 rounded-xl bg-white/10 px-3 ring-1 ring-white/15"><Award size={15} />{c.instructors[0].name}</span>}
          </div>
        </div>
      </section>

      <div className="mt-5 grid items-start gap-5 lg:grid-cols-[minmax(0,1fr)_340px] xl:gap-6">
        <div className="space-y-5">
          <section className="rounded-3xl border border-indigo-100 bg-white p-5 shadow-[0_4px_18px_rgb(73_56_161/0.05)] sm:p-6">
            <div className="mb-4"><p className="text-xs font-bold tracking-[0.12em] text-indigo-700 uppercase">Đội ngũ giảng dạy</p><h2 className="mt-1 text-xl font-bold text-slate-950">Giáo viên phụ trách</h2></div>
            {c.instructors.length === 0 && <p className="rounded-xl bg-[#f4f3ff] p-4 text-sm text-slate-600">Chưa phân công giáo viên.</p>}
            <div className="grid gap-3 sm:grid-cols-2">
              {c.instructors.map((teacher) => <article key={teacher.name} className="flex min-w-0 gap-3 rounded-2xl border border-indigo-100 bg-[#faf9ff] p-4">
                <UserAvatar url={teacher.avatarUrl} name={teacher.name} size={44} />
                <div className="min-w-0"><h3 className="font-bold text-slate-950">{teacher.name}</h3>{teacher.organization && <div className="mt-0.5 text-xs text-slate-500">{teacher.organization}</div>}{teacher.bio && <p className="mt-2 line-clamp-3 text-sm leading-6 text-slate-600">{teacher.bio}</p>}</div>
              </article>)}
            </div>
          </section>

          <section className="rounded-3xl border border-indigo-100 bg-white p-5 shadow-[0_4px_18px_rgb(73_56_161/0.05)] sm:p-6">
            <div className="mb-4 flex items-end justify-between gap-3"><div><p className="text-xs font-bold tracking-[0.12em] text-indigo-700 uppercase">Lộ trình học tập</p><h2 className="mt-1 text-xl font-bold text-slate-950">Nội dung khóa học</h2></div><span className="rounded-full bg-indigo-50 px-3 py-1 text-xs font-semibold text-indigo-800">{c.lessonCount} bài học</span></div>
            <div className="space-y-2">
              {c.modules.map((module, i) => <details key={module.title + i} className="group overflow-hidden rounded-2xl border border-indigo-100 bg-white" open={i === 0}>
                <summary className="flex min-h-14 cursor-pointer list-none items-center gap-3 bg-[#f5f4ff] px-4 py-3 text-left marker:hidden focus-visible:outline-2 focus-visible:outline-indigo-600">
                  <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-xl bg-white text-sm font-bold text-indigo-800">{i + 1}</span><span className="min-w-0 flex-1 font-semibold text-slate-900">{module.title}</span><span className="shrink-0 text-xs font-medium text-slate-500">{module.lessons.length} bài</span>
                </summary>
                <ul className="space-y-1 px-4 py-3 sm:px-5">{module.lessons.map((lesson) => <li key={lesson} className="flex items-start gap-2.5 rounded-lg py-1.5 text-sm leading-6 text-slate-700"><CheckCircle2 size={16} className="mt-1 shrink-0 text-indigo-400" />{lesson}</li>)}</ul>
              </details>)}
              {c.modules.length === 0 && <p className="rounded-xl border border-dashed border-indigo-200 p-5 text-sm text-slate-600">Nội dung đang được xây dựng.</p>}
            </div>
          </section>
        </div>

        <aside className="lg:sticky lg:top-20">
          <section className="overflow-hidden rounded-3xl border border-indigo-100 bg-white shadow-[0_8px_26px_rgb(73_56_161/0.08)]">
            <div className="bg-[#f4f3ff] p-5 sm:p-6"><p className="text-sm font-medium text-slate-600">Học phí</p><div className="mt-1 text-3xl font-extrabold tracking-tight text-slate-950">{c.feeAmount ? `${c.feeAmount.toLocaleString('vi-VN')} đ` : 'Miễn phí'}</div><div className="mt-3 flex items-center gap-2 text-xs text-slate-600"><Clock3 size={14} />{c.learningMode === 'SEQUENTIAL' ? 'Học theo thứ tự bài' : 'Tự do chọn bài học'}</div></div>
            <div className="p-5 sm:p-6">
              <h2 className="mb-3 text-sm font-bold text-slate-900">Thông tin khóa học</h2>
              <ul className="space-y-3 text-sm text-slate-600">
                <li className="flex items-center justify-between gap-3"><span className="inline-flex items-center gap-2"><FileQuestion size={16} className="text-indigo-700" />Bài kiểm tra</span><strong className="text-slate-900">{c.quizCount}</strong></li>
                <li className="flex items-center justify-between gap-3"><span className="inline-flex items-center gap-2"><ClipboardCheck size={16} className="text-indigo-700" />Bài tập</span><strong className="text-slate-900">{c.assignmentCount}</strong></li>
                <li className="flex items-center justify-between gap-3"><span className="inline-flex items-center gap-2"><CalendarDays size={16} className="text-indigo-700" />Buổi học theo lịch</span><strong className="text-slate-900">{c.sessionCount}</strong></li>
                <li className="flex items-start justify-between gap-3 border-t border-indigo-50 pt-3"><span className="inline-flex items-center gap-2"><Percent size={16} className="mt-0.5 text-indigo-700" />Tỷ trọng điểm</span><span className="text-right text-xs leading-5 text-slate-700">Quiz {c.quizWeightPercent}% · Bài tập {100 - c.quizWeightPercent}%{c.passingPercent != null ? ` · đạt từ ${c.passingPercent}%` : ''}</span></li>
              </ul>

              {c.prerequisites.length > 0 && <div className="mt-5 border-t border-indigo-50 pt-4"><h3 className="mb-2 text-sm font-bold text-slate-900">Điều kiện tiên quyết</h3><ul className="space-y-2 text-xs">{c.prerequisites.map((p) => <li key={p.courseId} className={`flex items-start gap-2 ${p.met ? 'text-emerald-800' : 'text-amber-900'}`}>{p.met ? <Check size={14} className="mt-0.5 shrink-0" /> : <Clock3 size={14} className="mt-0.5 shrink-0" />}<span>{p.title} {p.met ? '· Đã đạt' : '· Chưa hoàn thành'}</span></li>)}</ul></div>}

              <div className="mt-5 border-t border-indigo-50 pt-4">
                {mine === 'ACTIVE' || mine === 'COMPLETED' || mine === 'ARCHIVED_STATIC' ? <Button className="min-h-12 w-full" onClick={() => navigate(`/student/courses/${c.id}`)}>{mine === 'COMPLETED' || mine === 'ARCHIVED_STATIC' ? 'Xem lại khóa học' : 'Vào học'}</Button>
                  : mine === 'WAITLISTED' || waitlisted ? <p className="rounded-xl border border-blue-100 bg-blue-50 p-3 text-center text-sm font-semibold text-blue-900">Bạn đang trong danh sách chờ</p>
                  : c.phase === 'ENDED' ? <p className="rounded-xl bg-slate-100 p-3 text-center text-sm text-slate-700">Khóa học đã kết thúc, không nhận ghi danh.</p>
                  : <form onSubmit={submit}>
                    <label htmlFor="course-invite-code" className="mb-1.5 block text-sm font-semibold text-slate-800">Mã mời khóa học</label>
                    <Input id="course-invite-code" required value={code} onChange={(e) => setCode(e.target.value.toUpperCase())} placeholder="VD: KB7GJ4FE" className="mb-3 min-h-11 font-mono uppercase" />
                    {error && <p role="alert" className="mb-3 rounded-xl bg-rose-50 p-3 text-sm text-rose-800">{error}</p>}
                    <Button type="submit" className="min-h-12 w-full" disabled={enroll.isPending}><KeyRound size={16} />{enroll.isPending ? 'Đang xác nhận...' : 'Ghi danh'}</Button>
                    <p className="mt-2 text-xs leading-5 text-slate-500">Mã mời do trung tâm cung cấp. Nếu khóa học đã đủ chỗ, bạn sẽ được thêm vào danh sách chờ.</p>
                  </form>}
              </div>
            </div>
          </section>
        </aside>
      </div>
    </div>
  )
}
