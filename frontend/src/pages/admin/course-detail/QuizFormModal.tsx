import { useEffect, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Flame } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import type { CourseContentResponse, QuizGradingPolicy, QuizResponse, QuizType } from '../../../types/api'
import { Button } from '../../../components/ui/Button'
import { Input } from '../../../components/ui/Input'
import { Modal } from '../../../components/ui/Modal'

const GRADING_POLICY_LABEL: Record<QuizGradingPolicy, string> = {
  HIGHEST: 'Lấy điểm cao nhất',
  LATEST: 'Lấy lần làm gần nhất',
  AVERAGE: 'Lấy điểm trung bình',
}

const QUIZ_TYPE_OPTIONS: { value: QuizType; label: string }[] = [
  { value: 'POST_TEST', label: 'Kiểm tra sau bài (POST_TEST — tính điểm)' },
  { value: 'MASS_EXAM', label: 'Thi tập trung (MASS_EXAM — tính điểm)' },
  { value: 'PRE_TEST', label: 'Pre-test đầu vào (PRE_TEST — mở khóa Fast-Track)' },
  { value: 'MINI_QUIZ', label: 'Mini-quiz ôn tập (MINI_QUIZ — không tính điểm)' },
]

function toLocal(iso: string | null): string {
  if (!iso) return ''
  const d = new Date(iso)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`
}

/** Create or edit a quiz (quiz = existing quiz → edit mode). */
export function QuizFormModal({
  courseId,
  quiz,
  defaultLessonId,
  open,
  onClose,
}: {
  courseId: string
  quiz?: QuizResponse
  defaultLessonId?: string
  open: boolean
  onClose: () => void
}) {
  const queryClient = useQueryClient()
  const content = useQuery({
    enabled: open,
    queryKey: ['courses', courseId, 'content-outline'],
    queryFn: () => apiClient.get<CourseContentResponse>(`/api/courses/${courseId}/content`).then((r) => r.data),
  })
  const lessons = (content.data?.modules ?? []).flatMap((m) =>
    m.lessons.map((l) => ({ id: l.id, label: `${m.title} › ${l.title}` })),
  )

  const [title, setTitle] = useState('')
  const [description, setDescription] = useState('')
  const [lessonId, setLessonId] = useState('')
  const [quizType, setQuizType] = useState<QuizType>('POST_TEST')
  const [weightPercent, setWeightPercent] = useState('')
  const [maxAttempts, setMaxAttempts] = useState('1')
  const [policy, setPolicy] = useState<QuizGradingPolicy>('HIGHEST')
  const [minutes, setMinutes] = useState('')
  const [deadline, setDeadline] = useState('')
  const [startTime, setStartTime] = useState('')
  const [endTime, setEndTime] = useState('')
  const [randomCount, setRandomCount] = useState('')
  const [shuffleQ, setShuffleQ] = useState(false)
  const [shuffleA, setShuffleA] = useState(false)
  const [showScore, setShowScore] = useState(true)
  const [showCorrect, setShowCorrect] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [prewarmStatus, setPrewarmStatus] = useState<string | null>(null)

  useEffect(() => {
    if (!open) return
    const nextType = quiz?.quizType ?? 'POST_TEST'
    setTitle(quiz?.title ?? '')
    setDescription(quiz?.description ?? '')
    setLessonId(quiz?.lessonId ?? defaultLessonId ?? '')
    setQuizType(nextType)
    setWeightPercent(quiz?.weightPercent != null ? String(quiz.weightPercent) : '')
    setMaxAttempts(nextType === 'PRE_TEST' || nextType === 'MASS_EXAM' ? '1' : String(quiz?.maxAttempts ?? 1))
    setPolicy(quiz?.gradingPolicy ?? 'HIGHEST')
    setMinutes(quiz?.timeLimitSeconds ? String(Math.round(quiz.timeLimitSeconds / 60)) : '')
    setDeadline(toLocal(quiz?.deadline ?? null))
    setStartTime(toLocal(quiz?.startTime ?? null))
    setEndTime(toLocal(quiz?.endTime ?? null))
    setRandomCount(quiz?.randomQuestionCount ? String(quiz.randomQuestionCount) : '')
    setShuffleQ(quiz?.randomizeQuestions ?? false)
    setShuffleA(quiz?.randomizeAnswers ?? false)
    setShowScore(quiz?.showScore ?? true)
    setShowCorrect(quiz?.showCorrectAnswers ?? false)
    setError(null)
    setPrewarmStatus(null)
  }, [open, quiz, defaultLessonId])

  const singleAttemptLocked = quizType === 'PRE_TEST' || quizType === 'MASS_EXAM'
  const isMiniQuiz = quizType === 'MINI_QUIZ'
  const isMassExam = quizType === 'MASS_EXAM'

  const save = useMutation({
    mutationFn: () => {
      const body = {
        title,
        description: description || null,
        lessonId: lessonId || null,
        quizType,
        weightPercent: weightPercent !== '' ? Number(weightPercent) : null,
        maxAttempts: singleAttemptLocked || isMiniQuiz ? 1 : Number(maxAttempts) || 1,
        gradingPolicy: policy,
        timeLimitSeconds: minutes ? Number(minutes) * 60 : null,
        deadline: deadline ? new Date(deadline).toISOString() : null,
        startTime: isMassExam && startTime ? new Date(startTime).toISOString() : null,
        endTime: isMassExam && endTime ? new Date(endTime).toISOString() : null,
        randomQuestionCount: randomCount ? Number(randomCount) : null,
        randomizeQuestions: shuffleQ,
        randomizeAnswers: shuffleA,
        showScore,
        showCorrectAnswers: showCorrect,
        version: quiz?.version,
      }
      return quiz
        ? apiClient.patch(`/api/admin/quizzes/${quiz.id}`, body)
        : apiClient.post(`/api/admin/courses/${courseId}/quizzes`, body)
    },
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'quizzes'] })
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'publish-validation'] })
      onClose()
    },
    onError: (e) => setError(getApiErrorMessage(e)),
  })

  const prewarm = useMutation({
    mutationFn: () => apiClient.post(`/api/admin/quizzes/${quiz!.id}/prewarm`),
    onSuccess: () => {
      setError(null)
      setPrewarmStatus('Đã làm nóng cache đề thi thành công.')
    },
    onError: (e) => {
      setPrewarmStatus(null)
      setError(getApiErrorMessage(e))
    },
  })

  function submit(e: FormEvent) {
    e.preventDefault()
    if (isMassExam && startTime && endTime && new Date(startTime) >= new Date(endTime)) {
      setError('Thời gian mở đề phải trước thời gian đóng đề.')
      return
    }
    save.mutate()
  }

  const lbl = 'mb-1 block text-sm font-medium text-slate-700'
  const check = 'flex items-center gap-2 text-sm text-slate-700'

  return (
    <Modal title={quiz ? 'Sửa quiz' : 'Tạo quiz'} open={open} onClose={onClose}>
      <form onSubmit={submit} className="max-h-[75vh] overflow-y-auto pr-1">
        <label className={lbl}>Tên quiz</label>
        <Input required value={title} onChange={(e) => setTitle(e.target.value)} className="mb-3" />
        <label className={lbl}>Mô tả</label>
        <Input value={description} onChange={(e) => setDescription(e.target.value)} className="mb-3" />

        <div className="mb-3 grid grid-cols-2 gap-3">
          <div>
            <label className={lbl}>Loại bài kiểm tra</label>
            <select
              value={quizType}
              disabled={!!quiz}
              onChange={(e) => {
                const next = e.target.value as QuizType
                setQuizType(next)
                if (next === 'PRE_TEST' || next === 'MASS_EXAM') {
                  setMaxAttempts('1')
                }
              }}
              className="h-10 w-full rounded-md border border-slate-300 px-3 text-sm"
            >
              {quizType === 'LEGACY' && <option value="LEGACY">Bài kiểm tra cũ</option>}
              {QUIZ_TYPE_OPTIONS.map((opt) => (
                <option key={opt.value} value={opt.value}>
                  {opt.label}
                </option>
              ))}
            </select>
          </div>
          <div>
            <label className={lbl}>Trọng số điểm (% — tùy chọn)</label>
            <Input
              type="number"
              min={0}
              max={100}
              step={0.01}
              value={weightPercent}
              onChange={(e) => setWeightPercent(e.target.value)}
              placeholder="VD: 30"
            />
          </div>
        </div>

        <label className={lbl}>Gắn với bài học (hiện cuối bài đó trên trang học)</label>
        <select
          value={lessonId}
          onChange={(e) => setLessonId(e.target.value)}
          className="mb-3 h-10 w-full rounded-md border border-slate-300 px-3 text-sm"
        >
          <option value="">— Không gắn bài học (chỉ ở mục Bài kiểm tra) —</option>
          {lessons.map((l) => (
            <option key={l.id} value={l.id}>
              {l.label}
            </option>
          ))}
        </select>

        <div className="mb-3 grid grid-cols-2 gap-3">
          <div>
            <label className={lbl}>Số lần làm tối đa</label>
            <Input
              type="number"
              min={1}
              disabled={singleAttemptLocked || isMiniQuiz}
              value={singleAttemptLocked ? '1' : maxAttempts}
              onChange={(e) => setMaxAttempts(e.target.value)}
            />
            {singleAttemptLocked && (
              <p className="mt-1 text-[11px] text-slate-500">
                Tự động khóa 1 lần làm cho {quizType === 'PRE_TEST' ? 'Pre-test' : 'Thi tập trung'}.
              </p>
            )}
            {isMiniQuiz && (
              <p className="mt-1 text-[11px] text-teal-700">
                Mini-quiz cho phép làm lại không giới hạn lượt (không tính điểm tổng kết).
              </p>
            )}
          </div>
          <div>
            <label className={lbl}>Thời gian (phút)</label>
            <Input type="number" min={1} value={minutes} onChange={(e) => setMinutes(e.target.value)} />
          </div>
        </div>

        {isMassExam && (
          <div className="mb-3 rounded-md border border-purple-200 bg-purple-50/50 p-3">
            <div className="mb-2 text-xs font-semibold text-purple-900">Lịch thi tập trung (MASS_EXAM)</div>
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div>
                <label className={lbl}>Thời gian mở đề</label>
                <Input type="datetime-local" value={startTime} onChange={(e) => setStartTime(e.target.value)} />
              </div>
              <div>
                <label className={lbl}>Thời gian đóng đề</label>
                <Input type="datetime-local" value={endTime} onChange={(e) => setEndTime(e.target.value)} />
              </div>
            </div>
            {quiz && (
              <div className="mt-3 flex flex-wrap items-center gap-2">
                <Button
                  type="button"
                  size="sm"
                  variant="secondary"
                  disabled={prewarm.isPending}
                  onClick={() => prewarm.mutate()}
                >
                  <Flame size={14} className="text-orange-500" />
                  {prewarm.isPending ? 'Đang làm nóng...' : 'Làm nóng đề (Pre-warm)'}
                </Button>
                {prewarmStatus && <span className="text-xs font-medium text-emerald-700">{prewarmStatus}</span>}
              </div>
            )}
          </div>
        )}

        <label className={lbl}>Hạn làm bài (tùy chọn)</label>
        <Input type="datetime-local" value={deadline} onChange={(e) => setDeadline(e.target.value)} className="mb-3" />

        <label className={lbl}>Cách tính điểm khi làm nhiều lần</label>
        <select
          value={policy}
          onChange={(e) => setPolicy(e.target.value as QuizGradingPolicy)}
          className="mb-3 h-10 w-full rounded-md border border-slate-300 px-3 text-sm"
        >
          {Object.entries(GRADING_POLICY_LABEL).map(([v, l]) => (
            <option key={v} value={v}>
              {l}
            </option>
          ))}
        </select>

        <div className="mb-3 rounded-md border border-slate-200 bg-slate-50 p-3">
          <label className={lbl}>Rút ngẫu nhiên N câu từ các câu hỏi của quiz (để trống = dùng tất cả)</label>
          <Input type="number" min={1} value={randomCount} onChange={(e) => setRandomCount(e.target.value)} className="mb-2" />
          <p className="text-xs text-slate-400">
            Mỗi lượt làm bốc N câu khác nhau; điểm được quy về thang tổng điểm của toàn bộ câu hỏi.
          </p>
          <div className="mt-3 space-y-1.5">
            <label className={check}>
              <input type="checkbox" checked={shuffleQ} onChange={(e) => setShuffleQ(e.target.checked)} /> Trộn thứ tự câu hỏi
            </label>
            <label className={check}>
              <input type="checkbox" checked={shuffleA} onChange={(e) => setShuffleA(e.target.checked)} /> Trộn thứ tự đáp án
            </label>
          </div>
        </div>
        <div className="mb-4 space-y-1.5">
          <label className={check}>
            <input type="checkbox" checked={showScore} onChange={(e) => setShowScore(e.target.checked)} /> Cho học sinh xem điểm sau khi nộp
          </label>
          <label className={check}>
            <input type="checkbox" checked={showCorrect} onChange={(e) => setShowCorrect(e.target.checked)} /> Cho xem đúng/sai từng câu
          </label>
        </div>

        {error && <p className="mb-3 text-sm text-red-600">{error}</p>}
        <div className="flex justify-end gap-2">
          <Button type="button" variant="secondary" onClick={onClose}>
            Hủy
          </Button>
          <Button type="submit" disabled={save.isPending}>
            {save.isPending ? 'Đang lưu...' : quiz ? 'Lưu' : 'Tạo quiz'}
          </Button>
        </div>
      </form>
    </Modal>
  )
}
