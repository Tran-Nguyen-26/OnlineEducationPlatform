import { useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { AlertTriangle, ShieldAlert } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import { useAuth } from '../../auth/AuthContext'
import { useGradingQueues } from '../../lib/useGradingCounts'
import type { AppealResponse, PendingEssay } from '../../types/api'
import { Badge } from '../../components/Badge'
import { Button } from '../../components/ui/Button'

const th = 'px-4 py-3 font-medium'

function EssayRow({ e, readOnly }: { e: PendingEssay; readOnly: boolean }) {
  const queryClient = useQueryClient()
  const [score, setScore] = useState('')
  const [feedback, setFeedback] = useState('')
  const [error, setError] = useState<string | null>(null)
  const grade = useMutation({
    mutationFn: () => apiClient.post(`/api/attempts/answers/${e.answerId}/grade`, { score: Number(score), feedback: feedback || null }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['teacher', 'pending-essays'] })
      queryClient.invalidateQueries({ queryKey: ['gradebook', e.courseId] })
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })
  return (
    <div className="rounded-lg border border-slate-200 bg-white p-4">
      <div className="mb-1 text-xs text-slate-400">{e.courseTitle} · {e.quizTitle} · {e.studentName}{e.studentEmail ? ` (${e.studentEmail})` : ''} · {new Date(e.submittedAt).toLocaleString('vi-VN')}</div>
      <div className="font-medium text-slate-900">{e.questionText}</div>
      <div className="mt-2 whitespace-pre-wrap rounded-md bg-slate-50 p-3 text-sm text-slate-700">{e.textAnswer || <span className="text-slate-400">(Học sinh bỏ trống)</span>}</div>
      {readOnly ? <p className="mt-2 text-xs text-slate-400">Giáo viên phụ trách sẽ chấm câu này (tối đa {e.maxPoints} điểm).</p> : <form
        onSubmit={(ev) => {
          ev.preventDefault()
          grade.mutate()
        }}
        className="mt-3 flex flex-wrap items-end gap-2"
      >
        <div>
          <label className="mb-1 block text-xs text-slate-500">Điểm (tối đa {e.maxPoints})</label>
          <input type="number" min={0} max={e.maxPoints} step="0.25" required value={score} onChange={(ev) => setScore(ev.target.value)} className="h-9 w-24 rounded-md border border-slate-300 px-2 text-sm" />
        </div>
        <div className="min-w-48 flex-1">
          <label className="mb-1 block text-xs text-slate-500">Nhận xét (tùy chọn)</label>
          <input value={feedback} onChange={(ev) => setFeedback(ev.target.value)} className="h-9 w-full rounded-md border border-slate-300 px-2 text-sm" />
        </div>
        <Button type="submit" size="sm" disabled={grade.isPending || score === ''}>Lưu điểm</Button>
      </form>}
      {error && <p className="mt-2 text-sm text-red-600">{error}</p>}
    </div>
  )
}

function AppealCard({
  a,
  readOnly,
  isRootAdmin,
}: {
  a: AppealResponse
  readOnly: boolean
  isRootAdmin: boolean
}) {
  const queryClient = useQueryClient()
  const [response, setResponse] = useState('')
  const [newScore, setNewScore] = useState('')
  const [error, setError] = useState<string | null>(null)
  const resolve = useMutation({
    mutationFn: (accepted: boolean) => apiClient.post(`/api/appeals/${a.id}/resolve`, { accepted, response, newScore: accepted && newScore !== '' ? Number(newScore) : null }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['teacher', 'appeals'] })
      queryClient.invalidateQueries({ queryKey: ['gradebook', a.courseId] })
      queryClient.invalidateQueries({ queryKey: ['teacher', 'pending-grading'] })
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  const showHighDelta = Boolean(a.highDeltaAlert || (a.deltaPercent != null && a.deltaPercent > 15))
  const effectiveReadOnly = readOnly || a.canResolve === false

  return (
    <div className="rounded-lg border border-slate-200 bg-white p-4">
      <div className="mb-1 flex flex-wrap items-center justify-between gap-2">
        <div className="text-xs text-slate-400">
          {a.courseTitle} · {a.studentName}{a.studentEmail ? ` (${a.studentEmail})` : ''} · {new Date(a.createdAt).toLocaleString('vi-VN')}
        </div>
        <div className="flex flex-wrap items-center gap-1.5">
          {showHighDelta && (
            <span className="inline-flex items-center gap-1 rounded-full bg-red-100 px-2.5 py-0.5 text-xs font-semibold text-red-700">
              <AlertTriangle size={12} />
              Lệch &gt; 15%{a.deltaPercent != null ? ` (${a.deltaPercent.toFixed(1)}%)` : ''}
            </span>
          )}
          {!showHighDelta && a.deltaPercent != null && (
            <span className="rounded-full bg-slate-100 px-2 py-0.5 text-xs text-slate-600">
              Chênh lệch: {a.deltaPercent.toFixed(1)}%
            </span>
          )}
        </div>
      </div>

      <div className="font-medium text-slate-900">{a.targetType === 'QUIZ_ATTEMPT' ? 'Quiz' : 'Bài tập'}: {a.targetTitle}</div>
      <div className="mt-2 rounded-md bg-amber-50 p-3 text-sm text-slate-700"><span className="font-medium">Lý do học sinh nêu:</span> {a.reason}</div>

      {a.status === 'OPEN' && isRootAdmin && a.canResolve !== false && (
        <div className="mt-2 flex items-start gap-2 rounded-md border border-amber-200 bg-amber-50/80 px-3 py-2 text-xs text-amber-900">
          <ShieldAlert size={14} className="mt-0.5 shrink-0 text-amber-700" />
          <span>
            Chế độ Root Admin xử lý ngoại lệ cuối cùng (môn học không có giảng viên độc lập khác — thao tác sẽ được ghi nhận kiểm toán mức độ cao).
          </span>
        </div>
      )}

      {a.status === 'OPEN' && effectiveReadOnly ? (
        <p className="mt-2 text-xs text-slate-400">
          {readOnly
            ? 'Đang chờ giáo viên phụ trách xử lý (chỉ Root Admin mới có quyền xử lý ngoại lệ cuối cùng).'
            : isRootAdmin
              ? 'Môn học vẫn còn giảng viên độc lập khác — Root Admin không được phép xử lý phúc khảo này.'
              : 'Bạn là người chấm lần đầu — phúc khảo phải do giảng viên độc lập khác cùng môn học xử lý.'}
        </p>
      ) : a.status === 'OPEN' ? (
        <form
          onSubmit={(ev) => {
            ev.preventDefault()
            resolve.mutate(true)
          }}
          className="mt-3 space-y-2"
        >
          <input required value={response} onChange={(e) => setResponse(e.target.value)} placeholder="Phản hồi cho học sinh (bắt buộc)" className="h-9 w-full rounded-md border border-slate-300 px-2 text-sm" />
          <div className="flex flex-wrap items-center gap-2">
            <input type="number" step="0.25" min={0} value={newScore} onChange={(e) => setNewScore(e.target.value)} placeholder="Điểm mới (tùy chọn)" className="h-9 w-44 rounded-md border border-slate-300 px-2 text-sm" />
            <Button type="submit" size="sm" disabled={resolve.isPending || !response.trim()}>Chấp nhận</Button>
            <Button type="button" size="sm" variant="secondary" disabled={resolve.isPending || !response.trim()} onClick={() => resolve.mutate(false)}>Từ chối</Button>
          </div>
          {error && <p className="text-sm text-red-600">{error}</p>}
        </form>
      ) : (
        <div className="mt-2 text-sm text-slate-600"><Badge status={a.status} /> {a.response}</div>
      )}
    </div>
  )
}

/** Grader's inbox: assignments to grade, essay answers to score, and grade appeals to answer. Used by teachers and admins. */
export function PendingGradingPage() {
  const { user } = useAuth()
  const base = user?.role === 'ADMIN' ? '/admin/courses' : '/teacher/courses'
  const q = useGradingQueues()
  const isAdmin = user?.role === 'ADMIN'
  const isRootAdmin = isAdmin && Boolean(user?.isRootAdmin)
  const readOnly = user?.role === 'ADMIN' && !user?.isRootAdmin
  const rows = q.assignments.data ?? []
  const resolved = (q.appeals.data ?? []).filter((a) => a.status !== 'OPEN').slice(0, 10)

  return (
    <div className="space-y-10">
      <div>
        <h1 className="mb-1 text-2xl font-extrabold tracking-tight text-slate-900">Cần chấm bài</h1>
        <p className="text-sm text-slate-500">
          {isRootAdmin
            ? 'Theo dõi hàng đợi chấm bài của toàn trung tâm. Root Admin có quyền xử lý phúc khảo ngoại lệ khi môn học không có giảng viên độc lập khác.'
            : readOnly
              ? 'Theo dõi hàng đợi chấm bài của toàn trung tâm. Việc chấm điểm và xử lý phúc khảo do giáo viên phụ trách thực hiện.'
              : 'Bài tập, câu tự luận và yêu cầu phúc khảo đang chờ bạn xử lý — lâu nhất lên đầu.'}
        </p>
      </div>

      <section>
        <h2 className="mb-3 text-lg font-semibold text-slate-900">Bài tập chờ chấm ({rows.length})</h2>
        <div className="overflow-hidden rounded-lg border border-slate-200 bg-white">
          <table className="w-full text-left text-sm">
            <thead className="bg-slate-50 text-slate-500"><tr>
              <th className={th}>Học sinh</th><th className={th}>Bài tập</th><th className={th}>Khóa học</th><th className={th}>Nộp lúc</th><th className={th}>Trạng thái</th><th className="px-4 py-3" />
            </tr></thead>
            <tbody className="divide-y divide-slate-100">
              {rows.map((r) => (
                <tr key={r.submissionId}>
                  <td className="px-4 py-3"><div className="font-medium text-slate-900">{r.studentName}</div><div className="text-xs text-slate-400">{r.studentEmail}</div></td>
                  <td className="px-4 py-3">{r.assignmentTitle}</td>
                  <td className="px-4 py-3 text-slate-500">{r.courseTitle}</td>
                  <td className="px-4 py-3 text-slate-500">{new Date(r.submittedAt).toLocaleString('vi-VN')}{r.late && <span className="ml-1 text-amber-600">(muộn)</span>}</td>
                  <td className="px-4 py-3">
                    <Badge status={r.status} />
                    {r.status === 'CLAIMED' && (
                      <div className="mt-1 space-y-0.5 text-xs text-amber-700">
                        <div>Đang khóa bởi: {r.claimedByName ?? r.claimedBy ?? 'Giảng viên'}</div>
                        {r.claimExpiresAt && <div>Hết hạn: {new Date(r.claimExpiresAt).toLocaleString('vi-VN')}</div>}
                      </div>
                    )}
                  </td>
                  <td className="px-4 py-3 text-right">
                    {isAdmin ? <span className="text-xs text-slate-400">Giáo viên phụ trách chấm</span> : <Link to={`${base}/${r.courseId}?tab=grading&assignmentId=${r.assignmentId}`} className="text-blue-600 hover:underline">Chấm bài</Link>}
                  </td>
                </tr>
              ))}
              {!q.assignments.isLoading && rows.length === 0 && <tr><td className="px-4 py-6 text-slate-400" colSpan={6}>Không có bài tập nào đang chờ chấm.</td></tr>}
            </tbody>
          </table>
        </div>
      </section>

      <section>
        <h2 className="mb-3 text-lg font-semibold text-slate-900">Câu tự luận chờ chấm ({q.essays.data?.length ?? 0})</h2>
        <div className="space-y-3">
          {q.essays.data?.map((e) => <EssayRow key={e.answerId} e={e} readOnly={isAdmin} />)}
          {!q.essays.isLoading && q.essays.data?.length === 0 && <p className="rounded-lg border border-dashed border-slate-300 p-5 text-sm text-slate-400">Không có câu tự luận nào đang chờ chấm.</p>}
        </div>
      </section>

      <section>
        <h2 className="mb-3 text-lg font-semibold text-slate-900">Yêu cầu phúc khảo ({q.openAppeals.length})</h2>
        <div className="space-y-3">
          {q.openAppeals.map((a) => <AppealCard key={a.id} a={a} readOnly={readOnly} isRootAdmin={isRootAdmin} />)}
          {!q.appeals.isLoading && q.openAppeals.length === 0 && <p className="rounded-lg border border-dashed border-slate-300 p-5 text-sm text-slate-400">Không có yêu cầu phúc khảo nào đang mở.</p>}
        </div>
        {resolved.length > 0 && (
          <>
            <h3 className="mt-6 mb-2 text-sm font-semibold text-slate-600">Đã xử lý gần đây</h3>
            <div className="space-y-3">{resolved.map((a) => <AppealCard key={a.id} a={a} readOnly={readOnly} isRootAdmin={isRootAdmin} />)}</div>
          </>
        )}
      </section>
    </div>
  )
}
