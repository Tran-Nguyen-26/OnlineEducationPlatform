import { Pager, usePaged } from '../../components/Pager'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router-dom'
import { apiClient } from '../../lib/apiClient'
import type { NotificationResponse } from '../../types/api'
import { useAuth } from '../../auth/AuthContext'
import { Button } from '../../components/ui/Button'

export function NotificationsPage() {
  const navigate = useNavigate()
  const { user } = useAuth()
  const isStudent = user?.role === 'STUDENT'
  const base = user?.role === 'ADMIN' ? '/admin/courses' : user?.role === 'INSTRUCTOR' ? '/teacher/courses' : '/student/courses'
  const queryClient = useQueryClient()
  const query = useQuery({
    queryKey: ['notifications'],
    queryFn: () => apiClient.get<NotificationResponse[]>('/api/notifications').then((r) => r.data),
  })
  const refresh = () => queryClient.invalidateQueries({ queryKey: ['notifications'] })
  const markRead = useMutation({ mutationFn: (id: string) => apiClient.patch(`/api/notifications/${id}/read`), onSuccess: refresh })
  const markAll = useMutation({ mutationFn: () => apiClient.patch('/api/notifications/read-all'), onSuccess: refresh })
  const allRows = query.data ?? []
  const pg = usePaged(allRows, 20)
  const rows = pg.slice

  return (
    <div className={isStudent ? 'mx-auto max-w-4xl' : ''}>
      <div className="mb-4 flex flex-wrap items-end justify-between gap-3">
        <div>{isStudent && <p className="mb-1 text-xs font-bold tracking-[0.12em] text-indigo-700 uppercase">Cập nhật mới nhất</p>}<h1 className={isStudent ? 'text-3xl font-extrabold tracking-tight text-slate-950' : 'text-2xl font-extrabold tracking-tight text-slate-900'}>Thông báo</h1></div>
        <Button size="sm" variant="secondary" onClick={() => markAll.mutate()} disabled={!allRows.some((n) => !n.read)}>
          Đánh dấu tất cả đã đọc
        </Button>
      </div>
      {query.isLoading && <div className="mb-3 animate-pulse rounded-2xl bg-white p-5 text-sm text-slate-500">Đang tải thông báo…</div>}
      {query.isError && <div className="mb-3 rounded-2xl border border-rose-200 bg-rose-50 p-4 text-sm text-rose-800">Không thể tải thông báo.</div>}
      <div className={isStudent ? 'divide-y divide-indigo-50 overflow-hidden rounded-2xl border border-indigo-100 bg-white shadow-sm' : 'divide-y divide-slate-100 rounded-lg border border-slate-200 bg-white'}>
        {rows.map((n) => (
          <button
            key={n.id}
            className={isStudent ? `block min-h-20 w-full px-4 py-4 text-left transition hover:bg-indigo-50 focus-visible:outline-2 focus-visible:outline-indigo-600 ${n.read ? '' : 'bg-indigo-50/60'}` : `block w-full px-4 py-3 text-left hover:bg-slate-50 ${n.read ? '' : 'bg-blue-50/50'}`}
            onClick={() => {
              if (!n.read) markRead.mutate(n.id)
              if (n.targetType === 'COURSE' && n.targetId) navigate(`${base}/${n.targetId}`)
            }}
          >
            <div className={isStudent ? 'text-sm font-semibold text-slate-950' : 'text-sm font-medium text-slate-900'}>{n.title}</div>
            <div className={isStudent ? 'mt-0.5 text-sm text-slate-600' : 'text-sm text-slate-600'}>{n.message}</div>
            <div className="mt-1 text-xs text-slate-400">{new Date(n.createdAt).toLocaleString('vi-VN')}</div>
          </button>
        ))}
        {!query.isLoading && !query.isError && rows.length === 0 && <p className="px-4 py-8 text-center text-sm text-slate-500">Chưa có thông báo nào.</p>}
      </div>
      <Pager page={pg.page} pages={pg.pages} total={pg.total} setPage={pg.setPage} label="thông báo" />
    </div>
  )
}
