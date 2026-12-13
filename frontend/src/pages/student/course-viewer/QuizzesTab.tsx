import { useState } from 'react'
import { useMutation, useQuery } from '@tanstack/react-query'
import { CalendarClock, Clock, Lightbulb, PlayCircle } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import type {
  AttemptResultResponse,
  AttemptReviewResponse,
  AttemptStatusResponse,
  AttemptSummaryResponse,
  QuizType,
  StartAttemptResponse,
  StudentQuizResponse,
} from '../../../types/api'
import { Badge } from '../../../components/Badge'
import { Button } from '../../../components/ui/Button'
import { QuizTakingModal } from './QuizTakingModal'
import type { Citation } from './AiTutorPanel'
import { AppealModal } from '../../../components/AppealModal'
import { Modal } from '../../../components/ui/Modal'

const QUIZ_TYPE_META: Record<QuizType, { label: string; cls: string }> = {
  LEGACY: { label: 'Bài kiểm tra', cls: 'bg-slate-100 text-slate-700' },
  PRE_TEST: { label: 'Kiểm tra đầu vào', cls: 'bg-sky-100 text-sky-800' },
  POST_TEST: { label: 'Kiểm tra sau bài', cls: 'bg-indigo-100 text-indigo-800' },
  MINI_QUIZ: { label: 'Mini-quiz luyện tập', cls: 'bg-teal-100 text-teal-800' },
  MASS_EXAM: { label: 'Kỳ thi tập trung', cls: 'bg-purple-100 text-purple-800' },
}

function formatDateTime(iso?: string | null): string {
  if (!iso) return '—'
  const d = new Date(iso)
  return Number.isNaN(d.getTime()) ? iso : d.toLocaleString('vi-VN')
}

export function QuizRow({
  courseId,
  quiz,
  archived,
  readOnly,
  onOpenCitation,
}: {
  courseId: string
  quiz: StudentQuizResponse
  archived?: boolean
  readOnly?: boolean
  onOpenCitation?: (citation: Citation) => void
}) {
  const [active, setActive] = useState<StartAttemptResponse | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [showHistory, setShowHistory] = useState(false)
  const [appeal, setAppeal] = useState<AttemptSummaryResponse | null>(null)
  const [reviewId, setReviewId] = useState<string | null>(null)
  const [resultId, setResultId] = useState<string | null>(null)
  const [lastHints, setLastHints] = useState<string[]>([])
  const [mistakeReviews, setMistakeReviews] = useState<Record<string, {
    explanation: string; open_question: string | null; citations: Citation[]
  }>>({})
  const [mistakeError, setMistakeError] = useState<Record<string, string>>({})
  const [mistakeLoading, setMistakeLoading] = useState<string | null>(null)

  async function reviewMistake(questionId: string) {
    if (!reviewId || mistakeLoading) return
    const key = `${reviewId}:${questionId}`
    setMistakeLoading(key)
    setMistakeError((previous) => ({ ...previous, [key]: '' }))
    try {
      const response = await apiClient.post<{
        explanation: string; open_question: string | null; citations: Citation[]
      }>(`/api/courses/${courseId}/ai/attempts/${reviewId}/questions/${questionId}/review`, undefined, { _attempt: 3 } as never)
      setMistakeReviews((previous) => ({ ...previous, [key]: response.data }))
    } catch (cause) {
      setMistakeError((previous) => ({ ...previous, [key]: getApiErrorMessage(cause) }))
    } finally {
      setMistakeLoading(null)
    }
  }


  const resultQuery = useQuery({
    enabled: resultId !== null,
    queryKey: ['student', 'attempt-result', resultId],
    queryFn: () => apiClient.get<AttemptStatusResponse>(`/api/attempts/${resultId}/status`).then((r) => r.data),
  })

  const reviewQuery = useQuery({
    enabled: reviewId !== null,
    queryKey: ['student', 'attempt-review', reviewId],
    queryFn: () => apiClient.get<AttemptReviewResponse>(`/api/attempts/${reviewId}/review`).then((r) => r.data),
  })

  const historyQuery = useQuery({
    queryKey: ['student', 'quiz-attempts', quiz.id],
    queryFn: () => apiClient.get<AttemptSummaryResponse[]>(`/api/quizzes/${quiz.id}/attempts`).then((r) => r.data),
    enabled: showHistory,
  })

  const startMutation = useMutation({
    mutationFn: () => apiClient.post<StartAttemptResponse>(`/api/quizzes/${quiz.id}/attempts`),
    onSuccess: (res) => {
      setError(null)
      setActive(res.data)
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  const isMiniQuiz = quiz.quizType === 'MINI_QUIZ'
  const isMassExam = quiz.quizType === 'MASS_EXAM'
  const isPostTest = quiz.quizType === 'POST_TEST'
  const archivedBlocked = Boolean(archived && !isMiniQuiz)
  const readOnlyBlocked = Boolean(readOnly && !(archived && isMiniQuiz))
  const canStart = !archivedBlocked && !readOnlyBlocked && (quiz.canAttempt || quiz.hasInProgress)
  const typeMeta = quiz.quizType ? QUIZ_TYPE_META[quiz.quizType] : null
  const hasAttemptsLeft = quiz.maxAttempts == null || quiz.attemptsUsed < quiz.maxAttempts
  const activeCooldown = Boolean(quiz.cooldownUntil && new Date(quiz.cooldownUntil).getTime() > Date.now())
  const showRemediationBanner =
    isPostTest && hasAttemptsLeft && (quiz.remediationRequired || activeCooldown)

  return (
    <div className="rounded-lg border border-slate-200 bg-white p-4">
      <div className="flex items-center justify-between gap-4">
        <div>
          <div className="flex flex-wrap items-center gap-2">
            <h3 className="font-medium text-slate-900">{quiz.title}</h3>
            {typeMeta && (
              <span className={`inline-flex rounded-full px-2 py-0.5 text-[11px] font-semibold ${typeMeta.cls}`}>
                {typeMeta.label}
              </span>
            )}
            {isMiniQuiz && (
              <span className="inline-flex rounded-full bg-emerald-100 px-2 py-0.5 text-[11px] font-semibold text-emerald-800">
                Không giới hạn lượt
              </span>
            )}
          </div>
          {quiz.description && <p className="mt-0.5 text-sm text-slate-500">{quiz.description}</p>}
          <p className="mt-1 text-xs text-slate-400">
            {isMiniQuiz || quiz.maxAttempts === null
              ? `Đã làm ${quiz.attemptsUsed} lần · Không giới hạn lượt`
              : `Đã làm ${quiz.attemptsUsed}/${quiz.maxAttempts} lần`}
            {quiz.weightPercent != null ? ` · Trọng số: ${quiz.weightPercent}%` : ''}
            {quiz.bestScore !== null ? ` · Điểm cao nhất: ${quiz.bestScore}` : ''}
            {quiz.timeLimitSeconds ? ` · ${Math.round(quiz.timeLimitSeconds / 60)} phút` : ''}
          </p>
        </div>
        <div className="flex items-center gap-2">
          <button onClick={() => setShowHistory((v) => !v)} className="text-xs text-slate-500 hover:underline">
            Lịch sử
          </button>
          <Button size="sm" disabled={!canStart || startMutation.isPending} onClick={() => startMutation.mutate()}>
            {archivedBlocked
              ? 'Đã khóa (Lưu trữ)'
              : quiz.locked
                ? 'Đã khóa'
                : quiz.hasInProgress
                  ? 'Tiếp tục làm bài'
                  : quiz.canAttempt
                    ? 'Làm bài'
                    : 'Hết lượt'}
          </Button>
        </div>
      </div>

      {isMassExam && (quiz.startTime || quiz.endTime) && (
        <div className="mt-3 rounded-lg border border-purple-200 bg-purple-50/70 px-3 py-2 text-xs text-purple-900">
          <div className="flex flex-wrap items-center gap-x-4 gap-y-1 font-medium">
            <span className="inline-flex items-center gap-1">
              <CalendarClock size={14} className="text-purple-700" />
              Mở đề: {formatDateTime(quiz.startTime)}
            </span>
            {quiz.endTime && <span>Đóng đề: {formatDateTime(quiz.endTime)}</span>}
          </div>
          <p className="mt-1 text-[11px] text-purple-800">
            Lưu ý: Chỉ được phép vào phòng thi trong vòng ≤ 15 phút đầu kể từ giờ mở đề
            {quiz.lateEntryCutoff ? ` (hạn vào thi: ${formatDateTime(quiz.lateEntryCutoff)})` : ''}.
          </p>
        </div>
      )}

      {showRemediationBanner && (
        <div className="mt-3 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-900">
          <div className="flex flex-wrap items-center gap-x-4 gap-y-1 font-medium">
            {quiz.remediationVideoPercent != null && (
              <span className="inline-flex items-center gap-1">
                <PlayCircle size={14} className="text-amber-700" />
                Video ôn tập: {Math.round(quiz.remediationVideoPercent)}% / 100%
              </span>
            )}
            {quiz.cooldownUntil && (
              <span className="inline-flex items-center gap-1">
                <Clock size={14} className="text-amber-700" />
                Chờ 24h thi lại đến: {formatDateTime(quiz.cooldownUntil)}
              </span>
            )}
          </div>
          {quiz.remediationRequired && (
            <p className="mt-1 text-[11px] text-amber-800">
              Bài đạt dưới 70%: cần xem đủ 100% video bài học và đợi đủ 24 giờ trước khi thi lại.
            </p>
          )}
        </div>
      )}

      {isMiniQuiz && lastHints.length > 0 && (
        <div className="mt-3 rounded-lg border border-teal-200 bg-teal-50/80 px-3 py-2 text-xs text-teal-900">
          <div className="mb-1 flex items-center gap-1.5 font-semibold">
            <Lightbulb size={14} className="text-teal-600" />
            Gợi ý ôn tập (Socratic)
          </div>
          <ul className="list-disc space-y-0.5 pl-4 text-teal-800">
            {lastHints.map((hint, idx) => (
              <li key={idx}>{hint}</li>
            ))}
          </ul>
        </div>
      )}

      {error && <p className="mt-2 text-sm text-red-600">{error}</p>}
      {showHistory && (
        <ul className="mt-3 space-y-1 border-t border-slate-100 pt-2 text-xs text-slate-500">
          {historyQuery.data?.map((a) => (
            <li key={a.attemptId} className="flex flex-wrap items-center gap-1.5">
              <span>Lần {a.attemptNumber}:</span>
              <Badge status={a.status} />
              {a.score !== null && <span>— {a.score} điểm</span>}
              {a.pendingManual && <span className="text-amber-600">(chờ chấm tự luận)</span>}
              {a.status === 'IN_PROGRESS' && !archivedBlocked && !readOnlyBlocked && (
                <button
                  type="button"
                  className="ml-1 font-medium text-indigo-700 hover:underline"
                  disabled={startMutation.isPending}
                  onClick={() => startMutation.mutate()}
                >
                  Tiếp tục làm bài
                </button>
              )}
              {a.status !== 'IN_PROGRESS' && a.score !== null && !a.pendingManual && (

                <>
                  <button type="button" className="ml-1 text-indigo-700 hover:underline" onClick={() => setResultId(a.attemptId)}>
                    Xem lại bài làm
                  </button>
                  <button type="button" className="ml-1 text-blue-600 hover:underline" onClick={() => setReviewId(a.attemptId)}>
                    Nhận xét
                  </button>
                  <button type="button" className="ml-1 text-blue-600 hover:underline" onClick={() => setAppeal(a)}>
                    Phúc khảo
                  </button>
                </>
              )}
            </li>
          ))}
          {historyQuery.data?.length === 0 && <li>Chưa có lần làm nào.</li>}
        </ul>
      )}
      {appeal && (
        <AppealModal
          targetType="QUIZ_ATTEMPT"
          targetId={appeal.attemptId}
          title={`${quiz.title} (lần ${appeal.attemptNumber})`}
          onClose={() => setAppeal(null)}
        />
      )}
      <Modal title={`Kết quả bài làm — ${quiz.title}`} open={resultId !== null} onClose={() => setResultId(null)}>
        {resultQuery.isLoading && <p className="text-sm text-slate-500">Đang tải chi tiết bài làm...</p>}
        {resultQuery.isError && <p className="text-sm text-rose-700">{getApiErrorMessage(resultQuery.error)}</p>}
        {resultQuery.data?.result && (
          <div className="max-h-[60vh] space-y-3 overflow-y-auto text-sm">
            <div className="flex flex-wrap items-center justify-between rounded-lg bg-slate-50 px-3 py-2">
              <span>Lần {resultQuery.data.result.attemptNumber}</span>
              <strong className="text-indigo-800">Điểm: {resultQuery.data.result.score ?? '—'}</strong>
            </div>
            {resultQuery.data.result.questionResults.length > 0 ? (
              <ul className="divide-y divide-slate-100 rounded-lg border border-slate-200">
                {resultQuery.data.result.questionResults.map((qr, idx) => (
                  <li key={qr.questionId} className="flex items-center justify-between px-3 py-2">
                    <span className="text-slate-700">Câu {idx + 1}</span>
                    <span className={qr.correct === true ? 'font-medium text-emerald-700' : qr.correct === false ? 'font-medium text-rose-600' : 'text-amber-700'}>
                      {qr.correct === null ? 'Chờ chấm' : qr.correct ? 'Đúng' : 'Chưa đúng'}
                      {qr.awardedScore !== null ? ` (${qr.awardedScore} điểm)` : ''}
                    </span>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="text-xs text-slate-500">Chi tiết từng câu chưa được công bố cho lượt làm này.</p>
            )}
          </div>
        )}
      </Modal>
      <Modal title="Nhận xét & Ôn tập" open={reviewId !== null} onClose={() => setReviewId(null)}>
        {reviewQuery.isLoading && <p className="text-slate-400">Đang tải...</p>}
        {!reviewQuery.isLoading && (reviewQuery.data?.essays.length ?? 0) === 0 && (reviewQuery.data?.mistakes.length ?? 0) === 0 && (
          <p className="text-sm text-slate-500">Lượt làm này không có câu tự luận hoặc câu sai để ôn tập.</p>
        )}

        <div className="max-h-[60vh] space-y-3 overflow-y-auto">
          {reviewQuery.data?.mistakes.map((mistake) => (
            <div key={mistake.questionId} className="rounded-md border border-rose-200 p-3 text-sm">
              <div className="font-medium text-slate-900">{mistake.questionText}</div>
              <button className="mt-2 font-medium text-indigo-700 hover:underline" type="button"
                disabled={mistakeLoading === `${reviewId}:${mistake.questionId}`}
                onClick={() => void reviewMistake(mistake.questionId)}>
                {mistakeLoading === `${reviewId}:${mistake.questionId}` ? 'Đang chuẩn bị gợi ý...' : 'Ôn lại câu này'}
              </button>
              {mistakeError[`${reviewId}:${mistake.questionId}`] && <p className="mt-1 text-red-600">{mistakeError[`${reviewId}:${mistake.questionId}`]}</p>}
              {mistakeReviews[`${reviewId}:${mistake.questionId}`] && (
                <div className="mt-2 rounded bg-indigo-50 p-3 text-slate-700">
                  <p>{mistakeReviews[`${reviewId}:${mistake.questionId}`].explanation}</p>
                  {mistakeReviews[`${reviewId}:${mistake.questionId}`].open_question &&
                    <p className="mt-2"><strong>Câu hỏi để tự ôn:</strong> {mistakeReviews[`${reviewId}:${mistake.questionId}`].open_question}</p>}
                  {mistakeReviews[`${reviewId}:${mistake.questionId}`].citations.length > 0 &&
                    <div className="mt-2 space-y-1 text-xs">
                      {mistakeReviews[`${reviewId}:${mistake.questionId}`].citations.map((citation) => (
                        <button key={citation.chunk_id} type="button"
                          className="block text-left font-medium text-indigo-700 hover:underline"
                          onClick={() => onOpenCitation?.(citation)}>
                          Mở nguồn: {citation.source_title}{citation.page_number ? ` · trang ${citation.page_number}` : citation.heading ? ` · ${citation.heading}` : ''}
                        </button>
                      ))}
                    </div>}
                </div>
              )}
            </div>
          ))}
          {reviewQuery.data?.essays.map((e, i) => (
            <div key={i} className="rounded-md border border-slate-200 p-3 text-sm">
              <div className="font-medium text-slate-900">{e.questionText}</div>
              <div className="mt-1 whitespace-pre-wrap rounded bg-slate-50 p-2 text-slate-600">
                {e.textAnswer || '(bỏ trống)'}
              </div>
              <div className="mt-2 text-slate-700">
                {e.graded ? (
                  <>
                    Điểm: <strong>{e.awardedScore}/{e.maxPoints}</strong>
                  </>
                ) : (
                  <span className="text-amber-600">Đang chờ giáo viên chấm</span>
                )}
              </div>
              {e.feedback && (
                <div className="mt-1 text-slate-700">
                  <span className="font-medium">Nhận xét của giáo viên:</span> {e.feedback}
                </div>
              )}
            </div>
          ))}
        </div>
      </Modal>
      {active && (
        <QuizTakingModal
          quizId={quiz.id}
          courseId={courseId}
          start={active}
          quizType={quiz.quizType}
          archived={archived}
          onOpenCitation={onOpenCitation}
          onResult={(res: AttemptResultResponse) => {
            if (res.socraticHints && res.socraticHints.length > 0) {
              setLastHints(res.socraticHints)
            } else {
              setLastHints([])
            }
          }}
          onClose={() => setActive(null)}
        />
      )}

    </div>
  )
}

export function QuizzesTab({
  courseId,
  archived,
  readOnly,
  onOpenCitation,
}: {
  courseId: string
  archived?: boolean
  readOnly?: boolean
  onOpenCitation?: (citation: Citation) => void

}) {
  const quizzesQuery = useQuery({
    queryKey: ['student', 'quizzes', courseId],
    queryFn: () => apiClient.get<StudentQuizResponse[]>(`/api/quizzes?courseId=${courseId}`).then((r) => r.data),
  })

  return (
    <div className="space-y-3">
      {archived && (
        <div className="rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-900">
          Chế độ lưu trữ tĩnh: Bạn có thể làm các bài <strong>Mini-quiz</strong>; các bài thi chính thức đã tạm khóa.
        </div>
      )}
      {!archived && readOnly && (
        <div className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-2 text-xs text-slate-600">
          Khóa học hiện ở chế độ chỉ đọc.
        </div>
      )}
      {quizzesQuery.isLoading && <p className="text-slate-400">Đang tải...</p>}
      {quizzesQuery.data?.length === 0 && <p className="text-slate-400">Chưa có quiz nào trong khóa học này.</p>}
      {quizzesQuery.data?.map((quiz) => (
        <QuizRow key={quiz.id} courseId={courseId} quiz={quiz} archived={archived} readOnly={readOnly} onOpenCitation={onOpenCitation} />
      ))}

    </div>
  )
}
