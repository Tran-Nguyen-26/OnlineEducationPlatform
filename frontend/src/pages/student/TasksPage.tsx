import { useState } from 'react'
import { Link } from 'react-router-dom'
import { ArrowRight, CalendarClock, CheckCircle2, ClipboardList, FileQuestion } from 'lucide-react'
import { getApiErrorMessage } from '../../lib/apiClient'
import { STATUS_LABEL, useCourseTasks, type TaskStatus } from './useCourseTasks'

const FILTERS: Array<{ key: 'ALL' | TaskStatus; label: string }> = [
  { key: 'ALL', label: 'Tất cả' },
  { key: 'TODO', label: 'Chưa làm' },
  { key: 'DONE', label: 'Đã nộp' },
  { key: 'GRADED', label: 'Đã chấm' },
  { key: 'OVERDUE', label: 'Quá hạn' },
]

const statusTone: Record<TaskStatus, string> = {
  TODO: 'bg-amber-100 text-amber-900',
  DONE: 'bg-blue-100 text-blue-900',
  GRADED: 'bg-emerald-100 text-emerald-900',
  OVERDUE: 'bg-rose-100 text-rose-900',
}

const formatDeadline = (deadline: string | null) => deadline
  ? new Date(deadline).toLocaleString('vi-VN', { dateStyle: 'medium', timeStyle: 'short' })
  : 'Không có hạn'

export function TasksPage() {
  const { tasks, loading, error } = useCourseTasks()
  const [filter, setFilter] = useState<'ALL' | TaskStatus>('ALL')
  const rows = tasks
    .filter((t) => filter === 'ALL' || t.status === filter)
    .sort((a, b) => (a.deadline ?? '9999').localeCompare(b.deadline ?? '9999'))

  return (
    <div className="mx-auto max-w-[1320px]">
      <div className="mb-5 flex flex-col justify-between gap-3 sm:flex-row sm:items-end">
        <div><p className="mb-1 text-xs font-bold tracking-[0.12em] text-indigo-700 uppercase">Theo dõi tiến độ</p><h1 className="text-3xl font-extrabold tracking-tight text-slate-950">Bài tập & Quiz</h1><p className="mt-2 text-sm text-slate-600">Bài cần hoàn thành, hạn nộp và kết quả của các khóa học bạn đang theo.</p></div>
        <div className="flex w-fit items-center gap-2 rounded-xl border border-indigo-100 bg-white px-3.5 py-2.5 text-sm font-semibold text-slate-700"><ClipboardList size={17} className="text-indigo-700" />{rows.length} mục</div>
      </div>
      {error && <p role="alert" className="mb-4 rounded-2xl border border-rose-200 bg-rose-50 p-4 text-sm text-rose-800">{getApiErrorMessage(error)}</p>}

      <div className="mb-4 flex gap-2 overflow-x-auto pb-1" role="group" aria-label="Lọc bài tập theo trạng thái">
        {FILTERS.map((f) => (
          <button
            key={f.key}
            type="button"
            onClick={() => setFilter(f.key)}
            aria-pressed={filter === f.key}
            className={`min-h-11 shrink-0 rounded-full border px-4 text-sm font-semibold transition focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-600 ${filter === f.key ? 'border-indigo-700 bg-indigo-700 text-white shadow-sm' : 'border-indigo-100 bg-white text-slate-700 hover:border-indigo-300 hover:bg-indigo-50'}`}
          >{f.label}</button>
        ))}
      </div>

      <div className="overflow-hidden rounded-2xl border border-indigo-100 bg-white shadow-[0_4px_18px_rgb(73_56_161/0.05)]">
        <div className="hidden overflow-x-auto lg:block">
          <table className="w-full min-w-[900px] text-left text-sm">
            <thead className="bg-[#f4f3ff] text-slate-600"><tr><th className="px-5 py-3.5 font-semibold">Loại</th><th className="px-5 py-3.5 font-semibold">Tên</th><th className="px-5 py-3.5 font-semibold">Khóa học</th><th className="px-5 py-3.5 font-semibold">Hạn nộp</th><th className="px-5 py-3.5 font-semibold">Trạng thái</th><th className="px-5 py-3.5 font-semibold">Điểm</th></tr></thead>
            <tbody className="divide-y divide-indigo-50">
              {loading && <tr><td className="px-5 py-8 text-slate-500" colSpan={6}><span className="inline-flex items-center gap-2"><span className="h-4 w-4 animate-spin rounded-full border-2 border-indigo-200 border-t-indigo-700" />Đang tải bài tập và quiz…</span></td></tr>}
              {!loading && rows.map((task) => {
                const targetUrl = `/student/courses/${task.courseId}?view=${task.kind === 'QUIZ' ? 'quizzes' : 'assignments'}`
                return (
                  <tr key={task.key} className="transition hover:bg-indigo-50/50">
                    <td className="px-5 py-4"><span className="inline-flex items-center gap-2 text-slate-600">{task.kind === 'QUIZ' ? <FileQuestion size={16} className="text-indigo-700" /> : <ClipboardList size={16} className="text-indigo-700" />}{task.kind === 'QUIZ' ? 'Quiz' : 'Bài tập'}</span></td>
                    <td className="max-w-sm px-5 py-4 font-semibold text-slate-950"><Link to={targetUrl} className="hover:text-indigo-700 hover:underline">{task.title}</Link></td>
                    <td className="px-5 py-4 text-slate-600">{task.courseTitle}</td>
                    <td className="px-5 py-4 text-slate-600">{formatDeadline(task.deadline)}</td>
                    <td className="px-5 py-4"><span className={`inline-flex rounded-full px-2.5 py-1 text-xs font-bold ${statusTone[task.status]}`}>{task.inProgress ? 'Đang làm' : STATUS_LABEL[task.status]}</span></td>
                    <td className="px-5 py-4 font-semibold text-slate-800">{task.score != null ? (task.maxScore ? `${task.score}/${task.maxScore}` : task.score) : '—'}</td>
                  </tr>
                )
              })}
              {!loading && !error && rows.length === 0 && <tr><td className="px-5 py-12 text-center text-slate-500" colSpan={6}><CheckCircle2 size={24} className="mx-auto mb-2 text-emerald-700" />Không có mục nào trong trạng thái này.</td></tr>}
            </tbody>
          </table>
        </div>

        <div className="space-y-3 p-3 lg:hidden">
          {loading && <div className="space-y-3 p-2" aria-live="polite"><div className="h-32 animate-pulse rounded-2xl bg-indigo-50" /><div className="h-32 animate-pulse rounded-2xl bg-indigo-50" /></div>}
          {!loading && rows.map((task) => {
            const targetUrl = `/student/courses/${task.courseId}?view=${task.kind === 'QUIZ' ? 'quizzes' : 'assignments'}`
            return (
              <article key={task.key} className="rounded-2xl border border-indigo-100 bg-white p-4">
                <div className="mb-2 flex flex-wrap items-center justify-between gap-2"><span className="inline-flex items-center gap-1.5 text-xs font-semibold text-indigo-800">{task.kind === 'QUIZ' ? <FileQuestion size={15} /> : <ClipboardList size={15} />}{task.kind === 'QUIZ' ? 'Quiz' : 'Bài tập'}</span><span className={`rounded-full px-2.5 py-1 text-[11px] font-bold ${statusTone[task.status]}`}>{task.inProgress ? 'Đang làm' : STATUS_LABEL[task.status]}</span></div>
                <h2 className="font-bold leading-snug text-slate-950"><Link to={targetUrl} className="hover:text-indigo-700">{task.title}</Link></h2>
                <p className="mt-1 text-sm text-slate-600">{task.courseTitle}</p>
                <div className="mt-3 flex flex-wrap items-center justify-between gap-x-3 gap-y-2 border-t border-indigo-50 pt-3 text-xs text-slate-600"><span className="inline-flex items-center gap-1.5"><CalendarClock size={14} />{formatDeadline(task.deadline)}</span><span>Điểm: <strong className="text-slate-900">{task.score != null ? (task.maxScore ? `${task.score}/${task.maxScore}` : task.score) : '—'}</strong></span></div>
                <Link to={targetUrl} className="mt-3 inline-flex min-h-10 items-center gap-1 text-sm font-semibold text-indigo-700">Mở {task.kind === 'QUIZ' ? 'quiz' : 'bài tập'} <ArrowRight size={15} /></Link>
              </article>
            )
          })}
          {!loading && !error && rows.length === 0 && <div className="px-4 py-10 text-center text-sm text-slate-500"><CheckCircle2 size={24} className="mx-auto mb-2 text-emerald-700" />Không có mục nào trong trạng thái này.</div>}
        </div>
      </div>
    </div>
  )
}
