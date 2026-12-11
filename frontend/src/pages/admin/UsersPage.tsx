import { useEffect, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { Ban, CircleCheck, KeyRound, Plus, Search } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import type { AccountStatus, AdminUserResponse, CreateTeacherResponse, PageResponse, ResetLinkResponse, UserRole } from '../../types/api'
import { useAuth } from '../../auth/AuthContext'
import { Button } from '../../components/ui/Button'
import { Input } from '../../components/ui/Input'
import { Badge } from '../../components/Badge'
import { Modal } from '../../components/ui/Modal'
import { Tooltip } from '../../components/ui/Tooltip'

const PAGE_SIZE = 15
const ROLE_LABEL: Record<UserRole, string> = { ADMIN: 'Admin', INSTRUCTOR: 'Giáo viên', STUDENT: 'Học sinh' }

export function UsersPage() {
  const { user: currentUser } = useAuth()
  const queryClient = useQueryClient()
  const [q, setQ] = useState('')
  const [debouncedQ, setDebouncedQ] = useState('')
  const [role, setRole] = useState<UserRole | ''>('')
  const [status, setStatus] = useState<AccountStatus | ''>('')
  const [page, setPage] = useState(0)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    const t = setTimeout(() => {
      setDebouncedQ(q)
      setPage(0)
    }, 300)
    return () => clearTimeout(t)
  }, [q])

  const params = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) })
  if (debouncedQ.trim()) params.set('q', debouncedQ.trim())
  if (role) params.set('role', role)
  if (status) params.set('status', status)

  const usersQuery = useQuery({
    queryKey: ['users', 'search', debouncedQ, role, status, page],
    queryFn: () => apiClient.get<PageResponse<AdminUserResponse>>(`/api/admin/users/search?${params.toString()}`).then((r) => r.data),
  })
  const result = usersQuery.data

  const toggleStatusMutation = useMutation({
    mutationFn: ({ id, newStatus }: { id: string; newStatus: AccountStatus }) =>
      apiClient.patch(`/api/admin/users/${id}/status`, { status: newStatus }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['users'] })
      setError(null)
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  const [resetLink, setResetLink] = useState<{ user: AdminUserResponse; link: ResetLinkResponse } | null>(null)
  const resetLinkMutation = useMutation({
    mutationFn: (target: AdminUserResponse) =>
      apiClient.post<ResetLinkResponse>(`/api/admin/users/${target.id}/reset-password-link`).then((r) => ({ user: target, link: r.data })),
    onSuccess: (res) => {
      setResetLink(res)
      setError(null)
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })
  const resetUrl = resetLink ? `${window.location.origin}/reset-password?token=${resetLink.link.token}` : ''

  const [createOpen, setCreateOpen] = useState(false)
  const [createRole, setCreateRole] = useState<'STUDENT' | 'ADMIN'>('STUDENT')
  const [email, setEmail] = useState('')
  const [fullName, setFullName] = useState('')
  const [createError, setCreateError] = useState<string | null>(null)
  const [created, setCreated] = useState<CreateTeacherResponse | null>(null)
  const createAccount = useMutation({
    mutationFn: () =>
      apiClient
        .post<CreateTeacherResponse>(createRole === 'ADMIN' ? '/api/admin/admins' : '/api/admin/students', { email, fullName })
        .then((r) => r.data),
    onSuccess: (res) => {
      setCreated(res)
      queryClient.invalidateQueries({ queryKey: ['users'] })
    },
    onError: (err) => setCreateError(getApiErrorMessage(err)),
  })
  function submitCreate(e: FormEvent) {
    e.preventDefault()
    createAccount.mutate()
  }

  return (
    <div>
      <div className="mb-6 flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-2xl font-extrabold tracking-tight text-slate-900">Người dùng</h1>
        <div className="flex gap-2">
          {currentUser?.isRootAdmin && (
            <Button
              variant="secondary"
              onClick={() => {
                setCreateRole('ADMIN')
                setEmail('')
                setFullName('')
                setCreateError(null)
                setCreated(null)
                setCreateOpen(true)
              }}
            >
              <Plus size={16} /> Thêm Quản trị viên
            </Button>
          )}
          <Button
            onClick={() => {
              setCreateRole('STUDENT')
              setEmail('')
              setFullName('')
              setCreateError(null)
              setCreated(null)
              setCreateOpen(true)
            }}
          >
            <Plus size={16} /> Thêm học sinh
          </Button>
        </div>
      </div>

      <div className="mb-4 flex flex-col gap-3 lg:flex-row lg:items-center">
        <div className="relative min-w-0 flex-1">
          <Search size={17} aria-hidden="true" className="pointer-events-none absolute top-1/2 left-3 -translate-y-1/2 text-slate-400" />
          <input
            value={q}
            onChange={(e) => setQ(e.target.value)}
            placeholder="Tìm theo họ tên hoặc email..."
            aria-label="Tìm người dùng"
            className="h-10 w-full rounded-lg border border-slate-300 bg-white pr-3 pl-10 text-sm outline-none transition focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/15"
          />
        </div>
        <div className="grid grid-cols-2 gap-3 sm:flex">
          <select
            value={role}
            onChange={(e) => { setRole(e.target.value as UserRole | ''); setPage(0) }}
            aria-label="Lọc theo vai trò"
            className="h-10 min-w-0 rounded-lg border border-slate-300 bg-white px-3 text-sm outline-none focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/15 sm:min-w-40"
          >
            <option value="">Tất cả vai trò</option>
            {(Object.keys(ROLE_LABEL) as UserRole[]).map((r) => <option key={r} value={r}>{ROLE_LABEL[r]}</option>)}
          </select>
          <select
            value={status}
            onChange={(e) => { setStatus(e.target.value as AccountStatus | ''); setPage(0) }}
            aria-label="Lọc theo trạng thái"
            className="h-10 min-w-0 rounded-lg border border-slate-300 bg-white px-3 text-sm outline-none focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/15 sm:min-w-44"
          >
            <option value="">Tất cả trạng thái</option>
            <option value="PENDING_VERIFICATION">Chờ xác thực</option>
            <option value="ACTIVE">Đang hoạt động</option>
            <option value="DORMANT">Ngủ đông</option>
            <option value="DISABLED">Tạm ngưng</option>
          </select>
        </div>
      </div>

      {error && <p className="mb-4 text-sm text-red-600">{error}</p>}

      <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-sm">
        <table className="w-full min-w-[760px] table-fixed text-left text-sm">
          <colgroup>
            <col className="w-[36%]" />
            <col className="w-[14%]" />
            <col className="w-[19%]" />
            <col className="w-[16%]" />
            <col className="w-[15%]" />
          </colgroup>
          <thead className="bg-slate-50 text-xs font-semibold tracking-wide text-slate-500 uppercase">
            <tr>
              <th className="px-5 py-3">Người dùng</th>
              <th className="px-4 py-3">Vai trò</th>
              <th className="px-4 py-3">Trạng thái</th>
              <th className="px-4 py-3">Ngày tạo</th>
              <th className="px-4 py-3 text-right">Thao tác</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {usersQuery.isLoading && (
              <tr><td className="px-5 py-6 text-slate-400" colSpan={5}>Đang tải...</td></tr>
            )}
            {result?.items.map((user) => (
              <tr key={user.id} className="transition-colors hover:bg-slate-50/70">
                <td className="px-5 py-3">
                  <div className="flex min-w-0 items-center gap-3">
                    <span aria-hidden="true" className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-indigo-50 text-sm font-semibold text-indigo-700">
                      {(user.fullName ?? user.email).trim().charAt(0).toUpperCase()}
                    </span>
                    <div className="min-w-0">
                      <div className="flex items-center gap-1.5">
                        <Tooltip content={user.fullName ?? user.email} wrapperClassName="inline-flex min-w-0">
                          <Link to={`/admin/users/${user.id}`} className="truncate font-semibold text-slate-900 hover:text-indigo-600 hover:underline">
                            {user.fullName ?? user.email}
                          </Link>
                        </Tooltip>
                        {user.isRootAdmin && (
                          <span className="shrink-0 rounded-full bg-indigo-100 px-2 py-0.5 text-[10px] font-semibold text-indigo-700">
                            Root Admin
                          </span>
                        )}
                      </div>
                      {user.fullName && (
                        <Tooltip content={user.email} wrapperClassName="mt-0.5 block min-w-0">
                          <span className="block truncate text-xs text-slate-500">{user.email}</span>
                        </Tooltip>
                      )}
                    </div>
                  </div>
                </td>
                <td className="px-4 py-3 text-slate-600">{ROLE_LABEL[user.role]}</td>
                <td className="whitespace-nowrap px-4 py-3"><Badge status={user.accountStatus} /></td>
                <td className="px-4 py-3 whitespace-nowrap text-slate-500">
                  <time dateTime={user.createdAt}>{new Date(user.createdAt).toLocaleDateString('vi-VN')}</time>
                </td>
                <td className="px-4 py-3">
                  <div className="flex items-center justify-end gap-1">
                    <Tooltip content="Tạo link đặt lại mật khẩu">
                    <button
                      type="button"
                      aria-label={`Tạo link đặt lại mật khẩu cho ${user.fullName ?? user.email}`}
                      disabled={resetLinkMutation.isPending}
                      onClick={() => resetLinkMutation.mutate(user)}
                      className="inline-flex h-9 w-9 items-center justify-center rounded-lg border border-slate-200 text-indigo-600 transition hover:border-indigo-200 hover:bg-indigo-50 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500 disabled:cursor-not-allowed disabled:opacity-50"
                    >
                      <KeyRound size={17} aria-hidden="true" />
                    </button>
                    </Tooltip>
                    {user.id !== currentUser?.id && !user.isRootAdmin && user.accountStatus !== 'PENDING_VERIFICATION' && (user.role !== 'ADMIN' || currentUser?.isRootAdmin) && (
                      <Tooltip content={user.accountStatus === 'ACTIVE' ? 'Tạm ngưng' : 'Kích hoạt lại'}>
                      <button
                        type="button"
                        aria-label={`${user.accountStatus === 'ACTIVE' ? 'Tạm ngưng' : 'Kích hoạt lại'} ${user.fullName ?? user.email}`}
                        disabled={toggleStatusMutation.isPending}
                        onClick={() => toggleStatusMutation.mutate({ id: user.id, newStatus: user.accountStatus === 'ACTIVE' ? 'DISABLED' : 'ACTIVE' })}
                        className={`inline-flex h-9 w-9 items-center justify-center rounded-lg border border-slate-200 transition focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500 disabled:cursor-not-allowed disabled:opacity-50 ${user.accountStatus === 'ACTIVE' ? 'text-rose-600 hover:border-rose-200 hover:bg-rose-50' : 'text-emerald-600 hover:border-emerald-200 hover:bg-emerald-50'}`}
                      >
                        {user.accountStatus === 'ACTIVE' ? <Ban size={17} aria-hidden="true" /> : <CircleCheck size={17} aria-hidden="true" />}
                      </button>
                      </Tooltip>
                    )}
                  </div>
                </td>
              </tr>
            ))}
            {result?.items.length === 0 && (
              <tr><td className="px-5 py-6 text-slate-400" colSpan={5}>Không có người dùng nào khớp bộ lọc.</td></tr>
            )}
          </tbody>
        </table>
      </div>

      {result && result.totalPages > 0 && (
        <div className="mt-3 flex items-center justify-between text-sm text-slate-500">
          <span>{result.total} người dùng · trang {result.page + 1}/{result.totalPages}</span>
          <div className="flex gap-2">
            <Button size="sm" variant="secondary" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>Trước</Button>
            <Button size="sm" variant="secondary" disabled={page + 1 >= result.totalPages} onClick={() => setPage((p) => p + 1)}>Sau</Button>
          </div>
        </div>
      )}

      <Modal title="Link đặt lại mật khẩu" open={resetLink !== null} onClose={() => setResetLink(null)}>
        <p className="mb-3 text-sm text-slate-600">
          Gửi link này cho <strong>{resetLink?.user.fullName ?? resetLink?.user.email}</strong>. Link có hiệu lực tới{' '}
          {resetLink && new Date(resetLink.link.expiresAt).toLocaleString('vi-VN')} và chỉ dùng được một lần.
        </p>
        <div className="mb-4 break-all rounded-md border border-slate-200 bg-slate-50 p-3 text-xs text-slate-700">{resetUrl}</div>
        <div className="flex justify-end gap-2">
          <Button variant="secondary" onClick={() => { navigator.clipboard?.writeText(resetUrl).catch(() => {}) }}>Sao chép link</Button>
          <Button onClick={() => setResetLink(null)}>Đóng</Button>
        </div>
      </Modal>

      <Modal title={createRole === 'ADMIN' ? 'Thêm Quản trị viên' : 'Thêm học sinh'} open={createOpen} onClose={() => setCreateOpen(false)}>
        {created ? (
          <div>
            <p className="mb-3 text-sm text-slate-600">
              Đã tạo tài khoản cho <strong>{created.fullName}</strong> ({created.email}). Mật khẩu tạm chỉ hiện một lần — hãy gửi cho người dùng; bắt buộc đổi mật khẩu ở lần đăng nhập đầu.
            </p>
            <div className="mb-4 rounded-md border border-slate-200 bg-slate-50 p-3 font-mono text-sm">{created.temporaryPassword}</div>
            <div className="flex justify-end"><Button onClick={() => setCreateOpen(false)}>Đóng</Button></div>
          </div>
        ) : (
          <form onSubmit={submitCreate}>
            <label className="mb-1 block text-sm font-medium text-slate-700">Họ và tên</label>
            <Input required value={fullName} onChange={(e) => setFullName(e.target.value)} className="mb-4" />
            <label className="mb-1 block text-sm font-medium text-slate-700">Email</label>
            <Input required type="email" value={email} onChange={(e) => setEmail(e.target.value)} className="mb-4" />
            {createError && <p className="mb-4 text-sm text-red-600">{createError}</p>}
            <div className="flex justify-end gap-2">
              <Button type="button" variant="secondary" onClick={() => setCreateOpen(false)}>Hủy</Button>
              <Button type="submit" disabled={createAccount.isPending}>{createAccount.isPending ? 'Đang tạo...' : 'Tạo tài khoản'}</Button>
            </div>
          </form>
        )}
      </Modal>
    </div>
  )
}
