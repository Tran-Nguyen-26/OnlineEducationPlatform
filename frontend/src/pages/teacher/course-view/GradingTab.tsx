import { useEffect, useRef, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Clock, Lock, Paperclip, Unlock } from 'lucide-react'
import { apiClient, getApiErrorCode, getApiErrorMessage } from '../../../lib/apiClient'
import type {
  ClaimSubmissionResponse,
  GradeRubricScoreItem,
  MeResponse,
  RubricCriterionResponse,
  SubmissionForGradingResponse,
  TeacherAssignmentResponse,
} from '../../../types/api'
import { Button } from '../../../components/ui/Button'
import { Input } from '../../../components/ui/Input'
import { Badge } from '../../../components/Badge'
import { Markdown } from '../../../lib/markdown'

const HEARTBEAT_INTERVAL_MS = 5 * 60 * 1000
const CLAIM_STORAGE_PREFIX = 'oep.claimLock.'

function loadStoredClaim(submission: SubmissionForGradingResponse): ClaimSubmissionResponse | null {
  if (submission.status !== 'CLAIMED' || !submission.claimedBy) return null
  try {
    const raw = sessionStorage.getItem(`${CLAIM_STORAGE_PREFIX}${submission.submissionId}`)
    if (!raw) return null
    const parsed = JSON.parse(raw) as ClaimSubmissionResponse
    if (
      parsed &&
      parsed.submissionId === submission.submissionId &&
      parsed.claimedBy === submission.claimedBy &&
      parsed.lockToken &&
      new Date(parsed.claimExpiresAt).getTime() > Date.now()
    ) {
      return parsed
    }
  } catch {
    // ignore storage parse failures
  }
  return null
}

function saveStoredClaim(claim: ClaimSubmissionResponse) {
  try {
    sessionStorage.setItem(`${CLAIM_STORAGE_PREFIX}${claim.submissionId}`, JSON.stringify(claim))
  } catch {
    // ignore storage failures
  }
}

function clearStoredClaim(submissionId: string) {
  try {
    sessionStorage.removeItem(`${CLAIM_STORAGE_PREFIX}${submissionId}`)
  } catch {
    // ignore storage failures
  }
}

function formatCountdown(msRemaining: number): string {
  const totalSec = Math.max(0, Math.ceil(msRemaining / 1000))
  const mins = Math.floor(totalSec / 60)
  const secs = totalSec % 60
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`
}

function GradeForm({
  assignmentId,
  submission,
  maxScore,
  rubric,
  currentUserId,
}: {
  assignmentId: string
  submission: SubmissionForGradingResponse
  maxScore: number
  rubric?: RubricCriterionResponse[]
  currentUserId?: string | null
}) {
  const queryClient = useQueryClient()
  const [score, setScore] = useState(submission.score?.toString() ?? '')
  const [feedback, setFeedback] = useState(submission.feedback ?? '')
  const [criterionScores, setCriterionScores] = useState<Record<string, string>>({})
  const [criterionComments, setCriterionComments] = useState<Record<string, string>>({})
  const [claimState, setClaimState] = useState<ClaimSubmissionResponse | null>(() => loadStoredClaim(submission))
  const [conflictLock, setConflictLock] = useState<{ claimedByName?: string | null; claimExpiresAt?: string | null } | null>(null)
  const [nowMs, setNowMs] = useState(() => Date.now())
  const [error, setError] = useState<string | null>(null)
  const lastHydratedRef = useRef<string>('')

  const hydrationKey = `${submission.submissionId}:${submission.version}:${rubric?.map((c) => c.id).join(',') ?? ''}:${submission.rubricScores?.length ?? 0}`

  useEffect(() => {
    if (lastHydratedRef.current === hydrationKey) return
    lastHydratedRef.current = hydrationKey
    setScore(submission.score?.toString() ?? '')
    setFeedback(submission.feedback ?? '')
    if (!rubric || rubric.length === 0 || !submission.rubricScores || submission.rubricScores.length === 0) {
      return
    }
    const nextScores: Record<string, string> = {}
    const nextComments: Record<string, string> = {}
    for (const c of rubric) {
      const saved = submission.rubricScores.find(
        (item) => (item.criterionId && item.criterionId === c.id) || item.criterionTitle === c.title,
      )
      if (saved) {
        nextScores[c.id] = String(saved.awardedPoints)
        if (saved.comment) nextComments[c.id] = saved.comment
      }
    }
    setCriterionScores(nextScores)
    setCriterionComments(nextComments)
    if (submission.score == null && Object.keys(nextScores).length > 0) {
      const total = Object.values(nextScores).reduce((sum, v) => sum + (Number(v) || 0), 0)
      setScore(String(Math.min(maxScore, total)))
    }
  }, [hydrationKey, rubric, submission.score, submission.feedback, submission.rubricScores, maxScore])

  const activeClaim =
    claimState && (!submission.claimedBy || submission.status !== 'CLAIMED' || submission.claimedBy === claimState.claimedBy)
      ? claimState
      : null

  const effectiveExpiresAt = activeClaim?.claimExpiresAt ?? submission.claimExpiresAt ?? conflictLock?.claimExpiresAt ?? null
  const effectiveExpiresMs = effectiveExpiresAt ? new Date(effectiveExpiresAt).getTime() : null
  const isClaimExpired = effectiveExpiresMs !== null && effectiveExpiresMs <= nowMs

  const isClaimedByMe = Boolean(
    !isClaimExpired &&
      (activeClaim || (submission.status === 'CLAIMED' && currentUserId && submission.claimedBy === currentUserId)),
  )

  const serverClaimedByOther =
    submission.status === 'CLAIMED' &&
    !isClaimExpired &&
    !isClaimedByMe &&
    (!currentUserId || submission.claimedBy !== currentUserId)

  const isClaimedByOther = Boolean(conflictLock || serverClaimedByOther)
  const activeLockToken = activeClaim?.lockToken ?? null

  useEffect(() => {
    if ((!isClaimedByMe && !isClaimedByOther) || effectiveExpiresMs === null || isClaimExpired) return
    const timer = window.setInterval(() => {
      setNowMs(Date.now())
    }, 1000)
    return () => window.clearInterval(timer)
  }, [isClaimedByMe, isClaimedByOther, effectiveExpiresMs, isClaimExpired])

  useEffect(() => {
    if (!isClaimedByMe || !activeLockToken) return
    let active = true
    const timer = window.setInterval(() => {
      apiClient
        .post<ClaimSubmissionResponse>(`/api/submissions/${submission.submissionId}/claim/heartbeat`, {
          lockToken: activeLockToken,
        })
        .then(({ data }) => {
          if (!active) return
          setClaimState(data)
          saveStoredClaim(data)
        })
        .catch((err) => {
          if (!active) return
          if (getApiErrorCode(err) === 'CLAIM_LOCK_MISMATCH') {
            setClaimState(null)
            clearStoredClaim(submission.submissionId)
          }
        })
    }, HEARTBEAT_INTERVAL_MS)
    return () => {
      active = false
      window.clearInterval(timer)
    }
  }, [isClaimedByMe, activeLockToken, submission.submissionId])

  const claimMutation = useMutation({
    mutationFn: () =>
      apiClient.post<ClaimSubmissionResponse>(`/api/submissions/${submission.submissionId}/claim`).then((r) => r.data),
    onSuccess: (data) => {
      setError(null)
      setConflictLock(null)
      setNowMs(Date.now())
      setClaimState(data)
      saveStoredClaim(data)
      queryClient.invalidateQueries({ queryKey: ['teacher', 'submissions', assignmentId] })
      queryClient.invalidateQueries({ queryKey: ['teacher', 'pending-grading'] })
    },
    onError: (err) => {
      const code = getApiErrorCode(err)
      if (code === 'SUBMISSION_CLAIMED') {
        setConflictLock({ claimedByName: submission.claimedByName, claimExpiresAt: submission.claimExpiresAt })
      }
      setError(getApiErrorMessage(err))
      queryClient.invalidateQueries({ queryKey: ['teacher', 'submissions', assignmentId] })
    },
  })

  const releaseMutation = useMutation({
    mutationFn: () =>
      apiClient.post(`/api/submissions/${submission.submissionId}/claim/release`, { lockToken: activeLockToken }),
    onSuccess: () => {
      setError(null)
      setClaimState(null)
      clearStoredClaim(submission.submissionId)
      queryClient.invalidateQueries({ queryKey: ['teacher', 'submissions', assignmentId] })
      queryClient.invalidateQueries({ queryKey: ['teacher', 'pending-grading'] })
    },
    onError: (err) => {
      setError(getApiErrorMessage(err))
    },
  })

  function handleCriterionChange(criterionId: string, val: string) {
    setCriterionScores((prev) => {
      const next = { ...prev, [criterionId]: val }
      const total = Object.values(next).reduce((sum, v) => {
        const n = Number(v)
        return sum + (v.trim() !== '' && Number.isFinite(n) ? n : 0)
      }, 0)
      const hasAny = Object.values(next).some((v) => v.trim() !== '')
      if (hasAny) setScore(String(Math.min(maxScore, total)))
      return next
    })
  }

  const gradeMutation = useMutation({
    mutationFn: () => {
      const hasRubricInput = Boolean(
        rubric &&
          rubric.length > 0 &&
          (Object.values(criterionScores).some((v) => v.trim() !== '') ||
            (submission.rubricScores && submission.rubricScores.length > 0)),
      )
      const rubricScoresPayload: GradeRubricScoreItem[] | undefined =
        hasRubricInput && rubric
          ? rubric.map((c, idx) => ({
              criterionId: c.id,
              criterionTitle: c.title,
              maxPoints: c.maxPoints,
              awardedPoints: Number(criterionScores[c.id] || 0),
              comment: criterionComments[c.id]?.trim() || null,
              position: c.position ?? idx,
            }))
          : undefined

      return apiClient.post(`/api/submissions/${submission.submissionId}/grade`, {
        score: Number(score),
        feedback: feedback || null,
        version: activeClaim?.version ?? submission.version,
        lockToken: activeLockToken ?? null,
        ...(rubricScoresPayload ? { rubricScores: rubricScoresPayload } : {}),
      })
    },
    onSuccess: () => {
      setError(null)
      setClaimState(null)
      setConflictLock(null)
      clearStoredClaim(submission.submissionId)
      queryClient.invalidateQueries({ queryKey: ['teacher', 'submissions', assignmentId] })
      queryClient.invalidateQueries({ queryKey: ['teacher', 'pending-grading'] })
      queryClient.invalidateQueries({ queryKey: ['gradebook'] })
    },
    onError: (err) => {
      const code = getApiErrorCode(err)
      if (code === 'SUBMISSION_CLAIMED') {
        setConflictLock({ claimedByName: submission.claimedByName, claimExpiresAt: submission.claimExpiresAt })
      }
      setError(getApiErrorMessage(err))
      queryClient.invalidateQueries({ queryKey: ['teacher', 'submissions', assignmentId] })
    },
  })

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    if (isClaimedByOther) return
    gradeMutation.mutate()
  }

  const lockHolderName =
    submission.claimedByName ?? conflictLock?.claimedByName ?? submission.claimedBy ?? 'Giảng viên khác'
  const lockExpiresAt = submission.claimExpiresAt ?? conflictLock?.claimExpiresAt ?? null

  return (
    <div className="rounded-md border border-slate-200 bg-slate-50 p-3">
      <div className="mb-2 flex flex-wrap items-center justify-between gap-2">
        <div>
          <span className="font-medium text-slate-900">{submission.studentName}</span>{' '}
          {submission.studentEmail && <span className="text-xs text-slate-400">({submission.studentEmail})</span>}
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <Badge status={submission.status} />
          {submission.late && <span className="text-xs text-amber-600">Nộp muộn</span>}
          {!isClaimedByMe && !isClaimedByOther && submission.status !== 'GRADED' && (
            <Button
              type="button"
              size="sm"
              variant="secondary"
              disabled={claimMutation.isPending}
              onClick={() => claimMutation.mutate()}
            >
              <Lock size={13} />
              {claimMutation.isPending ? 'Đang khóa...' : 'Nhận chấm (khóa 30p)'}
            </Button>
          )}
          {isClaimedByMe && (
            <>
              <span
                data-testid={`claim-countdown-${submission.submissionId}`}
                className="inline-flex items-center gap-1 rounded-full bg-indigo-100 px-2.5 py-0.5 text-xs font-semibold text-indigo-800"
              >
                <Clock size={12} />
                Đang giữ khóa: {effectiveExpiresMs !== null ? formatCountdown(effectiveExpiresMs - nowMs) : '30:00'}
              </span>
              {activeLockToken && (
                <Button
                  type="button"
                  size="sm"
                  variant="secondary"
                  disabled={releaseMutation.isPending}
                  onClick={() => releaseMutation.mutate()}
                >
                  <Unlock size={13} />
                  {releaseMutation.isPending ? 'Đang hủy...' : 'Hủy khóa'}
                </Button>
              )}
            </>
          )}
        </div>
      </div>

      {isClaimedByOther && (
        <div
          role="status"
          className="mb-3 flex items-start gap-2 rounded-md border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-900"
        >
          <Lock size={14} className="mt-0.5 shrink-0 text-amber-700" />
          <div>
            <span className="font-semibold">Bài nộp đang được giảng viên khác giữ khóa chấm: </span>
            <span>{lockHolderName}</span>
            {lockExpiresAt && <span> · Hết hạn khóa: {new Date(lockExpiresAt).toLocaleString('vi-VN')}</span>}
          </div>
        </div>
      )}

      {submission.textContent && (
        <div className="mb-2 rounded border border-slate-200 bg-white px-3 py-2">
          <Markdown text={submission.textContent} idPrefix={`teacher-sub-${submission.submissionId}`} />
        </div>
      )}

      {submission.files.length > 0 && (
        <ul className="mb-2 space-y-1">
          {submission.files.map((f) => (
            <li key={f.id} className="flex flex-wrap items-center gap-2 text-xs text-slate-500">
              <Paperclip size={12} />
              {f.uploadStatus === 'AVAILABLE' ? (
                <button
                  type="button"
                  className="text-blue-600 hover:underline"
                  onClick={async () => {
                    const { data } = await apiClient.get<{ viewUrl: string }>(`/api/submission-files/${f.id}/view-url`)
                    window.open(data.viewUrl, '_blank', 'noopener,noreferrer')
                  }}
                >
                  {f.fileName}
                </button>
              ) : (
                <span>{f.fileName}</span>
              )}
              <Badge status={f.uploadStatus} />
              {(f.extractedWordCount != null || f.extractedCharCount != null) && (
                <span className="rounded-full bg-slate-200/80 px-2 py-0.5 text-[11px] font-medium text-slate-700">
                  {f.extractedWordCount ?? 0} từ · {f.extractedCharCount ?? 0} ký tự
                </span>
              )}
            </li>
          ))}
        </ul>
      )}

      <form onSubmit={handleSubmit} className="space-y-3">
      {rubric && rubric.length > 0 && (
        <div className="rounded border border-slate-200 bg-white p-2.5">
          <div className="mb-1.5 text-[11px] font-semibold uppercase tracking-wide text-slate-500">
            Chấm điểm theo tiêu chí Rubric
          </div>
          <div className="space-y-2">
            {rubric.map((c) => (
              <div key={c.id} className="space-y-1 text-xs">
                <div className="flex items-center justify-between gap-2">
                  <div className="min-w-0 flex-1">
                    <span className="font-medium text-slate-800">{c.title}</span>
                    {c.description && <span className="ml-1.5 text-slate-500">— {c.description}</span>}
                  </div>
                  <div className="flex items-center gap-1">
                    <input
                      type="number"
                      min={0}
                      max={c.maxPoints}
                      step={0.5}
                      disabled={isClaimedByOther || gradeMutation.isPending}
                      aria-label={`Điểm tiêu chí ${c.title}`}
                      value={criterionScores[c.id] ?? ''}
                      onChange={(e) => handleCriterionChange(c.id, e.target.value)}
                      placeholder="0"
                      className="h-7 w-16 rounded border border-slate-300 px-2 text-right text-xs disabled:bg-slate-100 disabled:text-slate-400"
                    />
                    <span className="text-slate-400">/{c.maxPoints}</span>
                  </div>
                </div>
                <input
                  type="text"
                  disabled={isClaimedByOther || gradeMutation.isPending}
                  aria-label={`Ghi chú tiêu chí ${c.title}`}
                  value={criterionComments[c.id] ?? ''}
                  onChange={(e) => setCriterionComments((prev) => ({ ...prev, [c.id]: e.target.value }))}
                  placeholder="Ghi chú tiêu chí (tùy chọn)"
                  className="h-7 w-full rounded border border-slate-200 px-2 text-xs text-slate-700 placeholder:text-slate-400 disabled:bg-slate-100 disabled:text-slate-400"
                />
              </div>
            ))}
          </div>
        </div>
      )}

      <div className="flex flex-wrap items-end gap-2">
        <div>
          <label className="mb-1 block text-xs font-medium text-slate-600">Điểm (/{maxScore})</label>
          <Input
            type="number"
            min={0}
            max={maxScore}
            step={0.5}
            required
            disabled={isClaimedByOther || gradeMutation.isPending}
            value={score}
            onChange={(e) => setScore(e.target.value)}
            className="w-24"
          />
        </div>
        <div className="min-w-44 flex-1">
          <label className="mb-1 block text-xs font-medium text-slate-600">Nhận xét</label>
          <Input
            disabled={isClaimedByOther || gradeMutation.isPending}
            value={feedback}
            onChange={(e) => setFeedback(e.target.value)}
            placeholder="Nhận xét cho học sinh"
          />
        </div>
        <Button type="submit" size="sm" disabled={isClaimedByOther || gradeMutation.isPending}>
          {gradeMutation.isPending ? 'Đang lưu...' : submission.score !== null ? 'Chấm lại' : 'Chấm điểm'}
        </Button>
      </div>
      </form>
      {error && <p className="mt-1 text-xs text-red-600">{error}</p>}
    </div>
  )
}

function AssignmentRow({
  assignment,
  currentUserId,
  initialOpen = false,
}: {
  assignment: TeacherAssignmentResponse
  currentUserId?: string | null
  initialOpen?: boolean
}) {
  const [open, setOpen] = useState(initialOpen)
  const [pendingOnly, setPendingOnly] = useState(false)
  const submissionsQuery = useQuery({
    queryKey: ['teacher', 'submissions', assignment.id],
    queryFn: () => apiClient.get<SubmissionForGradingResponse[]>(`/api/assignments/${assignment.id}/submissions`).then((r) => r.data),
    enabled: open,
  })
  const rubricQuery = useQuery({
    queryKey: ['assignment-rubric', assignment.id],
    queryFn: () => apiClient.get<RubricCriterionResponse[]>(`/api/assignments/${assignment.id}/rubric`).then((r) => r.data),
    enabled: open,
  })

  return (
    <div className="rounded-lg border border-slate-200 bg-white p-4">
      <div className="flex items-center justify-between">
        <div>
          <h3 className="font-medium text-slate-900">{assignment.title}</h3>
          <p className="text-xs text-slate-400">
            {assignment.submissionCount} bài đã nộp
            {assignment.deadline && ` · Hạn: ${new Date(assignment.deadline).toLocaleString('vi-VN')}`}
          </p>
        </div>
        <Button size="sm" variant="secondary" onClick={() => setOpen((v) => !v)}>
          {open ? 'Đóng' : 'Xem bài nộp'}
        </Button>
      </div>
      {open && (
        <div className="mt-3 space-y-2 border-t border-slate-100 pt-3">
          {rubricQuery.data && rubricQuery.data.length > 0 && (
            <div className="rounded-md border border-slate-200 bg-slate-50/70 p-3">
              <div className="mb-1.5 text-xs font-semibold uppercase tracking-wide text-slate-600">Tiêu chí chấm điểm (Rubric)</div>
              <table className="w-full text-left text-xs">
                <thead>
                  <tr className="border-b border-slate-200 text-slate-500">
                    <th className="py-1 pr-3 font-medium">Tiêu chí</th>
                    <th className="py-1 pr-3 font-medium">Mô tả</th>
                    <th className="py-1 text-right font-medium">Điểm tối đa</th>
                  </tr>
                </thead>
                <tbody>
                  {rubricQuery.data.map((c) => (
                    <tr key={c.id} className="border-b border-slate-100 last:border-0">
                      <td className="py-1 pr-3 font-medium text-slate-800">{c.title}</td>
                      <td className="py-1 pr-3 text-slate-600">{c.description ?? '—'}</td>
                      <td className="py-1 text-right font-semibold text-slate-800">{c.maxPoints}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          {submissionsQuery.isLoading && <p className="text-sm text-slate-400">Đang tải...</p>}
          {submissionsQuery.data && submissionsQuery.data.length > 0 && (
            <div className="flex items-center justify-end gap-2">
              <button
                type="button"
                onClick={() => setPendingOnly((v) => !v)}
                className={`rounded-full border px-3 py-1 text-xs font-medium ${pendingOnly ? 'border-indigo-600 bg-indigo-50 text-indigo-700' : 'border-slate-200 bg-white text-slate-600 hover:bg-slate-50'}`}
              >
                {pendingOnly ? 'Đang lọc: Chờ chấm' : 'Chỉ hiện bài chờ chấm'}
              </button>
            </div>
          )}
          {submissionsQuery.data?.length === 0 && <p className="text-sm text-slate-400">Chưa có bài nộp nào.</p>}
          {submissionsQuery.data
            ?.filter((s) => !pendingOnly || s.status !== 'GRADED')
            .map((s) => (
            <GradeForm
              key={s.submissionId}
              assignmentId={assignment.id}
              submission={s}
              maxScore={assignment.maxScore}
              rubric={rubricQuery.data}
              currentUserId={currentUserId}
            />
          ))}
        </div>
      )}
    </div>
  )
}

export function GradingTab({
  courseId,
  currentUserId,
  initialAssignmentId,
}: {
  courseId: string
  currentUserId?: string
  initialAssignmentId?: string | null
}) {
  const meQuery = useQuery({
    queryKey: ['auth', 'me'],
    queryFn: () => apiClient.get<MeResponse>('/api/auth/me').then((r) => r.data),
    enabled: !currentUserId,
    staleTime: 5 * 60_000,
  })
  const resolvedUserId = currentUserId ?? meQuery.data?.id ?? null

  const assignmentsQuery = useQuery({
    queryKey: ['teacher', 'assignments', courseId],
    queryFn: () => apiClient.get<TeacherAssignmentResponse[]>(`/api/assignments/by-course/${courseId}`).then((r) => r.data),
  })

  return (
    <div className="space-y-3">
      {assignmentsQuery.isLoading && <p className="text-slate-400">Đang tải...</p>}
      {assignmentsQuery.data?.length === 0 && <p className="text-slate-400">Khóa học chưa có bài tập nào.</p>}
      {assignmentsQuery.data?.map((a) => (
        <AssignmentRow
          key={a.id}
          assignment={a}
          currentUserId={resolvedUserId}
          initialOpen={initialAssignmentId === a.id}
        />
      ))}
    </div>
  )
}
