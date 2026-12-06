import { useEffect, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useSearchParams } from 'react-router-dom'
import { Plus } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import type { QuizResponse, QuizType } from '../../../types/api'
import { Button } from '../../../components/ui/Button'
import { QuizItem } from './QuizItem'
import { QuizFormModal } from './QuizFormModal'

export function QuizzesTab({ courseId }: { courseId: string }) {
  const [searchParams, setSearchParams] = useSearchParams()
  const quizzesQuery = useQuery({
    queryKey: ['courses', courseId, 'quizzes'],
    queryFn: () => apiClient.get<QuizResponse[]>(`/api/admin/courses/${courseId}/quizzes`).then((r) => r.data),
  })

  const urlLessonId = searchParams.get('lessonId') ?? ''
  const [open, setOpen] = useState(false)
  const [defaultLessonId, setDefaultLessonId] = useState('')
  const [typeFilter, setTypeFilter] = useState<QuizType | ''>('')

  useEffect(() => {
    if (urlLessonId) {
      setDefaultLessonId(urlLessonId)
      setOpen(true)
    }
  }, [urlLessonId])

  function handleClose() {
    setOpen(false)
    setDefaultLessonId('')
    if (searchParams.has('lessonId')) {
      setSearchParams(
        (prev) => {
          const next = new URLSearchParams(prev)
          next.delete('lessonId')
          return next
        },
        { replace: true },
      )
    }
  }

  const filtered = (quizzesQuery.data ?? []).filter((q) => !typeFilter || (q.quizType ?? 'POST_TEST') === typeFilter)

  return (
    <div>
      <div className="mb-4 flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <p className="text-sm leading-6 text-slate-600">
          Mỗi quiz có thể phân loại (Pre-test, Post-test, Mini-quiz, Thi tập trung), gắn chuẩn đầu ra LO và mức Bloom.
        </p>
        <div className="flex flex-wrap items-center gap-2 self-start sm:shrink-0">
          <select
            value={typeFilter}
            onChange={(e) => setTypeFilter(e.target.value as QuizType | '')}
            className="h-9 rounded-lg border border-slate-300 bg-white px-2.5 text-xs text-slate-700"
            aria-label="Lọc theo loại quiz"
          >
            <option value="">Tất cả loại quiz</option>
            <option value="PRE_TEST">Pre-test</option>
            <option value="POST_TEST">Kiểm tra sau bài</option>
            <option value="MINI_QUIZ">Mini-quiz ôn tập</option>
            <option value="MASS_EXAM">Thi tập trung</option>
          </select>
          <Button
            size="sm"
            onClick={() => {
              setDefaultLessonId('')
              setOpen(true)
            }}
          >
            <Plus size={16} /> Tạo quiz
          </Button>
        </div>
      </div>

      {quizzesQuery.isLoading && <p role="status" className="surface p-6 text-sm text-slate-600">Đang tải quiz...</p>}
      {quizzesQuery.isError && (
        <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 p-5 text-sm text-rose-800">
          Không thể tải quiz: {getApiErrorMessage(quizzesQuery.error)}
          <Button type="button" variant="secondary" size="sm" className="mt-3 flex" onClick={() => void quizzesQuery.refetch()}>Thử lại</Button>
        </div>
      )}
      {filtered.length === 0 && !quizzesQuery.isLoading && !quizzesQuery.isError && (
        <p className="rounded-xl border border-dashed border-slate-300 bg-white p-8 text-center text-sm text-slate-600">
          Chưa có quiz nào.
        </p>
      )}

      <div className="space-y-3">
        {filtered.map((quiz) => (
          <QuizItem key={quiz.id} quiz={quiz} courseId={courseId} />
        ))}
      </div>

      <QuizFormModal courseId={courseId} defaultLessonId={defaultLessonId} open={open} onClose={handleClose} />
    </div>
  )
}
