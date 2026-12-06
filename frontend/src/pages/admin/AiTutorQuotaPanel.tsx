import { useEffect, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'

type ChatQuota = { daily_questions: number; updated_at: string }
const queryKey = ['admin', 'ai-chat-quota']

export function AiTutorQuotaPanel() {
  const queryClient = useQueryClient()
  const [value, setValue] = useState('20')
  const [validation, setValidation] = useState<string | null>(null)
  const query = useQuery({
    queryKey,
    queryFn: () => apiClient.get<ChatQuota>('/api/admin/ai/chat-quota').then((response) => response.data),
    retry: false,
  })
  useEffect(() => {
    if (query.data) setValue(String(query.data.daily_questions))
  }, [query.data])
  const update = useMutation({
    mutationFn: (dailyQuestions: number) => apiClient.put<ChatQuota>(
      '/api/admin/ai/chat-quota', { daily_questions: dailyQuestions }).then((response) => response.data),
    onSuccess: (data) => {
      queryClient.setQueryData(queryKey, data)
      setValidation(null)
    },
  })

  function submit(event: FormEvent) {
    event.preventDefault()
    const parsed = Number(value)
    if (!Number.isInteger(parsed) || parsed < 1 || parsed > 1000) {
      setValidation('Nhập số nguyên từ 1 đến 1000.')
      return
    }
    setValidation(null)
    update.mutate(parsed)
  }

  return <section className="mb-5 rounded-xl border border-indigo-100 bg-indigo-50/40 p-4" aria-label="Hạn mức AI Tutor">
    <h2 className="text-sm font-semibold text-indigo-900">Hạn mức AI Tutor toàn hệ thống</h2>
    <p className="mt-1 text-xs text-slate-600">Số câu hỏi mới tối đa cho mỗi học viên trong 24 giờ, áp dụng trên mọi khóa học.</p>
    {query.isLoading && <p className="mt-2 text-sm text-slate-500">Đang tải hạn mức...</p>}
    {query.isError && <p className="mt-2 text-sm text-rose-700">Không tải được hạn mức: {getApiErrorMessage(query.error)}</p>}
    {query.data && <form onSubmit={submit} className="mt-3 flex flex-wrap items-end gap-2">
      <label className="text-xs font-medium text-slate-700" htmlFor="ai-chat-quota">Câu hỏi / học viên / 24 giờ
        <input id="ai-chat-quota" type="number" min={1} max={1000} step={1} value={value}
          onChange={(event) => setValue(event.target.value)}
          className="mt-1 block w-36 rounded-md border border-slate-300 bg-white px-3 py-2 text-sm" />
      </label>
      <button type="submit" disabled={update.isPending}
        className="rounded-md bg-indigo-700 px-4 py-2 text-sm font-medium text-white disabled:opacity-50">
        {update.isPending ? 'Đang lưu...' : 'Lưu hạn mức'}
      </button>
      {update.isSuccess && <span className="text-xs text-emerald-700">Đã lưu.</span>}
    </form>}
    {validation && <p className="mt-2 text-xs text-rose-700">{validation}</p>}
    {update.isError && <p className="mt-2 text-xs text-rose-700">Không lưu được: {getApiErrorMessage(update.error)}</p>}
  </section>
}
