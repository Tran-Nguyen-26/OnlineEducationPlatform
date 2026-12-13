import { useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { Award, CheckCircle2, Circle, MessageSquareHeart, Star } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import type {
  CourseCompletionResponse,
  CourseSurveyMeResponse,
  CourseSurveySubmitResponse,
} from '../../../types/api'
import { Button } from '../../../components/ui/Button'

function npsGroupMeta(score: number): { label: string; badgeClass: string; activeClass: string } {
  if (score <= 6) {
    return {
      label: 'Detractor (0–6)',
      badgeClass: 'bg-rose-100 text-rose-700',
      activeClass: 'border-rose-600 bg-rose-600 text-white',
    }
  }
  if (score <= 8) {
    return {
      label: 'Passive (7–8)',
      badgeClass: 'bg-amber-100 text-amber-800',
      activeClass: 'border-amber-500 bg-amber-500 text-white',
    }
  }
  return {
    label: 'Promoter (9–10)',
    badgeClass: 'bg-emerald-100 text-emerald-700',
    activeClass: 'border-emerald-600 bg-emerald-600 text-white',
  }
}

/** Course-level completion checklist + CSAT/NPS survey; when everything is satisfied the student submits feedback to finish the course and receive the Open Badge certificate. */
export function CompletionPanel({ courseId }: { courseId: string }) {
  const queryClient = useQueryClient()
  const [csatScore, setCsatScore] = useState<number | null>(null)
  const [npsScore, setNpsScore] = useState<number | null>(null)
  const [comment, setComment] = useState('')
  const [issuedCertNumber, setIssuedCertNumber] = useState<string | null>(null)

  const status = useQuery({
    queryKey: ['student', 'completion', courseId],
    queryFn: () => apiClient.get<CourseCompletionResponse>(`/api/courses/${courseId}/completion`).then((r) => r.data),
  })

  const surveyQuery = useQuery({
    queryKey: ['student', 'survey', courseId],
    queryFn: () => apiClient.get<CourseSurveyMeResponse>(`/api/courses/${courseId}/survey/me`).then((r) => r.data),
    retry: false,
  })

  const complete = useMutation({
    mutationFn: () => apiClient.post<CourseCompletionResponse>(`/api/courses/${courseId}/complete`).then((r) => r.data),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['student', 'completion', courseId] })
      queryClient.invalidateQueries({ queryKey: ['student', 'survey', courseId] })
      queryClient.invalidateQueries({ queryKey: ['student', 'certificates'] })
      queryClient.invalidateQueries({ queryKey: ['student'] })
    },
  })

  const submitSurvey = useMutation({
    mutationFn: () =>
      apiClient
        .post<CourseSurveySubmitResponse>(`/api/courses/${courseId}/survey`, {
          csatScore,
          npsScore,
          comment: comment.trim() || null,
        })
        .then((r) => r.data),
    onSuccess: (res) => {
      if (res.certificateNumber) {
        setIssuedCertNumber(res.certificateNumber)
      }
      queryClient.invalidateQueries({ queryKey: ['student', 'completion', courseId] })
      queryClient.invalidateQueries({ queryKey: ['student', 'survey', courseId] })
      queryClient.invalidateQueries({ queryKey: ['student', 'certificates'] })
      queryClient.invalidateQueries({ queryKey: ['student'] })
    },
  })

  const d = status.data
  if (status.isLoading) return <p className="text-slate-400">Đang tải...</p>
  if (!d) return null

  const surveyState = surveyQuery.data
  const savedSurvey = surveyState?.submitted ? surveyState.survey : null
  const canSubmitSurvey = !savedSurvey && (d.eligible || d.completed || surveyState?.eligible === true)

  const rows = [
    { ok: d.completedRequiredLessons >= d.requiredLessons, text: `Hoàn thành bài học bắt buộc (${d.completedRequiredLessons}/${d.requiredLessons})` },
    { ok: d.attemptedQuizzes === d.quizzes, text: `Làm tất cả quiz (${d.attemptedQuizzes}/${d.quizzes})` },
    { ok: d.submittedAssignments === d.assignments, text: `Nộp tất cả bài tập (${d.submittedAssignments}/${d.assignments})` },
    { ok: d.pendingGrading === 0, text: d.pendingGrading === 0 ? 'Không còn bài nào chờ chấm' : `${d.pendingGrading} mục đang chờ giáo viên chấm` },
    ...(d.passingPercent != null ? [{ ok: d.passed === true, text: `Điểm tổng kết đạt tối thiểu ${d.passingPercent}% (hiện ${d.finalPercent ?? 0}%)` }] : []),
  ]

  function handleSurveySubmit(e: FormEvent) {
    e.preventDefault()
    if (csatScore == null || npsScore == null) return
    submitSurvey.mutate()
  }

  return (
    <div className="max-w-xl space-y-6">
      {d.completed ? (
        <div className="rounded-lg border border-emerald-200 bg-emerald-50 p-5 text-emerald-900">
          <div className="mb-1 flex items-center gap-2 font-semibold"><Award size={20} /> Bạn đã hoàn thành khóa học!</div>
          <p className="mb-3 text-sm">
            Chứng chỉ Open Badge 3.0 đã được cấp{issuedCertNumber ? ` (${issuedCertNumber})` : ''}. Bạn vẫn có thể xem lại toàn bộ nội dung khóa học.
          </p>
          <p className="mb-3 text-sm">Điểm tổng kết: <strong>{d.finalPercent ?? '—'}%</strong></p>
          <Link to="/student/certificates" className="text-sm font-medium text-emerald-800 underline">Xem chứng chỉ</Link>
        </div>
      ) : (
        <div>
          <div className="mb-5 grid grid-cols-3 gap-3 text-center">
            <div className="rounded-lg border border-slate-200 bg-white p-3"><div className="text-xs text-slate-500">Quiz</div><div className="text-xl font-semibold text-slate-900">{d.quizPercent ?? '—'}{d.quizPercent != null && '%'}</div></div>
            <div className="rounded-lg border border-slate-200 bg-white p-3"><div className="text-xs text-slate-500">Bài tập</div><div className="text-xl font-semibold text-slate-900">{d.assignmentPercent ?? '—'}{d.assignmentPercent != null && '%'}</div></div>
            <div className="rounded-lg border border-slate-900 bg-slate-900 p-3 text-white"><div className="text-xs text-slate-300">Tổng kết</div><div className="text-xl font-semibold">{d.finalPercent ?? '—'}{d.finalPercent != null && '%'}</div></div>
          </div>
          {d.waived > 0 && <p className="mb-3 text-xs text-slate-500">{d.waived} mục đã được Admin miễn trừ cho bạn.</p>}
          {d.phase === 'ENDED' && <p className="mb-3 text-xs text-amber-700">Khóa học đã kết thúc.</p>}
          <p className="mb-4 text-slate-600">Hoàn thành các yêu cầu sau để kết thúc khóa học và nhận chứng chỉ:</p>
          <ul className="mb-6 space-y-2">
            {rows.map((r) => (
              <li key={r.text} className={`flex items-center gap-2 text-sm ${r.ok ? 'text-green-700' : 'text-slate-700'}`}>
                {r.ok ? <CheckCircle2 size={16} /> : <Circle size={16} className="text-slate-300" />} {r.text}
              </li>
            ))}
          </ul>
          {(!d.eligible || savedSurvey) && (
            <>
              <Button disabled={!d.eligible || complete.isPending} onClick={() => complete.mutate()}>
                <Award size={16} /> {complete.isPending ? 'Đang xử lý...' : 'Hoàn thành khóa học'}
              </Button>
              {!d.eligible && <p className="mt-2 text-xs text-slate-400">Nút sẽ sáng lên khi bạn đáp ứng đủ các yêu cầu.</p>}
              {complete.isError && <p className="mt-3 text-sm text-red-600">{getApiErrorMessage(complete.error)}</p>}
            </>
          )}
        </div>
      )}

      {savedSurvey && (
        <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm" data-testid="survey-receipt">
          <div className="mb-3 flex items-center justify-between gap-2">
            <div className="flex items-center gap-2 font-semibold text-slate-900">
              <MessageSquareHeart size={18} className="text-indigo-600" /> Đánh giá khóa học của bạn
            </div>
            <span className="rounded-full bg-emerald-100 px-2.5 py-0.5 text-xs font-medium text-emerald-700">
              Đã ghi nhận
            </span>
          </div>
          <div className="grid gap-3 sm:grid-cols-2">
            <div className="rounded-lg bg-slate-50 p-3">
              <div className="text-xs text-slate-500">Mức độ hài lòng (CSAT)</div>
              <div className="mt-1 flex items-center gap-1">
                {[1, 2, 3, 4, 5].map((star) => (
                  <Star
                    key={star}
                    size={16}
                    className={star <= savedSurvey.csatScore ? 'fill-amber-400 text-amber-400' : 'text-slate-300'}
                  />
                ))}
                <span className="ml-1.5 text-sm font-semibold text-slate-800">{savedSurvey.csatScore}/5</span>
              </div>
            </div>
            <div className="rounded-lg bg-slate-50 p-3">
              <div className="text-xs text-slate-500">Khả năng giới thiệu (NPS)</div>
              <div className="mt-1 flex items-center gap-2">
                <span className="text-sm font-semibold text-slate-900">{savedSurvey.npsScore}/10</span>
                <span className={`rounded-full px-2 py-0.5 text-[11px] font-semibold ${npsGroupMeta(savedSurvey.npsScore).badgeClass}`}>
                  {npsGroupMeta(savedSurvey.npsScore).label}
                </span>
              </div>
            </div>
          </div>
          {savedSurvey.comment && (
            <p className="mt-3 rounded-lg border border-slate-100 bg-slate-50/70 p-3 text-sm text-slate-700">
              “{savedSurvey.comment}”
            </p>
          )}
          <p className="mt-2 text-xs text-slate-400">
            Gửi lúc {new Date(savedSurvey.submittedAt).toLocaleString('vi-VN')}
          </p>
        </div>
      )}

      {canSubmitSurvey && (
        <form onSubmit={handleSurveySubmit} className="rounded-xl border border-indigo-200 bg-white p-5 shadow-sm">
          <div className="mb-1 flex items-center gap-2 font-semibold text-slate-900">
            <MessageSquareHeart size={18} className="text-indigo-600" /> Khảo sát hoàn thành khóa học (CSAT &amp; NPS)
          </div>
          <p className="mb-4 text-xs text-slate-500">
            Hãy đánh giá trải nghiệm học tập của bạn để hoàn tất khóa học và nhận chứng chỉ Open Badge 3.0.
          </p>

          <div className="mb-4">
            <label className="mb-2 block text-sm font-medium text-slate-700">
              1. Bạn hài lòng với khóa học này ở mức nào? (CSAT 1–5 sao)
            </label>
            <div className="flex flex-wrap items-center gap-2">
              {[1, 2, 3, 4, 5].map((star) => {
                const selected = csatScore != null && star <= csatScore
                return (
                  <button
                    key={star}
                    type="button"
                    aria-label={`Đánh giá ${star} sao`}
                    aria-pressed={csatScore === star}
                    onClick={() => setCsatScore(star)}
                    className={`inline-flex items-center gap-1 rounded-lg border px-3 py-1.5 text-sm font-medium transition ${
                      selected
                        ? 'border-amber-400 bg-amber-50 text-amber-800'
                        : 'border-slate-200 bg-white text-slate-600 hover:border-slate-300'
                    }`}
                  >
                    <Star size={16} className={selected ? 'fill-amber-400 text-amber-400' : 'text-slate-300'} />
                    {star}
                  </button>
                )
              })}
              {csatScore != null && <span className="text-xs font-medium text-amber-700">{csatScore}/5 sao</span>}
            </div>
          </div>

          <div className="mb-4">
            <div className="mb-2 flex flex-wrap items-center justify-between gap-2">
              <label className="text-sm font-medium text-slate-700">
                2. Bạn có sẵn sàng giới thiệu khóa học này không? (NPS 0–10)
              </label>
              {npsScore != null && (
                <span className={`rounded-full px-2.5 py-0.5 text-xs font-semibold ${npsGroupMeta(npsScore).badgeClass}`}>
                  {npsGroupMeta(npsScore).label}
                </span>
              )}
            </div>
            <div className="grid grid-cols-11 gap-1">
              {Array.from({ length: 11 }, (_, score) => {
                const isSelected = npsScore === score
                const meta = npsGroupMeta(score)
                return (
                  <button
                    key={score}
                    type="button"
                    aria-label={`NPS ${score}`}
                    aria-pressed={isSelected}
                    onClick={() => setNpsScore(score)}
                    className={`rounded-md border py-1.5 text-center text-xs font-semibold transition ${
                      isSelected
                        ? meta.activeClass
                        : 'border-slate-200 bg-white text-slate-700 hover:border-slate-400'
                    }`}
                  >
                    {score}
                  </button>
                )
              })}
            </div>
            <div className="mt-1.5 flex justify-between text-[11px] text-slate-400">
              <span>0–6: Chưa hài lòng</span>
              <span>7–8: Trung lập</span>
              <span>9–10: Rất hài lòng</span>
            </div>
          </div>

          <div className="mb-4">
            <label htmlFor="survey-comment" className="mb-1 block text-sm font-medium text-slate-700">
              3. Góp ý thêm (không bắt buộc)
            </label>
            <textarea
              id="survey-comment"
              rows={3}
              maxLength={1000}
              value={comment}
              onChange={(e) => setComment(e.target.value)}
              placeholder="Chia sẻ điều bạn thích hoặc điểm cần cải thiện..."
              className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-indigo-500 focus:outline-none"
            />
          </div>

          {submitSurvey.isError && (
            <p className="mb-3 rounded-md bg-red-50 p-2.5 text-sm text-red-700">
              {getApiErrorMessage(submitSurvey.error)}
            </p>
          )}

          <Button type="submit" disabled={csatScore == null || npsScore == null || submitSurvey.isPending}>
            <Award size={16} />
            {submitSurvey.isPending ? 'Đang gửi đánh giá...' : 'Gửi đánh giá & Hoàn tất khóa học'}
          </Button>
        </form>
      )}
    </div>
  )
}
