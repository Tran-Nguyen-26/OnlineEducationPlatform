import { useEffect, useMemo, useRef, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import {
  AlertTriangle, Archive, ArrowLeft, Award, Bell, Bot, CalendarDays, CheckCircle2, ChevronDown, ChevronRight, ClipboardList, Circle, FileQuestion, KeyRound, LayoutList, MessageCircle, Lock, Search, Sparkles, X,
} from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import { browserStorageUrl } from '../../lib/storageUrl'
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
import type { Citation } from './course-viewer/AiTutorPanel'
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
  const tocButtonRef = useRef<HTMLButtonElement | null>(null)
  const tocCloseRef = useRef<HTMLButtonElement | null>(null)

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
  const rawViewParam = params.get('view')
  const normalizedViewParam = rawViewParam === 'discussion' ? 'qa' : rawViewParam
  const viewParam = normalizedViewParam as ViewKey | null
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

  useEffect(() => {
    if (!menuOpen) return
    const previousOverflow = document.body.style.overflow
    const tocButton = tocButtonRef.current
    const onKeyDown = (event: KeyboardEvent) => { if (event.key === 'Escape') setMenuOpen(false) }
    document.body.style.overflow = 'hidden'
    window.addEventListener('keydown', onKeyDown)
    requestAnimationFrame(() => tocCloseRef.current?.focus())
    return () => {
      document.body.style.overflow = previousOverflow
      window.removeEventListener('keydown', onKeyDown)
      requestAnimationFrame(() => tocButton?.focus())
    }
  }, [menuOpen])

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
        <Link to="/student/my-courses" className="text-sm text-blue-600 hover:underline">Về danh mục khóa học</Link>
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
  const openCitation = (citation: Citation) => {

                if (citation.start_seconds != null && Number.isFinite(citation.start_seconds) && citation.start_seconds >= 0) {
                  setParams({ lesson: citation.lesson_id, t: String(Math.floor(citation.start_seconds)) })
                  return
                }
                const lesson = flat.find((item) => item.id === citation.lesson_id)
                const content = lesson?.contents.find((item) => item.id === citation.content_id)
                const cue = citation.heading?.match(/^(?:(\d{2}):)?(\d{2}):(\d{2})\.(\d{3})$/)
                const video = lesson?.contents.find((item) => item.contentType === 'VIDEO')
                if (content?.fileName?.toLowerCase().endsWith('.vtt') && cue && video?.transcodeStatus === 'READY') {
                  const seconds = Number(cue[1] ?? 0) * 3600 + Number(cue[2]) * 60 + Number(cue[3])
                  setParams({ lesson: citation.lesson_id, t: String(Math.max(0, seconds - 90)) })
                  return
                }
                if (content && content.contentType !== 'TEXT' && content.contentType !== 'VIDEO') {
                  const opened = window.open('', '_blank')
                  void apiClient.get<{ viewUrl: string }>(`/api/lesson-contents/${citation.content_id}/view-url`)
                    .then(({ data }) => { if (opened) {
                      const url = new URL(browserStorageUrl(data.viewUrl), window.location.href)
                      if (citation.page_number && (content.contentType === 'PDF' || content.mimeType === 'application/pdf')) {
                        url.hash = `page=${citation.page_number}`
                      }
                      opened.location.href = url.toString()
                    } })
                    .catch(() => { opened?.close() })
                }
                setParams({ lesson: citation.lesson_id })
               }
  const q = filter.trim().toLowerCase()
  const isArchived = Boolean(outline.effectivelyArchived || outline.enrollmentStatus === 'ARCHIVED_STATIC')
  const effectiveReadOnly = outline.readOnly || isArchived
  const watchedSeconds = liveQuota?.watchedSeconds ?? outline.archivedMonthlyWatchedSeconds ?? 0
  const limitSeconds = liveQuota?.limitSeconds ?? outline.archivedMonthlyLimitSeconds ?? 54000
  const watchRatio = limitSeconds > 0 ? watchedSeconds / limitSeconds : 0
  const quotaWarning = Boolean(liveQuota?.warning || watchRatio >= 0.8)
  const quotaPercent = limitSeconds > 0 ? Math.min(100, Math.round(watchRatio * 100)) : 0

  const contents = (
    <div className="flex min-h-0 flex-1 flex-col">
      <div className="border-b border-indigo-100 bg-[#faf9ff] p-3.5">
        <div className="relative">
          <Search size={15} className="absolute top-3 left-3 text-indigo-500" />
          <input value={filter} onChange={(e) => setFilter(e.target.value)} placeholder="Tìm bài học..." className="h-11 w-full rounded-xl border border-indigo-100 bg-white pr-3 pl-9 text-sm outline-none focus:border-indigo-400 focus:ring-2 focus:ring-indigo-100" />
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
                className="flex min-h-11 w-full items-center gap-2 rounded-xl px-2.5 py-2 text-left text-sm font-semibold text-slate-800 hover:bg-indigo-50"
              >
                {open ? <ChevronDown size={14} className="shrink-0" /> : <ChevronRight size={14} className="shrink-0" />}
                <span className="flex-1">{mi + 1}. {m.title}</span>
                <span className="text-xs font-normal text-slate-400">{mDone}/{m.lessons.length}</span>
              </button>
              <div className="collapse-grid" data-open={open}><div>
                <ul className="ml-3 border-l border-slate-200">
                  {lessons.map((l) => {
                    const active = l.id === current?.id
                    const hasQuiz = quizzesQuery.data?.some((x) => x.lessonId === l.id)
                    const hasAssignment = assignmentsQuery.data?.some((x) => x.lessonId === l.id)
                    return (
                      <li key={l.id}>
                        <button
                          onClick={() => go(l.id)}
                          aria-label={l.locked ? `${l.title} (Đã khóa)` : l.title}
                          className={cn('-ml-px flex min-h-11 w-full items-start gap-2 border-l-2 py-2 pr-2 pl-3 text-left text-sm', l.locked && 'opacity-65',
                            active ? 'border-indigo-600 bg-indigo-50 font-semibold text-indigo-900' : 'border-transparent text-slate-600 hover:bg-indigo-50/70')}
                        >
                          {l.locked ? <Lock size={15} className="mt-0.5 shrink-0 text-slate-400" /> : l.progressStatus === 'COMPLETED' ? <CheckCircle2 size={15} className="mt-0.5 shrink-0 text-green-600" />
                            : l.progressStatus === 'IN_PROGRESS' ? <Circle size={15} className="mt-0.5 shrink-0 fill-amber-200 text-amber-500" />
                            : <Circle size={15} className="mt-0.5 shrink-0 text-slate-300" />}
                          <div className="min-w-0 flex-1">
                            <span className="block">{l.title}</span>
                            {l.locked && (
                              <span className="mt-0.5 inline-flex items-center rounded bg-slate-100 px-1.5 py-0.5 text-[10px] font-medium text-slate-500">
                                Chưa mở khóa
                              </span>
                            )}
                            {l.fastTracked && (
                              <span className="mt-1 inline-flex items-center gap-1 rounded-full bg-teal-100 px-1.5 py-0.5 text-[10px] font-semibold text-teal-800">
                                <Sparkles size={10} /> Fast-Track (Pre-test ≥ 85%)
                              </span>
                            )}
                          </div>
                          {hasQuiz && <FileQuestion size={13} className="mt-1 shrink-0 text-slate-400" aria-label="Có bài kiểm tra" />}
                          {!hasQuiz && hasAssignment && <ClipboardList size={13} className="mt-1 shrink-0 text-slate-400" aria-label="Có bài tập" />}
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
              className={cn('flex min-h-11 w-full items-center gap-2 rounded-xl px-2.5 py-2 text-left text-sm', view === v.key ? 'bg-indigo-50 font-semibold text-indigo-900' : 'text-slate-600 hover:bg-indigo-50/70')}
            >
              <v.icon size={15} /> {v.label}
            </button>
          ))}
        </div>
      </nav>
    </div>
  )

  return (
    <div className="flex h-full min-h-0 flex-col bg-[#faf8ff]">
      <header className="relative z-30 flex h-16 shrink-0 items-center gap-2 border-x-0 border-t-0 border-b border-indigo-100 bg-white px-3 shadow-sm sm:gap-3 sm:px-5">
        <button onClick={() => navigate('/student/my-courses')} className="flex min-h-10 shrink-0 items-center gap-1 rounded-lg px-1 text-sm font-medium text-slate-500 hover:bg-indigo-50 hover:text-indigo-800">
          <ArrowLeft size={16} /> <span className="hidden sm:inline">Khóa học của tôi</span>
        </button>
        <div className="mx-2 hidden h-5 w-px bg-slate-200 sm:block" />
        <h1 className="flex-1 truncate text-sm font-bold text-slate-950 sm:text-base">{outline.title}</h1>
        <button ref={tocButtonRef} type="button" onClick={() => setMenuOpen(true)} className="inline-flex min-h-10 shrink-0 items-center gap-2 rounded-xl border border-indigo-200 bg-white px-3 text-sm font-semibold text-indigo-800 shadow-sm transition hover:bg-indigo-50 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-600 lg:hidden" aria-haspopup="dialog" aria-expanded={menuOpen}>
          <LayoutList size={17} /> <span>Mục lục</span>
        </button>
        {!effectiveReadOnly && <button type="button" onClick={() => setParams({ view: 'ai' })}
          className="inline-flex min-h-10 items-center gap-1 rounded-lg border border-indigo-200 bg-indigo-50 px-2.5 py-2 text-sm font-medium text-indigo-700 hover:bg-indigo-100 sm:px-3">
          <Bot size={16} /> <span className="hidden sm:inline">AI Tutor</span>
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
        <aside aria-label="Mục lục khóa học" className="hidden w-72 shrink-0 flex-col border-r border-indigo-100 bg-white lg:flex">
          {contents}
        </aside>
        <div ref={(el) => { scrollRef.current = el; if (el !== scrollEl) setScrollEl(el) }} className="min-w-0 flex-1 overflow-y-auto">
          <div className="mx-auto max-w-6xl px-4 py-5 sm:px-6 sm:py-8 lg:px-10">
            <div className="mx-auto w-full max-w-4xl">
              {current && (
                <div key={current.id} className="animate-fade-up">
                {headings.length > 1 && <details open className="mb-5 rounded-2xl border border-indigo-100 bg-white p-4 shadow-sm">
                  <summary className="min-h-10 cursor-pointer content-center text-sm font-semibold text-slate-800">Trong bài này</summary>
                  <div className="mt-3"><Toc headings={headings} scrollEl={scrollEl} /></div>
                </details>}
                <div className="rounded-[26px] border border-indigo-100 bg-white p-4 shadow-[0_6px_24px_rgb(73_56_161/0.06)] sm:p-6 lg:p-8">
                  <LessonView
                  courseId={courseId}
                  lesson={current}
                  prev={idx > 0 ? flat[idx - 1] : null}
                  next={idx >= 0 && idx < flat.length - 1 ? flat[idx + 1] : null}
                  onGo={go}
                  onOpenCitation={openCitation}
                  quizzes={quizzesQuery.data ?? []}
                  assignments={assignmentsQuery.data ?? []}
                  readOnly={effectiveReadOnly}
                  archived={isArchived}
                  initialSeekSeconds={initialSeekSeconds}
                  onNavigateLessonTimestamp={navigateLessonTimestamp}
                  onArchivedQuotaUpdate={setLiveQuota}
                />
                </div>
                </div>
              )}
              {!current && view === 'completion' && <ViewShell title="Hoàn thành khóa học"><CompletionPanel courseId={courseId} /></ViewShell>}
              {!current && view === 'quizzes' && <ViewShell title="Bài kiểm tra"><QuizzesTab courseId={courseId} onOpenCitation={openCitation} archived={isArchived} readOnly={effectiveReadOnly} /></ViewShell>}
              {!current && view === 'assignments' && <ViewShell title="Bài tập"><AssignmentsTab courseId={courseId} readOnly={effectiveReadOnly} /></ViewShell>}
              {!current && view === 'sessions' && <ViewShell title="Lịch học & điểm danh"><SessionsPanel courseId={courseId} staff={false} /></ViewShell>}
              {!current && view === 'announcements' && <ViewShell title="Thông báo của khóa"><AnnouncementsPanel courseId={courseId} canPost={false} /></ViewShell>}
              {!current && view === 'qa' && <ViewShell title="Hỏi đáp chung"><CourseQaTab courseId={courseId} readOnly={effectiveReadOnly} /></ViewShell>}
              {!current && view === 'ai' && !effectiveReadOnly && <AiTutorPanel courseId={courseId} onOpenCitation={openCitation} />}
              {!current && view === 'ai' && effectiveReadOnly && (
                <ViewShell title="AI Tutor">
                  <div className="rounded-lg border border-amber-200 bg-amber-50 p-4 text-sm text-amber-900">
                    AI Tutor hiện tạm khóa trong chế độ chỉ đọc / lưu trữ tĩnh.
                  </div>
                </ViewShell>
              )}

              {!current && !view && flat.length === 0 && <p className="text-slate-400">Khóa học chưa có bài học nào.</p>}
            </div>
          </div>
        </div>
      </div>

      {menuOpen && <div className="fixed inset-0 z-[70] grid place-items-center bg-slate-950/45 p-3 backdrop-blur-sm sm:p-6" onMouseDown={(event) => { if (event.target === event.currentTarget) setMenuOpen(false) }}>
        <section role="dialog" aria-modal="true" aria-labelledby="course-toc-title" className="flex h-[min(78dvh,720px)] w-[min(94vw,480px)] max-h-full flex-col overflow-hidden rounded-3xl border border-indigo-100 bg-white shadow-2xl">
          <div className="flex shrink-0 items-center justify-between border-b border-indigo-100 px-4 py-3.5 sm:px-5">
            <div className="min-w-0"><p className="text-[11px] font-bold tracking-[0.12em] text-indigo-700 uppercase">Không gian học tập</p><h2 id="course-toc-title" className="truncate text-lg font-bold text-slate-950">Mục lục khóa học</h2></div>
            <button ref={tocCloseRef} type="button" onClick={() => setMenuOpen(false)} aria-label="Đóng mục lục" className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl text-slate-500 hover:bg-slate-100 hover:text-slate-900 focus-visible:outline-2 focus-visible:outline-indigo-600"><X size={20} /></button>
          </div>
          {contents}
        </section>
      </div>}
    </div>
  )
}

function ViewShell({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <div className="rounded-[26px] border border-indigo-100 bg-white p-5 shadow-[0_6px_24px_rgb(73_56_161/0.06)] sm:p-7">
      <h1 className="mb-6 text-2xl font-bold tracking-tight text-slate-950 sm:text-3xl">{title}</h1>
      {children}
    </div>
  )
}
