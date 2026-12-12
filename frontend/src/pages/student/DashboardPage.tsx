import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { ArrowRight, Award, Bell, BookOpen, CalendarClock, CheckCircle2, CircleDollarSign, ClipboardList, Clock3, Play, Sparkles } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import { useAuth } from '../../auth/AuthContext'
import type { NotificationResponse } from '../../types/api'
import { useCourseTasks } from './useCourseTasks'
import { ProgressRing } from '../../components/ui/ProgressRing'
import { coverFor } from '../../lib/cover'

const formatDate = (date: string | null) => date
  ? new Date(date).toLocaleString('vi-VN', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' })
  : 'Không có hạn'

export function DashboardPage() {
  const { user } = useAuth()
  const { tasks, progress, loading, error } = useCourseTasks()
  const notifications = useQuery({
    queryKey: ['notifications'],
    queryFn: () => apiClient.get<NotificationResponse[]>('/api/notifications').then((r) => r.data),
  })

  const active = progress.filter((p) => p.status === 'ACTIVE')
  const waitlisted = progress.filter((p) => p.status === 'WAITLISTED')
  const completed = progress.filter((p) => p.status === 'COMPLETED')
  const avg = active.length ? Math.round((active.reduce((s, p) => s + p.percent, 0) / active.length) * 10) / 10 : 0
  const todo = tasks.filter((t) => t.status === 'TODO').sort((a, b) => (a.deadline ?? '9999').localeCompare(b.deadline ?? '9999'))
  const unpaid = progress.filter((p) => p.paymentStatus === 'UNPAID' || p.paymentStatus === 'PARTIAL')
  const next = [...active].filter((p) => p.percent < 100).sort((a, b) => b.percent - a.percent)[0] ?? active[0]
  const unread = (notifications.data ?? []).filter((n) => !n.read)
  const courses = [...active, ...completed].slice(0, 3)
  const tuitionCourses = progress.filter((p) => p.feeAmount != null && p.paymentStatus !== 'NOT_APPLICABLE')
  const tuitionTotal = tuitionCourses.reduce((sum, item) => sum + (item.feeAmount ?? 0), 0)
  const paidTotal = tuitionCourses.reduce((sum, item) => sum + (item.totalPaid ?? 0), 0)

  return (
    <div className="mx-auto max-w-[1320px]">
      <section className="mb-6 flex flex-col justify-between gap-4 sm:flex-row sm:items-end">
        <div>
          <p className="mb-2 flex items-center gap-2 text-xs font-bold tracking-[0.14em] text-indigo-700 uppercase"><span className="h-2 w-2 rounded-full bg-emerald-600" /> Không gian học tập</p>
          <h1 className="text-3xl font-extrabold tracking-tight text-slate-950 sm:text-[2.15rem]">Chào {user?.fullName ?? user?.email} 👋</h1>
          <p className="mt-2 text-sm text-slate-600 sm:text-base">
            {loading ? 'Đang cập nhật tiến độ và bài cần hoàn thành của bạn…' : todo.length > 0
              ? `Bạn có ${todo.length} mục cần hoàn thành và ${active.length} khóa học đang theo học.`
              : 'Cùng tiếp tục hành trình học tập của bạn hôm nay.'}
          </p>
        </div>
        <div className="flex w-fit items-center gap-4 rounded-2xl border border-indigo-100 bg-white px-4 py-3 shadow-sm">
          <div className="flex items-center gap-2.5">
            <BookOpen size={18} className="text-emerald-700" />
            <div><div className="text-[11px] text-slate-500">Đang học</div><div className="font-bold text-slate-950">{active.length} khóa</div></div>
          </div>
          <span className="h-9 w-px bg-indigo-100" />
          <div className="flex items-center gap-2.5">
            <Sparkles size={18} className="text-indigo-700" />
            <div><div className="text-[11px] text-slate-500">Tiến độ trung bình</div><div className="font-bold text-slate-950">{avg}%</div></div>
          </div>
        </div>
      </section>

      {error && <p role="alert" className="mb-5 rounded-2xl border border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-800">{getApiErrorMessage(error)}</p>}

      <section className="grid gap-5 xl:grid-cols-[1.35fr_.95fr]">
        <div className="relative overflow-hidden rounded-[26px] border border-indigo-100 bg-white p-5 shadow-[0_8px_30px_rgb(73_56_161/0.06)] sm:p-7">
          <div className="pointer-events-none absolute -top-20 -right-16 h-60 w-60 rounded-full bg-violet-100/80 blur-3xl" />
          {next ? <div className="relative flex h-full flex-col justify-between gap-7">
            <div className="flex flex-wrap items-start justify-between gap-3">
              <div><span className="inline-flex items-center gap-1.5 rounded-full bg-indigo-100 px-3 py-1 text-xs font-bold text-indigo-800"><Play size={12} fill="currentColor" /> ĐANG HỌC DỞ</span>
                <p className="mt-4 text-xs font-bold tracking-wide text-indigo-700 uppercase">{next.subjectName}</p>
                <h2 className="mt-1 max-w-2xl text-xl font-bold leading-snug text-slate-950 sm:text-2xl">{next.courseTitle}</h2>
              </div>
              <div className="flex items-center gap-2 text-sm text-slate-500"><Clock3 size={16} /> Tiến độ khóa học</div>
            </div>
            <div className="rounded-2xl bg-[#f2f2ff] p-4 sm:p-5">
              <div className="mb-2 flex flex-wrap items-center justify-between gap-2 text-sm">
                <span className="font-medium text-slate-700">Tiến độ học tập</span>
                <span className="font-bold text-indigo-700">{next.completedLessons}/{next.totalLessons} bài đã hoàn thành ({next.percent}%)</span>
              </div>
              <div className="h-2.5 overflow-hidden rounded-full bg-indigo-100"><div className="h-full rounded-full bg-indigo-700 transition-[width]" style={{ width: `${next.percent}%` }} /></div>
              <div className="mt-3 flex items-center justify-between text-xs text-slate-500"><span>Bắt đầu</span><span>Tiếp tục bài học gần nhất</span><span>Hoàn tất</span></div>
            </div>
            <div className="flex flex-wrap items-center justify-between gap-3">
              <Link to={`/student/courses/${next.courseId}`} className="inline-flex min-h-12 items-center justify-center gap-2 rounded-xl bg-indigo-700 px-5 text-sm font-bold text-white shadow-md shadow-indigo-900/15 transition hover:bg-indigo-800 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-700"><Play size={17} fill="currentColor" /> Tiếp tục học <ArrowRight size={17} /></Link>
              <Link to="/student/my-courses" className="inline-flex min-h-11 items-center gap-2 rounded-lg px-2 text-sm font-semibold text-indigo-700 hover:bg-indigo-50 focus-visible:outline-2 focus-visible:outline-indigo-700">Xem khóa học của tôi <ArrowRight size={15} /></Link>
            </div>
          </div> : error && progress.length === 0 ? <div className="relative flex min-h-64 flex-col items-start justify-center"><h2 className="text-xl font-bold text-slate-950">Chưa tải được tiến độ</h2><p className="mt-1 text-sm text-slate-600">Hãy tải lại trang để xem khóa học đang học.</p></div> : <div className="relative flex min-h-64 flex-col items-start justify-center">
            <span className="mb-4 flex h-12 w-12 items-center justify-center rounded-2xl bg-indigo-50 text-indigo-700"><BookOpen size={22} /></span>
            <h2 className="text-xl font-bold text-slate-950">Sẵn sàng bắt đầu học?</h2>
            <p className="mt-1 max-w-md text-sm text-slate-600">Khám phá danh mục khóa học để tìm nội dung phù hợp với mục tiêu của bạn.</p>
            <Link to="/student/my-courses" className="mt-5 inline-flex min-h-11 items-center gap-2 rounded-xl bg-indigo-700 px-4 text-sm font-bold text-white hover:bg-indigo-800">Khám phá khóa học <ArrowRight size={16} /></Link>
          </div>}
        </div>

        <section className="rounded-[26px] border border-indigo-100 bg-white p-5 shadow-[0_8px_30px_rgb(73_56_161/0.06)] sm:p-6" aria-labelledby="due-title">
          <div className="mb-4 flex items-center justify-between gap-3">
            <h2 id="due-title" className="flex items-center gap-2 text-lg font-bold text-slate-950"><CalendarClock size={19} className="text-amber-800" /> Sắp đến hạn</h2>
            <span className="rounded-full bg-orange-100 px-2.5 py-1 text-xs font-bold text-orange-900">{todo.length} mục</span>
          </div>
          <div className="space-y-2.5">
            {todo.slice(0, 4).map((task) => <Link key={task.key} to={`/student/courses/${task.courseId}?view=${task.kind === 'QUIZ' ? 'quizzes' : 'assignments'}`} className="group block rounded-2xl border border-indigo-50 bg-[#f4f3ff] p-3.5 transition hover:border-indigo-200 hover:bg-indigo-50 focus-visible:outline-2 focus-visible:outline-indigo-700">
              <div className="mb-1.5 flex flex-wrap items-center justify-between gap-2">
                <span className="rounded-md bg-orange-100 px-2 py-0.5 text-[11px] font-bold text-orange-900">{task.kind === 'QUIZ' ? 'Quiz' : 'Bài tập'}</span>
                <span className="text-xs font-semibold text-slate-600">{formatDate(task.deadline)}</span>
              </div>
              <div className="font-semibold leading-snug text-slate-900 group-hover:text-indigo-800">{task.title}</div>
              <div className="mt-1 text-xs text-slate-500">{task.courseTitle}</div>
            </Link>)}
            {!loading && !error && todo.length === 0 && <div className="rounded-2xl bg-emerald-50 px-4 py-6 text-center text-sm text-emerald-900"><CheckCircle2 size={21} className="mx-auto mb-2" />Bạn đã hoàn thành các mục cần làm.</div>}
            {loading && <div className="animate-pulse space-y-2"><div className="h-20 rounded-2xl bg-slate-100" /><div className="h-20 rounded-2xl bg-slate-100" /></div>}
          </div>
          <Link to="/student/tasks" className="mt-4 inline-flex min-h-10 items-center gap-1 text-sm font-semibold text-indigo-700 hover:underline">Xem tất cả bài tập & Quiz <ArrowRight size={15} /></Link>
        </section>
      </section>

      {waitlisted.length > 0 && <p className="mt-5 rounded-2xl border border-blue-100 bg-blue-50 px-4 py-3 text-sm text-blue-900">Bạn đang trong danh sách chờ: <strong>{waitlisted.map((w) => w.courseTitle).join(', ')}</strong>. Trạng thái sẽ tự cập nhật khi có chỗ trống.</p>}
      {unpaid.length > 0 && <p className="mt-3 rounded-2xl border border-amber-200 bg-amber-50 px-4 py-3 text-sm text-amber-950">Học phí cần được đối soát cho: <strong>{unpaid.map((u) => u.courseTitle).join(', ')}</strong>. <Link to="/student/tuition" className="font-bold text-amber-900 underline underline-offset-2">Xem học phí</Link></p>}

      <section className="mt-8" aria-labelledby="courses-title">
        <div className="mb-4 flex items-end justify-between gap-3">
          <div><h2 id="courses-title" className="text-xl font-bold tracking-tight text-slate-950">Khóa học của tôi</h2><p className="mt-1 text-sm text-slate-600">Tiến độ các môn học bạn đang theo học</p></div>
          <Link to="/student/my-courses" className="hidden min-h-10 items-center gap-1 text-sm font-semibold text-indigo-700 hover:underline sm:inline-flex">Tất cả khóa học <ArrowRight size={15} /></Link>
        </div>
        {loading && progress.length === 0 ? <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">{[1, 2, 3].map((n) => <div key={n} className="h-72 animate-pulse rounded-2xl bg-white" />)}</div> : courses.length > 0 ? <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
          {courses.map((course) => <article key={course.enrollmentId} className="overflow-hidden rounded-2xl border border-indigo-100 bg-white shadow-[0_4px_18px_rgb(73_56_161/0.05)] transition hover:-translate-y-0.5 hover:shadow-[0_10px_28px_rgb(73_56_161/0.1)]">
            <div className={`relative h-28 bg-gradient-to-br ${coverFor(course.subjectName)}`}><div className="absolute inset-0 opacity-50 [background:radial-gradient(circle_at_78%_18%,white,transparent_48%)]" /><span className="absolute bottom-3 left-4 rounded-lg bg-white/95 px-2.5 py-1 text-[11px] font-bold text-slate-800">{course.subjectName}</span>{course.status === 'COMPLETED' && <span className="absolute top-3 right-3 inline-flex items-center gap-1 rounded-full bg-emerald-800 px-2.5 py-1 text-[11px] font-bold text-white"><CheckCircle2 size={13} /> Đã hoàn thành</span>}</div>
            <div className="p-4 sm:p-5">
              <h3 className="min-h-12 text-base font-bold leading-snug text-slate-950">{course.courseTitle}</h3>
              <div className="mt-3 flex items-center justify-between text-xs text-slate-600"><span>{course.completedLessons}/{course.totalLessons} bài học</span><span className="font-bold text-slate-900">{course.percent}%</span></div>
              <div className="mt-2 h-2 overflow-hidden rounded-full bg-indigo-100"><div className={`h-full rounded-full ${course.status === 'COMPLETED' ? 'bg-emerald-700' : 'bg-indigo-700'}`} style={{ width: `${course.percent}%` }} /></div>
              <div className="mt-4 flex gap-2">
                <Link to={`/student/courses/${course.courseId}`} className="inline-flex min-h-11 flex-1 items-center justify-center gap-1.5 rounded-xl bg-indigo-700 px-3 text-sm font-semibold text-white hover:bg-indigo-800">{course.status === 'COMPLETED' ? 'Xem lại khóa học' : 'Tiếp tục học'} <Play size={14} /></Link>
                {course.status === 'COMPLETED' && <Link to={`/student/certificates/${course.enrollmentId}`} aria-label={`Xem chứng chỉ ${course.courseTitle}`} className="inline-flex min-h-11 w-12 items-center justify-center rounded-xl bg-emerald-100 text-emerald-900 hover:bg-emerald-200"><Award size={18} /></Link>}
              </div>
            </div>
          </article>)}
        </div> : error ? <div className="rounded-2xl border border-rose-200 bg-rose-50 px-5 py-8 text-center text-sm text-rose-800">Không thể tải danh sách khóa học lúc này.</div> : <div className="rounded-2xl border border-dashed border-indigo-200 bg-white/70 px-5 py-8 text-center"><p className="text-sm text-slate-600">Bạn chưa ghi danh khóa học nào.</p><Link to="/student/my-courses" className="mt-3 inline-flex min-h-10 items-center gap-1 text-sm font-bold text-indigo-700">Khám phá khóa học <ArrowRight size={15} /></Link></div>}
        <Link to="/student/my-courses" className="mt-3 inline-flex min-h-10 items-center gap-1 text-sm font-semibold text-indigo-700 sm:hidden">Tất cả khóa học <ArrowRight size={15} /></Link>
      </section>

      <section className="mt-8 grid gap-5 lg:grid-cols-[.9fr_1.5fr]">
        {tuitionCourses.length > 0 && <div className="rounded-[24px] border border-indigo-100 bg-white p-5 shadow-[0_4px_18px_rgb(73_56_161/0.05)] sm:p-6">
          <div className="mb-4 flex items-center justify-between gap-2"><h2 className="flex items-center gap-2 text-lg font-bold text-slate-950"><CircleDollarSign size={19} className="text-emerald-800" /> Học phí</h2><span className={`rounded-full px-2.5 py-1 text-[11px] font-bold ${unpaid.length ? 'bg-amber-100 text-amber-900' : 'bg-emerald-100 text-emerald-900'}`}>{unpaid.length ? 'Chờ đối soát' : 'Đã ghi nhận'}</span></div>
          <div className="rounded-2xl bg-[#f3f3ff] p-4"><div className="flex items-center gap-4"><ProgressRing value={tuitionTotal ? Math.min(100, Math.round(paidTotal / tuitionTotal * 100)) : 0} size={68} stroke={7} /><div><div className="text-xs text-slate-600">Đã đóng / tổng học phí</div><div className="mt-1 font-bold text-slate-950">{paidTotal.toLocaleString('vi-VN')} / {tuitionTotal.toLocaleString('vi-VN')} đ</div><div className="mt-1 text-xs text-emerald-800">Theo dữ liệu trung tâm ghi nhận</div></div></div></div>
          <Link to="/student/tuition" className="mt-4 inline-flex min-h-10 items-center gap-1 text-sm font-semibold text-indigo-700 hover:underline">Xem chi tiết học phí <ArrowRight size={15} /></Link>
        </div>}
        <div className="rounded-[24px] border border-indigo-100 bg-white p-5 shadow-[0_4px_18px_rgb(73_56_161/0.05)] sm:p-6">
          <div className="mb-3 flex items-center justify-between gap-3"><h2 className="flex items-center gap-2 text-lg font-bold text-slate-950"><Bell size={19} className="text-indigo-700" /> Thông báo mới</h2><Link to="/student/notifications" className="min-h-10 inline-flex items-center gap-1 text-sm font-semibold text-indigo-700 hover:underline">Xem tất cả <ArrowRight size={14} /></Link></div>
          {notifications.isLoading && <div className="h-20 animate-pulse rounded-xl bg-indigo-50" />}
          {notifications.isError && <p className="rounded-xl bg-rose-50 p-4 text-sm text-rose-800">Không thể tải thông báo.</p>}
          {!notifications.isLoading && !notifications.isError && unread.length === 0 && <p className="rounded-xl bg-[#f4f3ff] p-4 text-sm text-slate-600">Bạn đã đọc tất cả thông báo.</p>}
          <div className="space-y-2">
            {unread.slice(0, 2).map((n) => <div key={n.id} className="rounded-xl bg-[#f4f3ff] p-3.5"><div className="flex items-start gap-2.5"><span className="mt-1.5 h-2 w-2 shrink-0 rounded-full bg-indigo-700" /><div className="min-w-0"><div className="font-semibold leading-snug text-slate-900">{n.title}</div><p className="mt-1 line-clamp-2 text-sm text-slate-600">{n.message}</p></div></div></div>)}
          </div>
          {!notifications.isLoading && !notifications.isError && unread.length === 0 && notifications.data?.length ? <div className="mt-2 text-xs text-slate-500">Không có thông báo chưa đọc.</div> : null}
        </div>
      </section>

      <footer className="mt-9 flex flex-col gap-1 border-t border-indigo-100 pt-4 text-xs text-slate-500 sm:flex-row sm:items-center sm:justify-between"><span>© OEP · Cổng thông tin học tập trực tuyến</span><Link to="/student/calendar" className="inline-flex min-h-9 items-center gap-1 hover:text-indigo-700"><ClipboardList size={13} /> Xem lịch học <ArrowRight size={13} /></Link></footer>
    </div>
  )
}
