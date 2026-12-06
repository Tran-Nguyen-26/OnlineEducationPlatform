import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Plus } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import type { QuizResponse } from '../../../types/api'
import { Button } from '../../../components/ui/Button'
import { QuizItem } from './QuizItem'
import { QuizFormModal } from './QuizFormModal'

export function QuizzesTab({ courseId }: { courseId: string }) {
  const quizzesQuery = useQuery({
    queryKey: ['courses', courseId, 'quizzes'],
    queryFn: () => apiClient.get<QuizResponse[]>(`/api/admin/courses/${courseId}/quizzes`).then((r) => r.data),
  })

  const [open, setOpen] = useState(false)

  return (
    <div>
      <div className="mb-4 flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <p className="text-sm leading-6 text-slate-600">Mỗi quiz có thể gắn nhiều câu hỏi: trắc nghiệm, đúng/sai, điền từ và tự luận (giáo viên chấm tay).</p>
        <Button size="sm" onClick={() => setOpen(true)} className="self-start sm:shrink-0">
          <Plus size={16} /> Tạo quiz
        </Button>
      </div>

      {quizzesQuery.isLoading && <p role="status" className="surface p-6 text-sm text-slate-600">Đang tải quiz...</p>}
      {quizzesQuery.isError && (
        <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 p-5 text-sm text-rose-800">
          Không thể tải quiz: {getApiErrorMessage(quizzesQuery.error)}
          <Button type="button" variant="secondary" size="sm" className="mt-3 flex" onClick={() => void quizzesQuery.refetch()}>Thử lại</Button>
        </div>
      )}
      {quizzesQuery.data?.length === 0 && (
        <p className="rounded-xl border border-dashed border-slate-300 bg-white p-8 text-center text-sm text-slate-600">
          Chưa có quiz nào.
        </p>
      )}

      <div className="space-y-3">
        {quizzesQuery.data?.map((quiz) => (
          <QuizItem key={quiz.id} quiz={quiz} courseId={courseId} />
        ))}
      </div>

      <QuizFormModal courseId={courseId} open={open} onClose={() => setOpen(false)} />
    </div>
  )
}
