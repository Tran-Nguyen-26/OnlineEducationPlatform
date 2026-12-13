import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Lock, Paperclip, Upload } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import type { MySubmissionResponse, RubricCriterionResponse, StudentAssignmentResponse, UploadUrlResponse } from '../../../types/api'
import { Button } from '../../../components/ui/Button'
import { Badge } from '../../../components/Badge'
import { AppealModal } from '../../../components/AppealModal'
import { Markdown } from '../../../lib/markdown'
import { MarkdownEditor } from '../../../components/MarkdownEditor'

export function AssignmentRow({ courseId, assignment, readOnly }: { courseId: string; assignment: StudentAssignmentResponse; readOnly?: boolean }) {
  const queryClient = useQueryClient()
  const [open, setOpen] = useState(false)
  const [text, setText] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [uploading, setUploading] = useState(false)
  const [pendingFile, setPendingFile] = useState<File | null>(null)
  const [appealing, setAppealing] = useState(false)

  const invalidate = () => {
    queryClient.invalidateQueries({ queryKey: ['student', 'assignments', courseId] })
    queryClient.invalidateQueries({ queryKey: ['student', 'my-submission', assignment.id] })
    queryClient.invalidateQueries({ queryKey: ['student', 'completion', courseId] })
  }

  const mySubmissionQuery = useQuery({
    queryKey: ['student', 'my-submission', assignment.id],
    queryFn: () =>
      apiClient
        .get<MySubmissionResponse>(`/api/assignments/${assignment.id}/my-submission`)
        .then((r) => (r.status === 204 ? null : r.data)),
    enabled: open,
  })

  const rubricQuery = useQuery({
    queryKey: ['assignment-rubric', assignment.id],
    queryFn: () => apiClient.get<RubricCriterionResponse[]>(`/api/assignments/${assignment.id}/rubric`).then((r) => r.data),
    enabled: open,
  })

  async function uploadToSubmission(submissionId: string, file: File) {
    setUploading(true)
    setError(null)
    try {
      const mimeType = file.type || 'application/octet-stream'
      const { data } = await apiClient.post<UploadUrlResponse>(`/api/submissions/${submissionId}/files/upload-url`, {
        fileName: file.name,
        mimeType,
        fileSize: file.size,
      })
      const putResponse = await fetch(data.uploadUrl, { method: 'PUT', headers: { 'Content-Type': mimeType }, body: file })
      if (!putResponse.ok) throw new Error(`Tải file lên thất bại (HTTP ${putResponse.status})`)
      let fileId = data.fileId
      if (!fileId) {
        const files = (await apiClient.get<MySubmissionResponse>(`/api/assignments/${assignment.id}/my-submission`)).data.files
        fileId = files.find((f) => f.fileName === file.name && f.uploadStatus === 'PENDING')?.id
      }
      if (fileId) {
        await apiClient.post(`/api/submission-files/${fileId}/complete-upload`, { fileSize: file.size })
      }
      invalidate()
    } catch (err) {
      setError(getApiErrorMessage(err))
      throw err
    } finally {
      setUploading(false)
    }
  }

  const submitMutation = useMutation({
    mutationFn: async () => {
      const { data } = await apiClient.post<MySubmissionResponse>(`/api/assignments/${assignment.id}/submissions`, { textContent: text })
      if (pendingFile) {
        await uploadToSubmission(data.id, pendingFile)
        setPendingFile(null)
      }
      return data
    },
    onSuccess: () => {
      setError(null)
      invalidate()
      setText('')
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  async function handleFileUpload(file: File) {
    if (file.size > 20 * 1024 * 1024) {
      setError('Tệp bài nộp tối đa 20 MiB.')
      return
    }
    const submissionId = mySubmissionQuery.data?.id
    if (!submissionId) {
      setPendingFile(file)
      return
    }
    await uploadToSubmission(submissionId, file)
  }

  const submission = mySubmissionQuery.data
  const isClaimed = submission?.status === 'CLAIMED'
  const isOverdue = Boolean(
    assignment.deadline &&
      new Date(assignment.deadline).getTime() < Date.now() &&
      assignment.submissionCount === 0 &&
      !assignment.graded,
  )

  return (
    <div className="rounded-lg border border-slate-200 bg-white p-4">
      <div className="flex items-start justify-between">
        <div>
          <div className="flex flex-wrap items-center gap-2">
            <h3 className="font-medium text-slate-900">{assignment.title}</h3>
            {isOverdue && (
              <span className="inline-flex rounded-full bg-rose-100 px-2 py-0.5 text-[11px] font-semibold text-rose-800">
                Quá hạn
              </span>
            )}
          </div>
          {assignment.instructions && <p className="text-sm text-slate-500">{assignment.instructions}</p>}
          <p className="mt-1 text-xs text-slate-400">
            Điểm tối đa: {assignment.maxScore} · Đã nộp {assignment.submissionCount}/{assignment.maxSubmissions} lần
            {assignment.deadline && ` · Hạn: ${new Date(assignment.deadline).toLocaleString('vi-VN')}`}
          </p>
          {assignment.graded && <p className="mt-1 text-sm font-medium text-green-700">Điểm: {assignment.score}</p>}
        </div>
        <Button size="sm" variant="secondary" onClick={() => setOpen((v) => !v)}>
          {open ? 'Đóng' : 'Xem / Nộp bài'}
        </Button>
      </div>

      {open && (
        <div className="mt-4 space-y-3 border-t border-slate-100 pt-3">
          {rubricQuery.data && rubricQuery.data.length > 0 && (
            <div className="rounded-md border border-slate-200 bg-slate-50/70 p-3">
              <div className="mb-2 text-xs font-semibold uppercase tracking-wide text-slate-600">Tiêu chí chấm điểm (Rubric)</div>
              <table className="w-full text-left text-xs">
                <thead>
                  <tr className="border-b border-slate-200 text-slate-500">
                    <th className="py-1.5 pr-3 font-medium">Tiêu chí</th>
                    <th className="py-1.5 pr-3 font-medium">Mô tả</th>
                    <th className="py-1.5 text-right font-medium">Điểm tối đa</th>
                  </tr>
                </thead>
                <tbody>
                  {rubricQuery.data.map((c) => (
                    <tr key={c.id} className="border-b border-slate-100 last:border-0">
                      <td className="py-1.5 pr-3 font-medium text-slate-800">{c.title}</td>
                      <td className="py-1.5 pr-3 text-slate-600">{c.description ?? '—'}</td>
                      <td className="py-1.5 text-right font-semibold text-slate-800">{c.maxPoints}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}

          {submission && (
            <div className="rounded-md bg-slate-50 p-3 text-sm">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <p className="font-medium text-slate-700">Bài đã nộp (lần {submission.submissionCount}):</p>
                <Badge status={submission.status} />
              </div>

              {isClaimed && (
                <div
                  role="status"
                  className="mt-2 flex items-start gap-2 rounded-md border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-900"
                >
                  <Lock size={14} className="mt-0.5 shrink-0 text-amber-700" />
                  <div>
                    <div className="font-semibold">Bài nộp đang được giảng viên nhận chấm — tạm khóa nộp lại</div>
                    {(submission.claimedByName || submission.claimExpiresAt) && (
                      <div className="mt-0.5 text-amber-800">
                        {submission.claimedByName && <span>Giảng viên: {submission.claimedByName}</span>}
                        {submission.claimedByName && submission.claimExpiresAt && ' · '}
                        {submission.claimExpiresAt && (
                          <span>Khóa đến: {new Date(submission.claimExpiresAt).toLocaleString('vi-VN')}</span>
                        )}
                      </div>
                    )}
                  </div>
                </div>
              )}

              {submission.textContent && (
                <div className="mt-2 rounded border border-slate-200 bg-white px-3 py-2">
                  <Markdown text={submission.textContent} idPrefix={`submitted-${submission.id}`} />
                </div>
              )}

              <ul className="mt-2 space-y-1">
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

              {submission.rubricScores && submission.rubricScores.length > 0 && (
                <div className="mt-3 rounded-md border border-emerald-200 bg-white p-2.5">
                  <div className="mb-1.5 text-xs font-semibold uppercase tracking-wide text-emerald-800">
                    Chi tiết điểm Rubric
                  </div>
                  <table className="w-full text-left text-xs">
                    <thead>
                      <tr className="border-b border-slate-200 text-slate-500">
                        <th className="py-1 pr-3 font-medium">Tiêu chí</th>
                        <th className="py-1 pr-3 font-medium">Ghi chú</th>
                        <th className="py-1 text-right font-medium">Điểm</th>
                      </tr>
                    </thead>
                    <tbody>
                      {submission.rubricScores.map((r, idx) => (
                        <tr key={r.criterionId ?? `${r.criterionTitle}-${idx}`} className="border-b border-slate-100 last:border-0">
                          <td className="py-1 pr-3 font-medium text-slate-800">{r.criterionTitle}</td>
                          <td className="py-1 pr-3 text-slate-600">{r.comment ?? '—'}</td>
                          <td className="py-1 text-right font-semibold text-emerald-700">
                            {r.awardedPoints}/{r.maxPoints}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}

              {submission.feedback && (
                <p className="mt-2 text-xs text-slate-500">Nhận xét: {submission.feedback}</p>
              )}
              {assignment.graded && (
                <button className="mt-2 text-xs text-blue-600 hover:underline" onClick={() => setAppealing(true)}>Yêu cầu phúc khảo điểm</button>
              )}
            </div>
          )}

          {readOnly ? (
            <p className="text-sm text-slate-500">Khóa học đang ở chế độ chỉ đọc — không thể nộp bài tập.</p>
          ) : isClaimed ? null : assignment.canSubmit ? (
            <>
              {assignment.allowText && (
                <MarkdownEditor
                  value={text}
                  onChange={setText}
                  placeholder="Nhập nội dung bài làm..."
                  idPrefix={`student-essay-${assignment.id}`}
                  disabled={submitMutation.isPending}
                />
              )}
              {assignment.allowFiles && (
                <div className="flex flex-wrap items-center gap-2">
                  <label className="inline-flex cursor-pointer items-center gap-1 rounded border border-dashed border-slate-300 px-2 py-1 text-xs text-slate-500 hover:border-slate-400">
                    <Upload size={12} />
                    {uploading ? 'Đang tải lên...' : 'Đính kèm file'}
                    <input
                      type="file"
                      accept=".pdf,.docx"
                      className="hidden"
                      disabled={uploading || submitMutation.isPending}
                      onChange={(e) => {
                        const f = e.target.files?.[0]
                        if (f) void handleFileUpload(f)
                        e.target.value = ''
                      }}
                    />
                  </label>
                  <span className="text-xs text-slate-500">
                    Hỗ trợ .pdf, .docx có văn bản tìm kiếm được (≥ 50 từ, ≥ 300 ký tự).
                  </span>
                  {pendingFile && !submission && (
                    <span className="text-xs text-slate-600">Sẽ tải kèm: {pendingFile.name}</span>
                  )}
                </div>
              )}
              {error && <p className="text-sm text-red-600">{error}</p>}
              <div>
                <Button size="sm" disabled={submitMutation.isPending} onClick={() => submitMutation.mutate()}>
                  {submitMutation.isPending ? 'Đang nộp...' : submission ? 'Nộp lại' : 'Nộp bài'}
                </Button>
              </div>
            </>
          ) : (
            <p className="text-sm text-slate-400">Bạn đã hết lượt nộp hoặc đã quá hạn.</p>
          )}
        </div>
      )}
      {appealing && submission && <AppealModal targetType="ASSIGNMENT_SUBMISSION" targetId={submission.id} title={assignment.title} onClose={() => setAppealing(false)} />}
    </div>
  )
}

export function AssignmentsTab({ courseId, readOnly }: { courseId: string; readOnly?: boolean }) {
  const assignmentsQuery = useQuery({
    queryKey: ['student', 'assignments', courseId],
    queryFn: () => apiClient.get<StudentAssignmentResponse[]>(`/api/assignments?courseId=${courseId}`).then((r) => r.data),
  })

  return (
    <div className="space-y-3">
      {assignmentsQuery.isLoading && <p className="text-slate-400">Đang tải...</p>}
      {assignmentsQuery.data?.length === 0 && <p className="text-slate-400">Chưa có bài tập nào trong khóa học này.</p>}
      {assignmentsQuery.data?.map((assignment) => (
        <AssignmentRow key={assignment.id} courseId={courseId} assignment={assignment} readOnly={readOnly} />
      ))}
    </div>
  )
}
