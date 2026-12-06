import { useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { apiClient, getApiErrorMessage } from '../lib/apiClient'
import type { AnnouncementResponse } from '../types/api'
import { Button } from './ui/Button'
import { Input } from './ui/Input'

/** Course announcements board; canPost is true for admin / assigned instructors (the API enforces it too). */
export function AnnouncementsPanel({ courseId, canPost }: { courseId: string; canPost: boolean }) {
  const queryClient = useQueryClient()
  const [title, setTitle] = useState('')
  const [content, setContent] = useState('')
  const [error, setError] = useState<string | null>(null)

  const query = useQuery({
    queryKey: ['announcements', courseId],
    queryFn: () => apiClient.get<AnnouncementResponse[]>(`/api/courses/${courseId}/announcements`).then((r) => r.data),
  })
  const post = useMutation({
    mutationFn: () => apiClient.post(`/api/courses/${courseId}/announcements`, { title, content }),
    onSuccess: () => {
      setTitle('')
      setContent('')
      setError(null)
      queryClient.invalidateQueries({ queryKey: ['announcements', courseId] })
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  function submit(e: FormEvent) {
    e.preventDefault()
    post.mutate()
  }

  return (
    <div className="space-y-4">
      {canPost && (
        <form onSubmit={submit} className="surface p-5 sm:p-6">
          <p className="mb-3 text-sm leading-6 text-slate-600">Thông báo sẽ hiện trong khóa học và gửi thông báo tới mọi học sinh đang học.</p>
          <Input required aria-label="Tiêu đề thông báo" placeholder="Tiêu đề" value={title} onChange={(e) => setTitle(e.target.value)} className="mb-2" />
          <textarea
            required
            aria-label="Nội dung thông báo"
            rows={3}
            placeholder="Nội dung thông báo"
            value={content}
            onChange={(e) => setContent(e.target.value)}
            className="mb-2 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500"
          />
          {error && <p className="mb-2 text-sm text-red-600">{error}</p>}
          <Button type="submit" size="sm" disabled={post.isPending}>{post.isPending ? 'Đang gửi...' : 'Đăng thông báo'}</Button>
        </form>
      )}
      {query.isLoading && <p role="status" className="surface p-6 text-sm text-slate-600">Đang tải thông báo...</p>}
      {query.isError && (
        <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 p-5 text-sm text-rose-800">
          Không thể tải thông báo: {getApiErrorMessage(query.error)}
          <Button type="button" variant="secondary" size="sm" className="mt-3 flex" onClick={() => void query.refetch()}>Thử lại</Button>
        </div>
      )}
      {query.data?.map((a) => (
        <div key={a.id} className="surface p-5 sm:p-6">
          <div className="font-semibold text-slate-900">{a.title}</div>
          <div className="mb-2 text-xs text-slate-600">
            {a.authorName} ({a.authorRole === 'ADMIN' ? 'Admin' : 'Giáo viên'}) · {new Date(a.createdAt).toLocaleString('vi-VN')}
          </div>
          <p className="whitespace-pre-wrap text-sm text-slate-700">{a.content}</p>
        </div>
      ))}
      {query.data?.length === 0 && <p className="rounded-xl border border-dashed border-slate-300 bg-white p-8 text-center text-sm text-slate-600">Chưa có thông báo nào.</p>}
    </div>
  )
}
