import { useCallback, useEffect, useId, useMemo, useRef, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  CheckCircle2,
  ClipboardCheck,
  Clock,
  Cloud,
  CloudOff,
  Lightbulb,
  Loader2,
  RefreshCw,
  XCircle,
} from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import { examDraftStore } from '../../../lib/examDraftStore'
import { useFocusTrap } from '../../../lib/useFocusTrap'
import type {
  AttemptResultResponse,
  AttemptStatusResponse,
  DraftAnswerPayload,
  QuestionForAttempt,
  QuizType,
  StartAttemptResponse,
} from '../../../types/api'
import { Badge } from '../../../components/Badge'
import { MistakeExplanationCard } from '../../../components/MistakeExplanationCard'
import { Button } from '../../../components/ui/Button'
import { Input } from '../../../components/ui/Input'
import type { Citation } from './AiTutorPanel'

type Answers = Record<string, { selectedOptionIds?: string[]; textAnswer?: string }>
type MistakeReview = {
  available: boolean
  explanation: string
  open_question: string | null
  citations: Citation[]
  cache_hit: boolean
}
type SyncIndicatorState = 'synced' | 'pending' | 'offline'

const fmt = (s: number) => `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`

function toUiAnswers(draftMap: Record<string, DraftAnswerPayload>): Answers {
  const out: Answers = {}
  for (const [qid, d] of Object.entries(draftMap)) {
    const selectedOptionIds =
      d.selectedOptionIds && d.selectedOptionIds.length > 0
        ? d.selectedOptionIds
        : d.selectedOptionId
          ? [d.selectedOptionId]
          : undefined
    const textAnswer = d.textAnswer ?? d.keywordAnswer ?? undefined
    out[qid] = {
      ...(selectedOptionIds ? { selectedOptionIds } : {}),
      ...(textAnswer !== undefined && textAnswer !== null ? { textAnswer } : {}),
    }
  }
  return out
}

function fromServerDrafts(serverDrafts?: DraftAnswerPayload[]): Answers {
  if (!serverDrafts || serverDrafts.length === 0) return {}
  const map: Record<string, DraftAnswerPayload> = {}
  for (const d of serverDrafts) map[d.questionId] = d
  return toUiAnswers(map)
}

function isFormInputTarget(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false
  const tag = target.tagName
  return tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || target.isContentEditable
}

function getMassExamJitterMs(attemptId: string): number {
  let hash = 0
  for (let i = 0; i < attemptId.length; i += 1) {
    hash = (hash * 31 + attemptId.charCodeAt(i)) >>> 0
  }
  const deterministicPart = hash % 5000
  const randomPart = Math.floor(Math.random() * 5000)
  return deterministicPart + randomPart
}

export function QuizTakingModal({
  quizId,
  courseId,
  start,
  quizType: quizTypeProp,
  archived,
  onOpenCitation,
  onResult,
  onClose,
}: {
  quizId: string
  courseId: string
  start: StartAttemptResponse
  quizType?: QuizType
  archived?: boolean
  onOpenCitation?: (citation: Citation) => void
  onResult?: (result: AttemptResultResponse) => void

  onClose: () => void
}) {
  const queryClient = useQueryClient()
  const headingId = useId()
  const dialogRef = useRef<HTMLDivElement>(null)

  const effectiveQuizType = quizTypeProp ?? start.quizType

  const [answers, setAnswers] = useState<Answers>(() => fromServerDrafts(start.draftAnswers))
  const [result, setResult] = useState<AttemptResultResponse | null>(null)
  const [queued, setQueued] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [reviews, setReviews] = useState<Record<string, MistakeReview>>({})
  const [reviewErrors, setReviewErrors] = useState<Record<string, string>>({})
  const [reviewLoading, setReviewLoading] = useState<string | null>(null)
  const [confirming, setConfirming] = useState(false)
  const [current, setCurrent] = useState(0)
  const [jitterPending, setJitterPending] = useState(false)

  const [isOnline, setIsOnline] = useState(() => (typeof navigator !== 'undefined' ? navigator.onLine : true))
  const [hasDirty, setHasDirty] = useState(false)
  const [syncError, setSyncError] = useState(false)

  const isOnlineRef = useRef(isOnline)
  isOnlineRef.current = isOnline
  const resultRef = useRef(result)
  resultRef.current = result
  const queuedRef = useRef(queued)
  queuedRef.current = queued

  const debounceTimerRef = useRef<number | null>(null)
  const jitterTimerRef = useRef<number | null>(null)
  const userNavigatedRef = useRef(false)
  const editedQuestionsRef = useRef(new Set<string>())

  const clearJitterTimer = useCallback(() => {
    if (jitterTimerRef.current !== null) {
      window.clearTimeout(jitterTimerRef.current)
      jitterTimerRef.current = null
    }
    setJitterPending(false)
  }, [])

  const clearDebounceTimer = useCallback(() => {
    if (debounceTimerRef.current !== null) {
      window.clearTimeout(debounceTimerRef.current)
      debounceTimerRef.current = null
    }
  }, [])

  const requestExit = useCallback(() => {
    if (resultRef.current || queuedRef.current) {
      onClose()
      return
    }
    if (
      window.confirm(
        'Bài làm được lưu tạm trên trình duyệt này. Đồng hồ vẫn chạy và bài sẽ tự nộp khi hết giờ. Thoát bây giờ?',
      )
    ) {
      onClose()
    }
  }, [onClose])

  useFocusTrap({
    open: true,
    containerRef: dialogRef,
    onEscape: requestExit,
  })

  // Hydrate merged answers from start.draftAnswers + examDraftStore
  useEffect(() => {
    let active = true
    void examDraftStore.hydrateAttempt(start.attemptId, start.draftAnswers).then((hydrated) => {
      if (!active) return
      if (Object.keys(hydrated.answers).length > 0) {
        const hydratedUi = toUiAnswers(hydrated.answers)
        setAnswers((prev) => {
          const merged = { ...hydratedUi }
          for (const qid of editedQuestionsRef.current) {
            if (prev[qid]) merged[qid] = prev[qid]
          }
          return merged
        })
      }
      if (!userNavigatedRef.current) {
        setCurrent(Math.min(hydrated.currentIndex, Math.max(0, start.questions.length - 1)))
      }
      setHasDirty((prevDirty) => prevDirty || hydrated.dirtyQuestionIds.size > 0)
    })
    return () => {
      active = false
    }
  }, [start.attemptId, start.draftAnswers, start.questions.length])

  const flushDeltas = useCallback(async () => {
    if (resultRef.current || queuedRef.current) return
    if (!isOnlineRef.current) {
      setSyncError(true)
      return
    }
    try {
      const res = await examDraftStore.flushDraft(start.attemptId)
      setHasDirty(res.remainingDirty > 0)
      setSyncError(false)
    } catch {
      setSyncError(true)
    }
  }, [start.attemptId])

  // Track online/offline & flush immediately on reconnect; also flush every 20s
  useEffect(() => {
    const handleOnline = () => {
      setIsOnline(true)
      isOnlineRef.current = true
      setSyncError(false)
      void flushDeltas()
    }
    const handleOffline = () => {
      setIsOnline(false)
      isOnlineRef.current = false
    }

    window.addEventListener('online', handleOnline)
    window.addEventListener('offline', handleOffline)

    const intervalId = window.setInterval(() => {
      if (examDraftStore.getDirtyQuestionIds(start.attemptId).size > 0) {
        void flushDeltas()
      }
    }, 20_000)

    return () => {
      window.removeEventListener('online', handleOnline)
      window.removeEventListener('offline', handleOffline)
      window.clearInterval(intervalId)
      clearDebounceTimer()
      clearJitterTimer()
    }
  }, [start.attemptId, flushDeltas, clearDebounceTimer, clearJitterTimer])

  const clockOffsetMs = useMemo(() => {
    if (!start.serverTime) return 0
    const parsed = new Date(start.serverTime).getTime()
    return Number.isNaN(parsed) ? 0 : parsed - Date.now()
  }, [start.serverTime])

  const deadlineMs = useMemo(() => {
    if (start.endsAt) {
      const parsed = new Date(start.endsAt).getTime()
      if (!Number.isNaN(parsed)) return parsed
    }
    if (start.remainingSeconds != null && start.remainingSeconds > 0) {
      return Date.now() + clockOffsetMs + start.remainingSeconds * 1000
    }
    return start.timeLimitSeconds ? new Date(start.startedAt).getTime() + start.timeLimitSeconds * 1000 : null
  }, [start.endsAt, start.remainingSeconds, start.startedAt, start.timeLimitSeconds, clockOffsetMs])

  const [remaining, setRemaining] = useState<number | null>(() =>
    deadlineMs ? Math.max(0, Math.round((deadlineMs - (Date.now() + clockOffsetMs)) / 1000)) : null,
  )

  const invalidateStudentQueries = useCallback(() => {
    queryClient.invalidateQueries({ queryKey: ['student', 'quizzes', courseId] })
    queryClient.invalidateQueries({ queryKey: ['student', 'quiz-attempts', quizId] })
    queryClient.invalidateQueries({ queryKey: ['student', 'completion', courseId] })
  }, [queryClient, courseId, quizId])

  const submitMutation = useMutation({
    mutationFn: () => {
      clearJitterTimer()
      clearDebounceTimer()
      return apiClient.post<AttemptResultResponse>(`/api/attempts/${start.attemptId}/submit`, {
        answers: start.questions.map((q) => ({
          questionId: q.questionId,
          selectedOptionIds: answers[q.questionId]?.selectedOptionIds ?? [],
          textAnswer: answers[q.questionId]?.textAnswer ?? null,
        })),
      })
    },
    onSuccess: (res) => {
      void examDraftStore.clearDraft(start.attemptId)
      setHasDirty(false)
      setConfirming(false)
      if (res.status === 202 || res.data.queued || res.data.status === 'QUEUED') {
        setQueued(true)
        return
      }
      setResult(res.data)
      onResult?.(res.data)
      invalidateStudentQueries()
    },
    onError: (err) => {
      setError(getApiErrorMessage(err))
      setConfirming(false)
    },
  })

  // Poll GET /api/attempts/${attemptId}/status while queued (202 QUEUED)
  const statusPollQuery = useQuery({
    queryKey: ['student', 'attempt-status', start.attemptId],
    enabled: queued && result === null,
    refetchInterval: 2000,
    queryFn: () =>
      apiClient.get<AttemptStatusResponse>(`/api/attempts/${start.attemptId}/status`).then((r) => r.data),
  })

  useEffect(() => {
    const data = statusPollQuery.data
    if (!queued || !data) return
    if (data.status === 'GRADED' || data.status === 'AUTO_FINALIZED') {
      const finalResult: AttemptResultResponse = data.result ?? {
        attemptId: start.attemptId,
        attemptNumber: start.attemptNumber,
        status: data.status,
        submittedAt: new Date().toISOString(),
        score: null,
        questionResults: [],
        pendingManual: 0,
      }
      setQueued(false)
      setResult(finalResult)
      onResult?.(finalResult)
      invalidateStudentQueries()
    }
  }, [queued, statusPollQuery.data, start.attemptId, start.attemptNumber, onResult, invalidateStudentQueries])

  // Countdown; auto-submits when time limit is reached (with 0-10s jitter for MASS_EXAM)
  const submitRef = useRef(() => {
    if (!submitMutation.isPending) submitMutation.mutate()
  })
  submitRef.current = () => {
    if (!submitMutation.isPending) submitMutation.mutate()
  }

  useEffect(() => {
    if (!deadlineMs || result || queued) return
    const tick = () => {
      const left = Math.max(0, Math.round((deadlineMs - (Date.now() + clockOffsetMs)) / 1000))
      setRemaining(left)
      if (left === 0) {
        window.clearInterval(t)
        if (effectiveQuizType === 'MASS_EXAM') {
          if (jitterTimerRef.current === null) {
            const jitterMs = getMassExamJitterMs(start.attemptId)
            setJitterPending(true)
            jitterTimerRef.current = window.setTimeout(() => {
              jitterTimerRef.current = null
              setJitterPending(false)
              submitRef.current()
            }, jitterMs)
          }
        } else {
          submitRef.current()
        }
      }
    }
    const t = window.setInterval(tick, 1000)
    return () => {
      window.clearInterval(t)
      clearJitterTimer()
    }
  }, [deadlineMs, clockOffsetMs, result, queued, effectiveQuizType, start.attemptId, clearJitterTimer])

  const answered = (qid: string) => {
    const a = answers[qid]
    return !!a && ((a.selectedOptionIds?.length ?? 0) > 0 || !!a.textAnswer?.trim())
  }
  const answeredCount = start.questions.filter((q) => answered(q.questionId)).length

  const scheduleDebouncedSync = useCallback(() => {
    clearDebounceTimer()
    debounceTimerRef.current = window.setTimeout(() => {
      debounceTimerRef.current = null
      void flushDeltas()
    }, 5_000)
  }, [clearDebounceTimer, flushDeltas])

  const recordEdit = useCallback(
    (
      question: QuestionForAttempt,
      nextValue: { selectedOptionIds?: string[]; textAnswer?: string },
    ) => {
      editedQuestionsRef.current.add(question.questionId)
      setAnswers((prev) => ({ ...prev, [question.questionId]: nextValue }))
      setHasDirty(true)
      const isSingle = question.questionType === 'SINGLE_CHOICE' || question.questionType === 'TRUE_FALSE'
      const isKeyword = question.questionType === 'KEYWORD_FILL'
      void examDraftStore.recordAnswer(start.attemptId, question.questionId, {
        selectedOptionId: isSingle ? (nextValue.selectedOptionIds?.[0] ?? null) : null,
        selectedOptionIds: nextValue.selectedOptionIds ?? null,
        textAnswer: nextValue.textAnswer ?? null,
        keywordAnswer: isKeyword ? (nextValue.textAnswer ?? null) : null,
        currentIndex: current,
      })
      scheduleDebouncedSync()
    },
    [start.attemptId, current, scheduleDebouncedSync],
  )

  const setSingleOption = useCallback(
    (question: QuestionForAttempt, optionId: string) => {
      recordEdit(question, { selectedOptionIds: [optionId] })
    },
    [recordEdit],
  )

  const toggleMultiOption = useCallback(
    (question: QuestionForAttempt, optionId: string) => {
      const cur = new Set(answers[question.questionId]?.selectedOptionIds ?? [])
      if (cur.has(optionId)) cur.delete(optionId)
      else cur.add(optionId)
      recordEdit(question, { selectedOptionIds: Array.from(cur) })
    },
    [answers, recordEdit],
  )

  const stepQuestion = useCallback(
    (nextIndex: number) => {
      userNavigatedRef.current = true
      const clamped = Math.max(0, Math.min(start.questions.length - 1, nextIndex))
      setCurrent(clamped)
      void examDraftStore.setCurrentIndex(start.attemptId, clamped)
    },
    [start.attemptId, start.questions.length],
  )

  async function loadMistakeReview(questionId: string) {
    if (reviewLoading) return
    setReviewLoading(questionId)
    setReviewErrors((previous) => ({ ...previous, [questionId]: '' }))
    try {
      const response = await apiClient.post<MistakeReview>(
        `/api/courses/${courseId}/ai/attempts/${start.attemptId}/questions/${questionId}/review`,
      )
      setReviews((previous) => ({ ...previous, [questionId]: response.data }))
    } catch (cause) {
      setReviewErrors((previous) => ({ ...previous, [questionId]: getApiErrorMessage(cause) }))
    } finally {
      setReviewLoading(null)
    }
  }

  const q = start.questions[current]

  // WCAG keyboard shortcuts: ArrowLeft / ArrowRight step questions, 1-9 select/toggle option when not in form inputs
  useEffect(() => {
    if (result || confirming || queued) return
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.altKey || e.ctrlKey || e.metaKey) return
      if (isFormInputTarget(e.target)) return

      if (e.key === 'ArrowLeft') {
        e.preventDefault()
        stepQuestion(current - 1)
        return
      }
      if (e.key === 'ArrowRight') {
        e.preventDefault()
        stepQuestion(current + 1)
        return
      }
      if (e.key >= '1' && e.key <= '9' && q) {
        const optionIdx = Number(e.key) - 1
        const opt = q.options[optionIdx]
        if (!opt) return
        if (q.questionType === 'MULTIPLE_CHOICE') {
          e.preventDefault()
          toggleMultiOption(q, opt.id)
        } else if (q.questionType === 'SINGLE_CHOICE' || q.questionType === 'TRUE_FALSE') {
          e.preventDefault()
          setSingleOption(q, opt.id)
        }
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [result, confirming, queued, current, q, stepQuestion, setSingleOption, toggleMultiOption])

  const syncIndicator: SyncIndicatorState = !isOnline || syncError ? 'offline' : hasDirty ? 'pending' : 'synced'

  return (
    <div
      ref={dialogRef}
      tabIndex={-1}
      className="fixed inset-0 z-50 flex flex-col bg-canvas outline-none"
      role="dialog"
      aria-modal="true"
      aria-labelledby={headingId}
    >
      <div className="glass flex h-16 shrink-0 items-center justify-between border-x-0 border-t-0 px-5">
        <div className="flex items-center gap-2.5 font-extrabold tracking-tight text-slate-900">
          <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-brand-gradient text-white shadow-lg shadow-indigo-500/30">
            <ClipboardCheck size={18} />
          </span>
          <h2 id={headingId} className="text-base font-extrabold text-slate-900">
            Làm bài
          </h2>
          {effectiveQuizType && <Badge status={effectiveQuizType} />}
        </div>

        <div className="flex items-center gap-3">
          {!result && !queued && (
            <span
              data-testid="draft-sync-status"
              className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-xs font-medium ${
                syncIndicator === 'offline'
                  ? 'bg-amber-100 text-amber-800'
                  : syncIndicator === 'pending'
                    ? 'bg-sky-100 text-sky-700'
                    : 'bg-emerald-50 text-emerald-700'
              }`}
            >
              {syncIndicator === 'offline' ? (
                <>
                  <CloudOff size={13} /> Đang lưu offline
                </>
              ) : syncIndicator === 'pending' ? (
                <>
                  <RefreshCw size={13} /> Chờ đồng bộ
                </>
              ) : (
                <>
                  <Cloud size={13} /> Đã đồng bộ
                </>
              )}
            </span>
          )}
          <button
            type="button"
            onClick={requestExit}
            className="rounded-lg px-3 py-1.5 text-sm font-medium text-slate-600 transition hover:bg-slate-100"
            aria-label="Đóng"
          >
            {result || queued ? 'Đóng' : 'Thoát'}
          </button>
        </div>
      </div>

      <div className="flex-1 overflow-y-auto p-4 sm:p-8">
        <div className="surface mx-auto w-full max-w-3xl p-6 sm:p-8">
          {queued ? (
            <div className="py-8 text-center">
              <div className="mx-auto mb-4 flex h-12 w-12 items-center justify-center rounded-full bg-sky-50 text-sky-600">
                <Loader2 size={24} className="animate-spin" />
              </div>
              <div className="mb-2 flex justify-center">
                <Badge status="QUEUED" />
              </div>
              <h3 className="text-lg font-semibold text-slate-900">Bài làm đang xếp hàng chấm điểm</h3>
              <p className="mt-2 text-sm text-slate-500">
                Hệ thống đã tiếp nhận bài thi của bạn và đang tự động kiểm tra kết quả. Vui lòng giữ màn hình này hoặc kiểm tra lại trong lịch sử làm bài.
              </p>
              {statusPollQuery.isError && (
                <p className="mt-3 text-xs text-amber-700">Đang thử kết nối lại để cập nhật trạng thái chấm...</p>
              )}
              <div className="mt-6">
                <Button variant="secondary" onClick={onClose}>
                  Đóng
                </Button>
              </div>
            </div>
          ) : result ? (
            <div>
              <div className="mb-2 flex flex-wrap items-center gap-2">
                <p className="text-lg font-semibold text-slate-900">
                  {result.score !== null ? `Điểm của bạn: ${result.score}` : 'Đã nộp bài — chờ công bố điểm.'}
                </p>
                <Badge status={result.status} />
              </div>
              {result.questionResults.length > 0 && (
                <p className="mb-3 text-sm text-slate-500">
                  Đúng {result.questionResults.filter((r) => r.correct).length}/{result.questionResults.length} câu
                </p>
              )}
              {result.pendingManual > 0 && (
                <p className="mb-3 rounded-md bg-amber-50 p-3 text-sm text-amber-800">
                  Có {result.pendingManual} câu tự luận đang chờ giáo viên chấm — điểm hiện tại là điểm tạm tính, bạn sẽ nhận thông báo khi chấm xong.
                </p>
              )}
              {result.questionResults.length === 0 && result.score !== null && (
                <p className="mb-3 text-sm text-slate-500">Giáo viên không công khai đáp án chi tiết của bài này.</p>
              )}
              {result.socraticHints && result.socraticHints.length > 0 && (
                <div className="mb-4 rounded-xl border border-teal-200 bg-teal-50/80 p-4 text-sm text-teal-900">
                  <div className="mb-2 flex items-center gap-1.5 font-semibold">
                    <Lightbulb size={16} className="text-teal-600" />
                    Gợi ý ôn tập (Socratic)

                  </div>
                  <ul className="list-disc space-y-1 pl-5 text-xs text-teal-800">
                    {result.socraticHints.map((hint, idx) => (
                      <li key={idx}>{hint}</li>
                    ))}
                  </ul>
                </div>
              )}
              <ul className="mb-4 max-h-none space-y-2 overflow-y-auto text-sm">
                {result.questionResults.map((qr, idx) => {
                  const question = start.questions.find((x) => x.questionId === qr.questionId)
                  const selectedOptionId = answers[qr.questionId]?.selectedOptionIds?.[0]
                  return (
                    <li
                      key={qr.questionId}
                      className={`flex gap-2 rounded-md border p-3 ${
                        qr.correct === null
                          ? 'border-amber-200 bg-amber-50'
                          : qr.correct
                            ? 'border-green-200 bg-green-50'
                            : 'border-red-200 bg-red-50'
                      }`}
                    >
                      {qr.correct ? (
                        <CheckCircle2 size={16} className="mt-0.5 shrink-0 text-green-600" />
                      ) : (
                        <XCircle size={16} className="mt-0.5 shrink-0 text-red-600" />
                      )}
                      <div className="min-w-0 flex-1">
                        <div className="text-slate-800">
                          Câu {idx + 1}: {question?.questionText}
                        </div>
                        <div className="text-xs text-slate-500">
                          {qr.correct === null ? 'Chờ chấm' : qr.correct ? 'Đúng' : 'Chưa đúng'} ·{' '}
                          {qr.awardedScore ?? 0}/{question?.points} điểm
                        </div>
                        {qr.correct === false && selectedOptionId && (
                          <MistakeExplanationCard
                            courseId={courseId}
                            questionId={qr.questionId}
                            selectedOptionId={selectedOptionId}
                            attemptId={result.attemptId || start.attemptId}
                            archived={archived}
                          />
                        )}
                        {qr.correct === false && (
                          <div className="mt-2">
                            <button type="button" className="text-xs font-medium text-indigo-700 hover:underline"
                              disabled={reviewLoading === qr.questionId}
                              onClick={() => void loadMistakeReview(qr.questionId)}>
                              {reviewLoading === qr.questionId ? 'Đang chuẩn bị câu hỏi...' : 'Tạo câu hỏi mở để ôn lại'}
                            </button>
                            {reviewErrors[qr.questionId] && <p className="mt-1 text-xs text-red-600">{reviewErrors[qr.questionId]}</p>}
                            {reviews[qr.questionId] && <div className="mt-2 rounded-md border border-indigo-200 bg-white p-3 text-sm">
                              <p>{reviews[qr.questionId].explanation}</p>
                              {reviews[qr.questionId].open_question && <p className="mt-2"><strong>Câu hỏi mở:</strong> {reviews[qr.questionId].open_question}</p>}
                              {reviews[qr.questionId].citations.map((citation) => <button key={citation.chunk_id} type="button"
                                className="mt-2 block text-left text-xs text-indigo-700 hover:underline"
                                onClick={() => onOpenCitation?.(citation)}>{citation.source_title}{citation.page_number ? ` · trang ${citation.page_number}` : ''}</button>)}
                            </div>}
                          </div>
                        )}
                      </div>
                    </li>
                  )
                })}
              </ul>
              <Button onClick={onClose}>Đóng</Button>
            </div>
          ) : confirming ? (
            <div>
              <p className="mb-2 text-slate-800">
                Bạn đã trả lời {answeredCount}/{start.questions.length} câu.
              </p>
              {answeredCount < start.questions.length && (
                <p className="mb-2 text-sm text-amber-700">
                  Còn {start.questions.length - answeredCount} câu chưa trả lời sẽ bị tính là sai.
                </p>
              )}
              <p className="mb-4 text-sm text-slate-500">Sau khi nộp bạn không thể sửa bài làm này.</p>
              <div className="flex justify-end gap-2">
                <Button variant="secondary" onClick={() => setConfirming(false)}>
                  Quay lại làm bài
                </Button>
                <Button disabled={submitMutation.isPending} onClick={() => submitMutation.mutate()}>
                  {submitMutation.isPending ? 'Đang nộp...' : 'Nộp bài'}
                </Button>
              </div>
            </div>
          ) : (
            <div>
              {jitterPending && (
                <div className="mb-4 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs font-medium text-amber-800">
                  Hết giờ làm bài — hệ thống đang chuẩn bị tự động nộp bài...
                </div>
              )}
              <div className="mb-2 flex items-center justify-between text-sm">
                <span className="font-medium text-slate-600">
                  Đã trả lời {answeredCount}/{start.questions.length}
                </span>
                {remaining !== null && (
                  <span
                    className={`flex items-center gap-1 font-medium ${
                      remaining <= 60 ? 'text-red-600' : 'text-slate-700'
                    }`}
                  >
                    <Clock size={14} /> {fmt(remaining)}
                  </span>
                )}
              </div>
              <div className="mb-5 h-1.5 overflow-hidden rounded-full bg-slate-100">
                <div
                  className="h-full rounded-full bg-gradient-to-r from-indigo-500 to-teal-400 transition-all"
                  style={{ width: `${(answeredCount / Math.max(1, start.questions.length)) * 100}%` }}
                />
              </div>
              <div className="mb-5 flex flex-wrap gap-1.5">
                {start.questions.map((x, i) => (
                  <button
                    key={x.questionId}
                    type="button"
                    onClick={() => stepQuestion(i)}
                    className={`h-8 w-8 rounded-md border text-xs font-medium ${
                      i === current
                        ? 'border-transparent bg-brand-gradient text-white shadow-md shadow-indigo-500/25'
                        : answered(x.questionId)
                          ? 'border-emerald-300 bg-emerald-50 text-emerald-800'
                          : 'border-slate-300 bg-white text-slate-600 hover:border-indigo-300'
                    }`}
                  >
                    {i + 1}
                  </button>
                ))}
              </div>
              {q && (
                <div className="mb-4 min-h-40">
                  <p className="mb-4 text-lg font-semibold text-slate-900">
                    Câu {current + 1} ({q.points} điểm): {q.questionText}
                  </p>
                  {q.questionType === 'ESSAY' ? (
                    <>
                      <textarea
                        value={answers[q.questionId]?.textAnswer ?? ''}
                        onChange={(e) => recordEdit(q, { textAnswer: e.target.value })}
                        rows={7}
                        placeholder="Viết câu trả lời của bạn..."
                        className="w-full rounded-md border border-slate-300 px-3 py-2 text-sm"
                      />
                      <p className="mt-1 text-xs text-slate-400">
                        Câu tự luận do giáo viên chấm — điểm cuối cùng sẽ có sau khi chấm xong.
                      </p>
                    </>
                  ) : q.questionType === 'KEYWORD_FILL' ? (
                    <Input
                      value={answers[q.questionId]?.textAnswer ?? ''}
                      onChange={(e) => recordEdit(q, { textAnswer: e.target.value })}
                      placeholder="Nhập câu trả lời"
                    />
                  ) : (
                    <div className="space-y-2">
                      {q.questionType === 'MULTIPLE_CHOICE' && (
                        <p className="text-xs text-slate-400">Chọn tất cả đáp án đúng.</p>
                      )}
                      {q.options.map((opt, optIdx) => (
                        <label
                          key={opt.id}
                          className="flex cursor-pointer items-center gap-3 rounded-xl border border-slate-200 px-4 py-3 text-base text-slate-800 transition hover:border-indigo-300 hover:bg-indigo-50/50 has-[:checked]:border-indigo-500 has-[:checked]:bg-indigo-50 has-[:checked]:ring-2 has-[:checked]:ring-indigo-500/20"
                        >
                          <input
                            type={q.questionType === 'MULTIPLE_CHOICE' ? 'checkbox' : 'radio'}
                            name={q.questionId}
                            checked={(answers[q.questionId]?.selectedOptionIds ?? []).includes(opt.id)}
                            onChange={() =>
                              q.questionType === 'MULTIPLE_CHOICE'
                                ? toggleMultiOption(q, opt.id)
                                : setSingleOption(q, opt.id)
                            }
                          />
                          <span className="flex-1">{opt.optionText}</span>
                          {optIdx < 9 && (
                            <span className="rounded bg-slate-100 px-1.5 py-0.5 text-[10px] font-medium text-slate-400">
                              {optIdx + 1}
                            </span>
                          )}
                        </label>
                      ))}
                    </div>
                  )}
                </div>
              )}
              {error && <p className="mb-3 text-sm text-red-600">{error}</p>}
              <div className="flex items-center justify-between">
                <div className="flex gap-2">
                  <Button
                    variant="secondary"
                    size="sm"
                    disabled={current === 0}
                    onClick={() => stepQuestion(current - 1)}
                  >
                    Câu trước
                  </Button>
                  <Button
                    variant="secondary"
                    size="sm"
                    disabled={current >= start.questions.length - 1}
                    onClick={() => stepQuestion(current + 1)}
                  >
                    Câu sau
                  </Button>
                </div>
                <Button onClick={() => setConfirming(true)}>Nộp bài</Button>
              </div>
              <p className="mt-3 text-[11px] text-slate-400">
                Phím tắt: ← / → chuyển câu · 1–9 chọn đáp án · Esc thoát
              </p>
            </div>
          )}
        </div>
      </div>
    </div>
  )
}
