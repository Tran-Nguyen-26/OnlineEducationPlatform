import { useEffect, useMemo, useRef, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import {
  AlertTriangle, Archive, ArrowLeft, Award, Bell, Bot, CalendarDays, CheckCircle2, ChevronDown, ChevronRight, ClipboardList, Circle, FileQuestion, KeyRound, Menu, MessageCircle, Lock, Search, Sparkles, X,
} from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import { extractHeadings } from '../../lib/markdown'
import type { CourseOutlineResponse, StudentAssignmentResponse, StudentQuizResponse } from '../../types/api'
import { cn } from '../../lib/cn'
import { ProgressRing } from '../../components/ui/ProgressRing'
import { CourseQaTab } from '../../components/CourseQaTab'
import { SessionsPanel } from '../../components/SessionsPanel'
import { AnnouncementsPanel } from '../../components/AnnouncementsPanel'
import { QuizzesTab } from './course-viewer/QuizzesTab'
import { AssignmentsTab } from './course-viewer/AssignmentsTab'
import { AiTutorPanel } from './course-viewer/AiTutorPanel'
import { LessonView } from './learn/LessonView'
import { CompletionPanel } from './learn/CompletionPanel'
import { Toc } from './learn/Toc'
import type { FlatLesson } from './learn/types'

const VIEWS = [
  { key: 'ai', label: 'AI Tutor', icon: Bot },
  { key: 'completion', label: 'Hoàn thành khóa học', icon: Award },
  { key: 'quizzes', label: 'Bài kiểm tra', icon: FileQuestion },
  { key: 'assignments', label: 'Bài tập', icon: ClipboardList },
  { key: 'sessions', label: 'Lịch học & điểm danh', icon: CalendarDays },
  { key: 'announcements', label: 'Thông báo của khóa', icon: Bell },
  { key: 'qa', label: 'Hỏi đáp chung', icon: MessageCircle },
] as const
type ViewKey = (typeof VIEWS)[number]['key']

const lastKey = (courseId: string) => `oep:last-lesson:${courseId}`

function formatWatchDuration(seconds: number): string {
  const s = Math.max(0, Math.floor(seconds))
  const hours = Math.floor(s / 3600)
  const minutes = Math.floor((s % 3600) / 60)
  return `${hours}g ${String(minutes).padStart(2, '0')}p`
}

/** Docs/codelab-style learning page: outline on the left, article in the middle, "on this page" on the right, previous/next at the bottom. */
export function CourseViewerPage() {
  const { courseId } = useParams<{ courseId: string }>()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [params, setParams] = useSearchParams()
  const [menuOpen, setMenuOpen] = useState(false)
  const [filter, setFilter] = useState('')
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set())
  const [scrollEl, setScrollEl] = useState<HTMLElement | null>(null)
  const scrollRef = useRef<HTMLElement | null>(null)
  const [extendCode, setExtendCode] = useState('')
  const [extendError, setExtendError] = useState<string | null>(null)
  const [extendSuccess, setExtendSuccess] = useState<string | null>(null)
  const [liveQuota, setLiveQuota] = useState<{ watchedSeconds: number; limitSeconds: number; warning: boolean } | null>(null)

  const outlineQuery = useQuery({
    enabled: !!courseId,
    queryKey: ['student', 'courses', courseId, 'outline'],
    queryFn: () => apiClient.get<CourseOutlineResponse>(`/api/courses/${courseId}/outline`).then((r) => r.data),
  })
  const quizzesQuery = useQuery({
    enabled: !!courseId,
    queryKey: ['student', 'quizzes', courseId],
    queryFn: () => apiClient.get<StudentQuizResponse[]>(`/api/quizzes?courseId=${courseId}`).then((r) => r.data),
  })
  const assignmentsQuery = useQuery({
    enabled: !!courseId,
    queryKey: ['student', 'assignments', courseId],
    queryFn: () => apiClient.get<StudentAssignmentResponse[]>(`/api/assignments?courseId=${courseId}`).then((r) => r.data),
  })

  const outline = outlineQuery.data
  const extendMutation = useMutation({
    mutationFn: (code: string) => {
      if (!outline?.enrollmentId) throw new Error('Không tìm thấy thông tin ghi danh.')
      return apiClient.post(`/api/enrollments/${outline.enrollmentId}/extend`, { code })
    },
    onSuccess: () => {
      setExtendCode('')
      setExtendError(null)
      setExtendSuccess('Gia hạn truy cập thành công!')
      setLiveQuota(null)
      queryClient.invalidateQueries({ queryKey: ['student', 'courses', courseId, 'outline'] })
      queryClient.invalidateQueries({ queryKey: ['student', 'quizzes', courseId] })
      queryClient.invalidateQueries({ queryKey: ['student', 'assignments', courseId] })
      queryClient.invalidateQueries({ queryKey: ['student', 'enrollments'] })
      queryClient.invalidateQueries({ queryKey: ['student', 'progress'] })
    },
    onError: (err) => {
      setExtendSuccess(null)
      setExtendError(getApiErrorMessage(err))
    },
  })

  function handleExtendSubmit(e: FormEvent) {
    e.preventDefault()
    if (!extendCode.trim()) return
    extendMutation.mutate(extendCode.trim().toUpperCase())
  }
  const flat: FlatLesson[] = useMemo(
    () => (outline?.modules ?? []).flatMap((m) => m.lessons.map((l) => ({ ...l, moduleId: m.id, moduleTitle: m.title }))),
    [outline],
  )
  const done = flat.filter((l) => l.progressStatus === 'COMPLETED').length
  const percent = flat.length ? Math.round((done / flat.length) * 100) : 0

  const lessonParam = params.get('lesson')
  const viewParam = params.get('view') as ViewKey | null
  const tParam = params.get('t')
  const parsedT = tParam !== null ? Number(tParam) : NaN
  const initialSeekSeconds = Number.isFinite(parsedT) && parsedT >= 0 ? Math.floor(parsedT) : null
  const current = flat.find((l) => l.id === lessonParam) ?? null
  const view = VIEWS.find((v) => v.key === viewParam)?.key ?? null

  // Land on the learner's last lesson (or the first unfinished one) when no explicit target is in the URL.
  useEffect(() => {
    if (!courseId || flat.length === 0 || current || view) return
    let saved: string | null = null
    try { saved = localStorage.getItem(lastKey(courseId)) } catch { /* storage unavailable */ }
    const target = flat.find((l) => l.id === saved) ?? flat.find((l) => l.progressStatus !== 'COMPLETED') ?? flat[0]
    setParams({ lesson: target.id }, { replace: true })
  }, [courseId, flat, current, view, setParams])

  const currentId = current?.id
  useEffect(() => {
    if (currentId && courseId) { try { localStorage.setItem(lastKey(courseId), currentId) } catch { /* ignore */ } }
    scrollRef.current?.scrollTo?.({ top: 0 })
    setMenuOpen(false)
  }, [currentId, view, courseId])

  const headings = useMemo(
    () => (current ? current.contents.flatMap((c, i) => (c.contentType === 'TEXT' ? extractHeadings(c.textContent ?? '', `c${i}`) : [])) : []),
    [current],
  )

  if (!courseId) return null
  if (outlineQuery.isLoading) return <p className="p-8 text-slate-400">Đang tải...</p>
  if (outlineQuery.isError || !outline) {
    return (
      <div className="p-8">
        <p className="mb-3 text-red-600">{outlineQuery.isError ? getApiErrorMessage(outlineQuery.error) : 'Không thể tải khóa học.'}</p>
        <Link to="/student/explore" className="text-sm text-blue-600 hover:underline">Về danh mục khóa học</Link>
      </div>
    )
  }

  const idx = current ? flat.findIndex((l) => l.id === current.id) : -1
  const go = (lessonId: string) => setParams({ lesson: lessonId })
  const navigateLessonTimestamp = (lessonId: string, seconds?: number | null) => {
    if (seconds != null && Number.isFinite(seconds) && seconds >= 0) {
      setParams({ lesson: lessonId, t: String(Math.floor(seconds)) })
    } else {
      setParams({ lesson: lessonId })
    }
  }
  const q = filter.trim().toLowerCase()
  const isArchived = Boolean(outline.effectivelyArchived || outline.enrollmentStatus === 'ARCHIVED_STATIC')
  const effectiveReadOnly = outline.readOnly || isArchived
  const watchedSeconds = liveQuota?.watchedSeconds ?? outline.archivedMonthlyWatchedSeconds ?? 0
  const limitSeconds = liveQuota?.limitSeconds ?? outline.archivedMonthlyLimitSeconds ?? 54000
  const watchRatio = limitSeconds > 0 ? watchedSeconds / limitSeconds : 0
  const quotaWarning = Boolean(liveQuota?.warning || watchRatio >= 0.8)
  const quotaPercent = limitSeconds > 0 ? Math.min(100, Math.round(watchRatio * 100)) : 0

  const sidebar = (
    <div className="flex h-full flex-col">
      <div className="border-b border-slate-200 p-3">
        <div className="relative">
          <Search size={14} className="absolute top-2.5 left-2.5 text-slate-400" />
          <input value={filter} onChange={(e) => setFilter(e.target.value)} placeholder="Tìm bài học..." className="h-9 w-full rounded-md border border-slate-300 pr-3 pl-8 text-sm" />
        </div>
      </div>
      <nav className="flex-1 overflow-y-auto p-2">
        {outline.modules.map((m, mi) => {
          const lessons = m.lessons.filter((l) => !q || l.title.toLowerCase().includes(q))
          if (q && lessons.length === 0) return null
          const open = q ? true : !collapsed.has(m.id)
          const mDone = m.lessons.filter((l) => l.progressStatus === 'COMPLETED').length
          return (
            <div key={m.id} className="mb-1">
              <button
                onClick={() => setCollapsed((s) => { const n = new Set(s); if (n.has(m.id)) n.delete(m.id); else n.add(m.id); return n })}
                className="flex w-full items-center gap-2 rounded-md px-2 py-2 text-left text-sm font-semibold text-slate-800 hover:bg-slate-100"
              >
                {open ? <ChevronDown size={14} className="shrink-0" /> : <ChevronRight size={14} className="shrink-0" />}
                <span className="flex-1">{mi + 1}. {m.title}</span>
                <span className="text-xs font-normal text-slate-400">{mDone}/{m.lessons.length}</span>
              </button>
              <div className="collapse-grid" data-open={open}><div>
                <ul className="ml-3 border-l border-slate-200">
                  {lessons.map((l) => {
                    const active = l.id === current?.id
                    const hasCheck = quizzesQuery.data?.some((x) => x.lessonId === l.id) || assignmentsQuery.data?.some((x) => x.lessonId === l.id)
                    return (
                      <li key={l.id}>
                        <button
                          onClick={() => go(l.id)}
                          className={cn('-ml-px flex w-full items-start gap-2 border-l-2 py-1.5 pr-2 pl-3 text-left text-sm', l.locked && 'opacity-60',
                            active ? 'border-blue-600 bg-blue-50 font-medium text-blue-800' : 'border-transparent text-slate-600 hover:bg-slate-50')}
                        >
                          {l.locked ? <Lock size={15} className="mt-0.5 shrink-0 text-slate-400" /> : l.progressStatus === 'COMPLETED' ? <CheckCircle2 size={15} className="mt-0.5 shrink-0 text-green-600" />
                            : l.progressStatus === 'IN_PROGRESS' ? <Circle size={15} className="mt-0.5 shrink-0 fill-amber-200 text-amber-500" />
                            : <Circle size={15} className="mt-0.5 shrink-0 text-slate-300" />}
                          <div className="min-w-0 flex-1">
                            <span className="block">{l.title}</span>
                            {l.fastTracked && (
                              <span className="mt-1 inline-flex items-center gap-1 rounded-full bg-teal-100 px-1.5 py-0.5 text-[10px] font-semibold text-teal-800">
                                <Sparkles size={10} /> Fast-Track (Pre-test ≥ 85%)
                              </span>
                            )}
                          </div>
                          {hasCheck && <FileQuestion size={13} className="mt-1 shrink-0 text-slate-400" aria-label="Có bài kiểm tra" />}
                        </button>
                      </li>
                    )
                  })}
                </ul>
              </div></div>
            </div>
          )
        })}
        {outline.modules.length === 0 && <p className="p-3 text-sm text-slate-400">Khóa học chưa có nội dung.</p>}

        <div className="mt-3 border-t border-slate-200 pt-3">
          <div className="px-2 pb-1 text-xs font-semibold uppercase tracking-wide text-slate-400">Khóa học</div>
          {VIEWS.filter((v) => !(effectiveReadOnly && v.key === 'ai')).map((v) => (
            <button
              key={v.key}
              onClick={() => setParams({ view: v.key })}
              className={cn('flex w-full items-center gap-2 rounded-md px-2 py-2 text-left text-sm', view === v.key ? 'bg-blue-50 font-medium text-blue-800' : 'text-slate-600 hover:bg-slate-100')}
            >
              <v.icon size={15} /> {v.label}
            </button>
          ))}
        </div>
      </nav>
    </div>
  )

  return (
    <div className="flex h-screen flex-col bg-white">
      <header className="glass relative z-30 flex h-16 shrink-0 items-center gap-3 border-x-0 border-t-0 border-b-slate-200/80 px-4">
        <button className="rounded-md p-1.5 text-slate-600 hover:bg-slate-100 lg:hidden" onClick={() => setMenuOpen((v) => !v)} aria-label="Mục lục">
          {menuOpen ? <X size={20} /> : <Menu size={20} />}
        </button>
        <button onClick={() => navigate('/student/my-courses')} className="flex items-center gap-1 text-sm text-slate-500 hover:text-slate-900">
          <ArrowLeft size={16} /> <span className="hidden sm:inline">Khóa học của tôi</span>
        </button>
        <div className="mx-2 hidden h-5 w-px bg-slate-200 sm:block" />
        <h1 className="flex-1 truncate text-base font-bold text-slate-900">{outline.title}</h1>
        {!effectiveReadOnly && <button type="button" onClick={() => setParams({ view: 'ai' })}
          className="inline-flex items-center gap-1 rounded-lg border border-indigo-200 bg-indigo-50 px-3 py-2 text-sm font-medium text-indigo-700 hover:bg-indigo-100">
          <Bot size={16} /> AI Tutor
        </button>}
        <div className="flex items-center gap-3">
          <ProgressRing value={percent} size={42} stroke={5} />
          <span className="hidden text-sm font-medium text-slate-600 sm:inline">{done}/{flat.length} bài hoàn thành</span>
        </div>
      </header>

      {isArchived ? (
        <div className="shrink-0 border-b border-amber-200 bg-amber-50 px-4 py-3 text-xs text-amber-950">
          <div className="mx-auto flex max-w-6xl flex-col gap-3 lg:flex-row lg:items-center lg:justify-between">
            <div className="space-y-1">
              <div className="flex flex-wrap items-center gap-2 font-semibold">
                <Archive size={15} className="text-amber-700" />
                <span>Chế độ Lưu trữ tĩnh (ARCHIVED_STATIC — Chỉ đọc)</span>
                {outline.accessExpiresAt && (
                  <span className="rounded-full bg-amber-100 px-2 py-0.5 text-[11px] font-medium text-amber-800">
                    Hết hạn truy cập: {new Date(outline.accessExpiresAt).toLocaleString('vi-VN')}
                  </span>
                )}
              </div>
              <p className="text-amber-900/90">
                Bạn vẫn có thể xem lại bài học và làm Mini Quiz luyện tập. Bài thi chính thức, nộp bài tập, đăng Q&amp;A và AI Tutor đã tạm khóa.
              </p>
              <div className="flex flex-wrap items-center gap-3 pt-0.5">
                <span className="font-medium">
                  Hạn mức xem video tháng này: {formatWatchDuration(watchedSeconds)} / {formatWatchDuration(limitSeconds)} ({quotaPercent}%)
                </span>
                <div className="h-2 w-32 overflow-hidden rounded-full bg-amber-200/80">
                  <div
                    className={cn('h-full rounded-full transition-all', watchRatio >= 1 ? 'bg-red-600' : quotaWarning ? 'bg-amber-600' : 'bg-emerald-600')}
                    style={{ width: `${quotaPercent}%` }}
                  />
                </div>
                {quotaWarning && (
                  <span className={cn('inline-flex items-center gap-1 font-semibold', watchRatio >= 1 ? 'text-red-700' : 'text-amber-800')}>
                    <AlertTriangle size={13} />
                    {watchRatio >= 1
                      ? 'Đã đạt giới hạn 15 giờ/tháng ở chế độ lưu trữ.'
                      : 'Cảnh báo: Đã sử dụng ≥ 80% hạn mức xem video tháng này.'}
                  </span>
                )}
              </div>
            </div>

            {outline.enrollmentId && (
              <form onSubmit={handleExtendSubmit} className="flex flex-col gap-1 sm:flex-row sm:items-center">
                <label htmlFor="extend-code-input" className="sr-only">Nhập mã gia hạn (Extension Code)</label>
                <div className="relative">
                  <KeyRound size={13} className="absolute top-2.5 left-2.5 text-amber-700" />
                  <input
                    id="extend-code-input"
                    value={extendCode}
                    onChange={(e) => setExtendCode(e.target.value.toUpperCase())}
                    placeholder="Nhập mã gia hạn (Extension Code)"
                    className="h-8 w-64 rounded-md border border-amber-300 bg-white pr-2 pl-8 font-mono text-xs text-slate-900 placeholder:font-sans placeholder:text-slate-400 focus:border-amber-500 focus:outline-none"
                  />
                </div>
                <button
                  type="submit"
                  disabled={extendMutation.isPending || !extendCode.trim()}
                  className="h-8 rounded-md bg-amber-700 px-3 text-xs font-semibold text-white hover:bg-amber-800 disabled:opacity-50"
                >
                  {extendMutation.isPending ? 'Đang gia hạn...' : 'Gia hạn'}
                </button>
              </form>
            )}
          </div>
          {extendError && <p className="mx-auto mt-1.5 max-w-6xl text-xs font-medium text-red-700">{extendError}</p>}
          {extendSuccess && <p className="mx-auto mt-1.5 max-w-6xl text-xs font-medium text-emerald-700">{extendSuccess}</p>}
        </div>
      ) : outline.readOnly && (
        <div className="shrink-0 bg-emerald-50 px-4 py-1.5 text-center text-xs text-emerald-800">
          {outline.enrollmentStatus === 'COMPLETED'
            ? 'Bạn đã hoàn thành khóa học này — đang ở chế độ xem lại, tiến độ không thay đổi.'
            : 'Khóa học hiện ở chế độ chỉ đọc (đã kết thúc hoặc hết hạn truy cập).'}
        </div>
      )}
      {extendSuccess && !isArchived && (
        <div className="shrink-0 bg-emerald-50 px-4 py-1.5 text-center text-xs font-medium text-emerald-800">
          {extendSuccess}
        </div>
      )}
      <div className="relative flex min-h-0 flex-1">
        <aside className={cn('absolute inset-y-0 left-0 z-20 w-80 border-r border-slate-200 bg-white/95 backdrop-blur lg:static lg:block', menuOpen ? 'block shadow-xl' : 'hidden')}>{sidebar}</aside>

        <main ref={(el) => { scrollRef.current = el; if (el !== scrollEl) setScrollEl(el) }} className="min-w-0 flex-1 overflow-y-auto">
          <div className="mx-auto flex max-w-6xl gap-10 px-6 py-8 lg:px-10">
            <div className="min-w-0 max-w-3xl flex-1">
              {current && (
                <div key={current.id} className="animate-fade-up">
                <LessonView
                  courseId={courseId}
                  lesson={current}
                  prev={idx > 0 ? flat[idx - 1] : null}
                  next={idx >= 0 && idx < flat.length - 1 ? flat[idx + 1] : null}
                  onGo={go}
                  quizzes={quizzesQuery.data ?? []}
                  assignments={assignmentsQuery.data ?? []}
                  readOnly={effectiveReadOnly}
                  archived={isArchived}
                  initialSeekSeconds={initialSeekSeconds}
                  onNavigateLessonTimestamp={navigateLessonTimestamp}
                  onArchivedQuotaUpdate={setLiveQuota}
                />
                </div>
              )}
              {!current && view === 'completion' && <ViewShell title="Hoàn thành khóa học"><CompletionPanel courseId={courseId} /></ViewShell>}
              {!current && view === 'quizzes' && <ViewShell title="Bài kiểm tra"><QuizzesTab courseId={courseId} archived={isArchived} readOnly={effectiveReadOnly} /></ViewShell>}
              {!current && view === 'assignments' && <ViewShell title="Bài tập"><AssignmentsTab courseId={courseId} readOnly={effectiveReadOnly} /></ViewShell>}
              {!current && view === 'sessions' && <ViewShell title="Lịch học & điểm danh"><SessionsPanel courseId={courseId} staff={false} /></ViewShell>}
              {!current && view === 'announcements' && <ViewShell title="Thông báo của khóa"><AnnouncementsPanel courseId={courseId} canPost={false} /></ViewShell>}
              {!current && view === 'qa' && <ViewShell title="Hỏi đáp chung"><CourseQaTab courseId={courseId} readOnly={effectiveReadOnly} /></ViewShell>}
              {!current && view === 'ai' && !effectiveReadOnly && <AiTutorPanel courseId={courseId} onOpenCitation={(citation) => {
                if (citation.start_seconds != null && Number.isFinite(citation.start_seconds) && citation.start_seconds >= 0) {
                  setParams({ lesson: citation.lesson_id, t: String(Math.floor(citation.start_seconds)) })
                  return
                }
                const content = flat.find((lesson) => lesson.id === citation.lesson_id)?.contents.find((item) => item.id === citation.content_id)
                if (content && content.contentType !== 'TEXT' && content.contentType !== 'VIDEO') {
                  const opened = window.open('', '_blank')
                  void apiClient.get<{ viewUrl: string }>(`/api/lesson-contents/${citation.content_id}/view-url`)
                    .then(({ data }) => { if (opened) opened.location.href = data.viewUrl })
                    .catch(() => { opened?.close() })
                }
                setParams({ lesson: citation.lesson_id })
              }} />}
              {!current && view === 'ai' && effectiveReadOnly && (
                <ViewShell title="AI Tutor">
                  <div className="rounded-lg border border-amber-200 bg-amber-50 p-4 text-sm text-amber-900">
                    AI Tutor hiện tạm khóa trong chế độ chỉ đọc / lưu trữ tĩnh.
                  </div>
                </ViewShell>
              )}
              {!current && !view && flat.length === 0 && <p className="text-slate-400">Khóa học chưa có bài học nào.</p>}
            </div>
            {current && headings.length > 1 && <aside className="hidden w-56 shrink-0 xl:block"><Toc headings={headings} scrollEl={scrollEl} /></aside>}
          </div>
        </main>
      </div>
    </div>
  )
}

function ViewShell({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <div>
      <h1 className="mb-6 text-3xl font-bold tracking-tight text-slate-900">{title}</h1>
      {children}
    </div>
  )
}
