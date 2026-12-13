import { useCallback, useEffect, useRef, useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { ArrowLeft, ArrowRight, Bot, CheckCircle2, Circle, Clock, Lock, PartyPopper, Sparkles, X } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import type { AssignmentResponseLike, FlatLesson } from './types'
import type { ContentType, StudentQuizResponse } from '../../../types/api'
import type { TimestampContext } from '../../../types/wave4Ai'
import { Button } from '../../../components/ui/Button'
import { CourseQaTab } from '../../../components/CourseQaTab'
import { LessonContent } from './LessonContent'
import type { VideoPlayerController } from './HlsVideo'
import type { ArchivedQuotaInfo } from './useStreamHeartbeat'
import { NotesPanel } from './NotesPanel'
import { useVideoProgress } from './useVideoProgress'
import { AiTutorPanel } from '../course-viewer/AiTutorPanel'
import { QuizRow } from '../course-viewer/QuizzesTab'
import { AssignmentRow } from '../course-viewer/AssignmentsTab'
import type { Citation } from '../course-viewer/AiTutorPanel'

export function readingMinutes(lesson: FlatLesson) {
  const words = lesson.contents.filter((c) => c.contentType === 'TEXT').reduce((n, c) => n + (c.textContent?.split(/\s+/).length ?? 0), 0)
  return Math.max(1, Math.round(words / 200))
}

export function LessonView({
  courseId,
  lesson,
  prev,
  next,
  onGo,
  onOpenCitation,
  quizzes,
  assignments,
  readOnly,
  archived,
  initialSeekSeconds,
  onNavigateLessonTimestamp,
  onArchivedQuotaUpdate,
}: {

  courseId: string
  lesson: FlatLesson
  prev: FlatLesson | null
  next: FlatLesson | null
  onGo: (lessonId: string) => void
  onOpenCitation?: (citation: Citation) => void
  quizzes: StudentQuizResponse[]
  assignments: AssignmentResponseLike[]
  readOnly: boolean
  archived?: boolean
  initialSeekSeconds?: number | null
  onNavigateLessonTimestamp?: (lessonId: string, seconds?: number | null) => void
  onArchivedQuotaUpdate?: (info: ArchivedQuotaInfo) => void
}) {
  if (lesson.locked) {
    return (
      <article>
        <div className="mb-2 text-sm text-slate-500">{lesson.moduleTitle}</div>
        <h1 className="text-3xl font-bold tracking-tight text-slate-900">{lesson.title}</h1>
        <div className="mt-8 flex items-start gap-3 rounded-2xl border border-amber-200 bg-amber-50 p-5 text-amber-950">
          <Lock size={20} className="mt-0.5 shrink-0" />
          <div className="text-sm"><div className="font-semibold">Bài học chưa mở</div>Khóa học này học tuần tự — hãy hoàn thành các bài bắt buộc phía trước để mở bài này.</div>
        </div>
        {prev && <Button variant="secondary" className="mt-6" onClick={() => onGo(prev.id)}><ArrowLeft size={16} /> Về bài trước: {prev.title}</Button>}
      </article>
    )
  }
  return (
    <LessonBody
      courseId={courseId}
      lesson={lesson}
      prev={prev}
      next={next}
      onGo={onGo}
      onOpenCitation={onOpenCitation}
      quizzes={quizzes}
      assignments={assignments}
      readOnly={readOnly}
      archived={archived}
      initialSeekSeconds={initialSeekSeconds}
      onNavigateLessonTimestamp={onNavigateLessonTimestamp}
      onArchivedQuotaUpdate={onArchivedQuotaUpdate}
    />
  )
}

function LessonBody({
  courseId,
  lesson,
  prev,
  next,
  onGo,
  onOpenCitation,
  quizzes,
  assignments,
  readOnly,
  archived,
  initialSeekSeconds,
  onNavigateLessonTimestamp,
  onArchivedQuotaUpdate,
}: {

  courseId: string
  lesson: FlatLesson
  prev: FlatLesson | null
  next: FlatLesson | null
  onGo: (lessonId: string) => void
  onOpenCitation?: (citation: Citation) => void
  quizzes: StudentQuizResponse[]
  assignments: AssignmentResponseLike[]
  readOnly: boolean
  archived?: boolean
  initialSeekSeconds?: number | null
  onNavigateLessonTimestamp?: (lessonId: string, seconds?: number | null) => void
  onArchivedQuotaUpdate?: (info: ArchivedQuotaInfo) => void
}) {
  const queryClient = useQueryClient()
  const [error, setError] = useState<string | null>(null)
  const [finished, setFinished] = useState(false)
  const completed = lesson.progressStatus === 'COMPLETED'
  const started = useRef<string | null>(null)
  const videoControllerRef = useRef<VideoPlayerController | null>(null)
  const appliedSeekKeyRef = useRef<string | null>(null)
  const [livePercent, setLivePercent] = useState(0)
  const [elapsed, setElapsed] = useState(0)
  const [localDocReadAt, setLocalDocReadAt] = useState<string | null>(lesson.docReadAt ?? null)
  const [aiDrawerOpen, setAiDrawerOpen] = useState(false)
  const [aiTimestampContext, setAiTimestampContext] = useState<TimestampContext | null>(null)
  const hasUploadedVideo = lesson.contents.some((c) => c.contentType === 'VIDEO' || Boolean(c.mimeType?.startsWith('video/')))
  const reportVideo = useVideoProgress(courseId, lesson.id, !readOnly, hasUploadedVideo)
  const onVideoPercent = (p: number, contentType?: ContentType) => {
    setLivePercent((v) => Math.max(v, Math.floor(p)))
    reportVideo(p, contentType)
  }
  const handleVideoController = useCallback(
    (ctrl: VideoPlayerController | null) => {
      videoControllerRef.current = ctrl
      if (ctrl && initialSeekSeconds != null && Number.isFinite(initialSeekSeconds) && initialSeekSeconds >= 0) {
        const key = `${lesson.id}:${initialSeekSeconds}`
        if (appliedSeekKeyRef.current !== key) {
          appliedSeekKeyRef.current = key
          ctrl.seekTo(initialSeekSeconds)
        }
      }
    },
    [initialSeekSeconds, lesson.id],
  )
  useEffect(() => {
    if (
      videoControllerRef.current &&
      initialSeekSeconds != null &&
      Number.isFinite(initialSeekSeconds) &&
      initialSeekSeconds >= 0
    ) {
      const key = `${lesson.id}:${initialSeekSeconds}`
      if (appliedSeekKeyRef.current !== key) {
        appliedSeekKeyRef.current = key
        videoControllerRef.current.seekTo(initialSeekSeconds)
      }
    }
  }, [initialSeekSeconds, lesson.id])
  const getVideoTimestamp = useCallback(() => {
    const ctrl = videoControllerRef.current
    return ctrl ? Math.floor(ctrl.getCurrentTime()) : null
  }, [])
  const handleSeekTimestamp = useCallback((sec: number) => {
    videoControllerRef.current?.seekTo(sec)
  }, [])
  const openAiAtCurrentTimestamp = useCallback(() => {
    const rawSec = getVideoTimestamp() ?? 0
    const seconds = Math.max(0, Math.floor(rawSec))
    setAiTimestampContext({
      lessonId: lesson.id,
      lessonTitle: lesson.title,
      seconds,
    })
    setAiDrawerOpen(true)
  }, [getVideoTimestamp, lesson.id, lesson.title])

  const progress = useMutation({
    mutationFn: (status: 'IN_PROGRESS' | 'COMPLETED') => apiClient.patch(`/api/lessons/${lesson.id}/progress`, { status }).then(() => status),
    onSuccess: (status) => {
      setError(null)
      queryClient.invalidateQueries({ queryKey: ['student', 'courses', courseId, 'outline'] })
      queryClient.invalidateQueries({ queryKey: ['student', 'progress'] })
      if (status === 'COMPLETED') {
        if (next) onGo(next.id)
        else setFinished(true)
      }
    },
    onError: (e) => setError(getApiErrorMessage(e)),
  })

  useEffect(() => {
    setLocalDocReadAt(lesson.docReadAt ?? null)
    setAiDrawerOpen(false)
    setAiTimestampContext(null)
    appliedSeekKeyRef.current = null
  }, [lesson.id, lesson.docReadAt])

  // First visit marks the lesson IN_PROGRESS so the server starts counting time on it (completion rules, GAPS G2).
  useEffect(() => {
    setFinished(false)
    setError(null)
    setLivePercent(0)
    setElapsed(0)
    const tick = window.setInterval(() => setElapsed((n) => n + 1), 1000)
    if (!readOnly && lesson.progressStatus === 'NOT_STARTED' && started.current !== lesson.id) {
      started.current = lesson.id // guards against the duplicate effect run (StrictMode) racing to create the progress row
      progress.mutate('IN_PROGRESS')
    }
    return () => window.clearInterval(tick)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [lesson.id])

  const lessonQuizzes = quizzes.filter((q) => q.lessonId === lesson.id)
  const requiredQuizzes = lessonQuizzes.filter((q) => q.quizType !== 'PRE_TEST')
  const lessonAssignments = assignments.filter((a) => a.lessonId === lesson.id)
  const effectiveDocReadAt = lesson.docReadAt ?? localDocReadAt
  const videos = lesson.contents.filter((item) => item.contentType === 'VIDEO')
  const vttTracks = lesson.contents.filter((item) => item.contentType === 'FILE' && item.uploadStatus === 'AVAILABLE' && item.fileName?.toLowerCase().endsWith('.vtt'))
  const subtitleContentId = videos.length === 1 && vttTracks.length === 1 ? vttTracks[0].id : null

  return (
    <article>
      <div className="mb-2 text-sm text-slate-500">{lesson.moduleTitle}</div>
      <h1 className="text-3xl font-extrabold tracking-tight text-slate-900 sm:text-4xl">{lesson.title}</h1>
      <div className="mt-3 h-1 w-14 rounded-full bg-gradient-to-r from-indigo-500 to-teal-400" />
      <div className="mt-3 flex flex-wrap items-center gap-2 text-xs font-medium text-slate-600">
        <span className="inline-flex min-h-8 items-center gap-1.5 rounded-full bg-[#f4f3ff] px-3"><Clock size={14} /> ~{readingMinutes(lesson)} phút đọc</span>
        <span className="inline-flex min-h-8 items-center rounded-full bg-[#f4f3ff] px-3">{lesson.required ? 'Bài bắt buộc' : 'Bài tham khảo'}</span>
        {lesson.fastTracked && (
          <span className="inline-flex min-h-8 items-center gap-1 rounded-full bg-teal-100 px-3 font-semibold text-teal-800">
            <Sparkles size={12} /> Fast-Track (Pre-test ≥ 85%)
          </span>
        )}
        {completed && <span className="inline-flex min-h-8 items-center gap-1.5 rounded-full bg-emerald-100 px-3 font-semibold text-emerald-900"><CheckCircle2 size={14} /> Đã hoàn thành</span>}
      </div>
      {lesson.fastTracked && (
        <div className="mt-4 flex items-start gap-2.5 rounded-lg border border-teal-200 bg-teal-50 px-4 py-3 text-xs text-teal-900">
          <Sparkles size={16} className="mt-0.5 shrink-0 text-teal-700" />
          <div>
            <span className="font-semibold">Đã mở khóa Fast-Track (Pre-test ≥ 85%):</span> Bạn đã đạt từ 85% trở lên ở bài kiểm tra đầu vào — được miễn khóa tuần tự và yêu cầu phần trăm xem video cho bài học này.
          </div>
        </div>
      )}
      {lesson.description && <p className="mt-5 text-base leading-8 text-slate-700 sm:text-lg">{lesson.description}</p>}

      <div className="mt-4">
        {lesson.contents.map((c, i) => (
          <LessonContent
            key={c.id}
            courseId={courseId}
            content={c}
            lessonId={lesson.id}
            idPrefix={`c${i}`}
            onVideoPercent={onVideoPercent}
            requireDocRead={lesson.completionRequirement?.requireDocRead}
            docReadAt={effectiveDocReadAt}
            readOnly={readOnly}
            initialSeekSeconds={initialSeekSeconds}
            subtitleContentId={c.id === videos[0]?.id ? subtitleContentId : null}
            onDocReadSuccess={setLocalDocReadAt}
            onVideoController={handleVideoController}
            onQuotaUpdate={onArchivedQuotaUpdate}
          />
        ))}
        {hasUploadedVideo && !readOnly && (
          <div className="mt-3 flex flex-wrap items-center justify-between gap-2 rounded-xl border border-indigo-100 bg-indigo-50/70 px-4 py-2.5">
            <span className="text-xs text-slate-600">
              Thắc mắc về đoạn đang xem? Hỏi AI Tutor kèm mốc thời gian video.
            </span>
            <Button
              type="button"
              size="sm"
              variant="secondary"
              onClick={openAiAtCurrentTimestamp}
            >
              <Bot size={15} /> Hỏi AI đoạn này (±90s)
            </Button>
          </div>
        )}
        {lesson.contents.length === 0 && <p className="mt-8 text-slate-400">Bài học này chưa có nội dung.</p>}
      </div>

      {aiDrawerOpen && !readOnly && (
        <aside
          aria-label="Bảng AI Tutor theo mốc video"
          className="fixed inset-y-0 right-0 z-40 flex w-full max-w-2xl flex-col border-l border-slate-200 bg-white shadow-2xl"
        >
          <div className="flex items-center justify-between border-b border-slate-200 px-4 py-3">
            <div className="flex items-center gap-2 text-sm font-semibold text-slate-900">
              <Bot size={16} className="text-indigo-600" />
              <span>AI Tutor · {lesson.title}</span>
            </div>
            <button
              type="button"
              onClick={() => setAiDrawerOpen(false)}
              aria-label="Đóng AI Tutor"
              className="rounded-md p-1.5 text-slate-500 hover:bg-slate-100 hover:text-slate-900"
            >
              <X size={18} />
            </button>
          </div>
          <div className="flex-1 overflow-y-auto p-4">
            <AiTutorPanel
              courseId={courseId}
              timestampContext={aiTimestampContext}
              onClearTimestampContext={() => setAiTimestampContext(null)}
              onOpenCitation={(citation) => {
                if (citation.lesson_id === lesson.id) {
                  if (citation.start_seconds != null) {
                    handleSeekTimestamp(citation.start_seconds)
                  }
                } else if (onNavigateLessonTimestamp) {
                  onNavigateLessonTimestamp(citation.lesson_id, citation.start_seconds)
                } else {
                  onGo(citation.lesson_id)
                }
              }}
            />
          </div>
        </aside>
      )}

      {(lessonQuizzes.length > 0 || lessonAssignments.length > 0) && (
        <section className="mt-12">
          <h2 className="mb-3 text-xl font-semibold text-slate-900">Kiểm tra kiến thức</h2>
          <div className="space-y-3">
            {lessonQuizzes.map((q) => <QuizRow key={q.id} courseId={courseId} quiz={q} archived={archived} readOnly={readOnly}
              onOpenCitation={onOpenCitation ?? ((citation) => onGo(citation.lesson_id))} />)}
            {lessonAssignments.map((a) => <AssignmentRow key={a.id} courseId={courseId} assignment={a as never} readOnly={readOnly} />)}

          </div>
        </section>
      )}

      <NotesPanel lessonId={lesson.id} readOnly={readOnly} />

      <section className="mt-12 border-t border-slate-200 pt-6">
        <h2 className="mb-2 text-base font-semibold text-slate-800">Hỏi đáp về bài học này</h2>
        <CourseQaTab
          courseId={courseId}
          lessonId={lesson.id}
          compact
          readOnly={readOnly}
          getVideoTimestamp={hasUploadedVideo ? getVideoTimestamp : undefined}
          onSeekTimestamp={hasUploadedVideo ? handleSeekTimestamp : undefined}
        />
      </section>


      {!readOnly && !completed && lesson.completionRequirement && (
        <Requirements
          lesson={lesson}
          elapsed={elapsed}
          livePercent={livePercent}
          docReadAt={effectiveDocReadAt}
          quizDone={requiredQuizzes.length === 0 || requiredQuizzes.every((q) => q.passed === true || (q.passed == null && q.attemptsUsed > 0))}
          assignmentDone={lessonAssignments.length === 0 || lessonAssignments.every((a) => a.submissionCount > 0)}
        />
      )}
      {finished && (
        <div className="mt-10 flex items-center gap-3 rounded-2xl border border-emerald-200 bg-emerald-50 p-4 text-emerald-950">
          <PartyPopper size={20} />
          <div className="text-sm"><div className="font-semibold">Bạn đã học xong bài cuối cùng!</div>Hãy làm các bài kiểm tra / bài tập còn lại. Khi đủ điều kiện, vào mục <Link to={`?view=completion`} className="font-medium underline">Hoàn thành khóa học</Link> để nhận chứng chỉ.</div>
        </div>
      )}
      {error && <p role="alert" className="mt-6 rounded-xl bg-rose-50 p-3 text-sm text-rose-800">{error}</p>}

      <div className="mt-10 flex flex-col gap-3 border-t border-slate-200 pt-6 sm:flex-row sm:items-stretch sm:justify-between">
        {prev ? (
          <button onClick={() => onGo(prev.id)} className="flex flex-1 items-center gap-3 surface surface-hover p-4 text-left">
            <ArrowLeft size={18} className="text-slate-400" />
            <div><div className="text-xs text-slate-400">Bài trước</div><div className="text-sm font-medium text-slate-800">{prev.title}</div></div>
          </button>
        ) : <div className="flex-1" />}
        <div className="flex flex-1 flex-col gap-2">
          {!completed && !readOnly && (
            <Button disabled={progress.isPending} onClick={() => progress.mutate('COMPLETED')} className="h-full min-h-14">
              <CheckCircle2 size={16} /> {next ? 'Hoàn thành & bài tiếp theo' : 'Hoàn thành bài học'}
            </Button>
          )}
          {(completed || readOnly) && next && (
            <button onClick={() => onGo(next.id)} className="flex flex-1 items-center justify-end gap-3 surface surface-hover p-4 text-right">
              <div><div className="text-xs text-slate-400">Bài tiếp theo</div><div className="text-sm font-medium text-slate-800">{next.title}</div></div>
              <ArrowRight size={18} className="text-slate-400" />
            </button>
          )}
        </div>
      </div>
    </article>
  )
}

function Requirements({ lesson, elapsed, livePercent, docReadAt, quizDone, assignmentDone }: {
  lesson: FlatLesson; elapsed: number; livePercent: number; docReadAt: string | null; quizDone: boolean; assignmentDone: boolean
}) {
  const r = lesson.completionRequirement!
  // Server measures time since the lesson was first opened; local counter is a conservative estimate of that.
  const seconds = Math.max(lesson.timeSpentSeconds, elapsed)
  const items: { ok: boolean; text: string }[] = []
  if (r.minimumTimeSeconds > 0) items.push({ ok: seconds >= r.minimumTimeSeconds, text: `Dành ít nhất ${r.minimumTimeSeconds} giây cho bài học (${Math.min(seconds, r.minimumTimeSeconds)}/${r.minimumTimeSeconds}s)` })
  if (r.minVideoPercentage && !lesson.fastTracked) { const w = Math.max(lesson.watchedPercent, livePercent); items.push({ ok: w >= r.minVideoPercentage, text: `Xem ít nhất ${r.minVideoPercentage}% video (hiện ${w}%)` }) }
  if (r.requireDocRead) items.push({ ok: Boolean(docReadAt), text: 'Xác nhận đã đọc tài liệu bài học' })
  if (r.requireQuiz) items.push({ ok: quizDone, text: 'Làm quiz của bài học' })
  if (r.requireAssignment) items.push({ ok: assignmentDone, text: 'Nộp bài tập của bài học' })
  if (items.length === 0) return null
  return (
      <div className="mt-10 rounded-2xl border border-indigo-100 bg-[#f4f3ff] p-4">
      <div className="mb-2 text-sm font-semibold text-slate-800">Điều kiện để hoàn thành bài học</div>
      <ul className="space-y-1 text-sm">
        {items.map((it) => (
          <li key={it.text} className={`flex items-center gap-2 ${it.ok ? 'text-green-700' : 'text-slate-600'}`}>
            {it.ok ? <CheckCircle2 size={15} /> : <Circle size={15} className="text-slate-300" />} {it.text}
          </li>
        ))}
      </ul>
    </div>
  )
}
