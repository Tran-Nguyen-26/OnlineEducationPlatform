import { useEffect, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import { useAuth } from '../../auth/AuthContext'
import type { DeviceSessionResponse, PrivacyRequestResponse, PrivacyRequestType, ProfileResponse } from '../../types/api'
import { Button } from '../../components/ui/Button'
import { Input } from '../../components/ui/Input'
import { Avatar } from '../../components/Avatar'
import { Badge } from '../../components/Badge'
import { Modal } from '../../components/ui/Modal'
import { NotificationPrefsCard } from '../../components/NotificationPrefsCard'

export function ProfilePage() {
  const { refreshMe, user, logout } = useAuth()
  const isStudent = user?.role === 'STUDENT'
  const queryClient = useQueryClient()
  const [avatarBusy, setAvatarBusy] = useState(false)

  const devicesQuery = useQuery({
    queryKey: ['my-devices'],
    queryFn: () => apiClient.get<DeviceSessionResponse[]>('/api/users/me/devices').then((r) => r.data),
  })
  const revokeDevice = useMutation({
    mutationFn: (tokenId: string) => apiClient.delete(`/api/users/me/devices/${tokenId}`),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['my-devices'] }),
  })

  const privacyQuery = useQuery({
    queryKey: ['my-privacy-requests'],
    queryFn: () => apiClient.get<PrivacyRequestResponse[]>('/api/users/me/privacy-requests').then((r) => r.data),
  })
  const [privacyModal, setPrivacyModal] = useState<PrivacyRequestType | null>(null)
  const [privacyPwd, setPrivacyPwd] = useState('')
  const [privacyReason, setPrivacyReason] = useState('')
  const [privacyErr, setPrivacyErr] = useState<string | null>(null)
  const submitPrivacy = useMutation({
    mutationFn: (type: PrivacyRequestType) =>
      apiClient.post<PrivacyRequestResponse>('/api/users/me/privacy-requests', {
        requestType: type,
        currentPassword: privacyPwd,
        reason: privacyReason || null,
      }).then((r) => r.data),
    onSuccess: (_res, type) => {
      setPrivacyModal(null)
      setPrivacyPwd('')
      setPrivacyReason('')
      setPrivacyErr(null)
      if (type === 'LOCK') {
        logout()
        return
      }
      queryClient.invalidateQueries({ queryKey: ['my-privacy-requests'] })
    },
    onError: (err) => setPrivacyErr(getApiErrorMessage(err)),
  })
  const cancelPrivacy = useMutation({
    mutationFn: (id: string) => apiClient.delete(`/api/users/me/privacy-requests/${id}`),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['my-privacy-requests'] }),
  })

  async function uploadAvatar(file: File) {
    setAvatarBusy(true)
    setMessage(null)
    try {
      const { data } = await apiClient.post<{ uploadUrl: string; objectKey: string }>('/api/users/me/avatar/upload-url', { fileName: file.name, mimeType: file.type, fileSize: file.size })
      const put = await fetch(data.uploadUrl, { method: 'PUT', headers: { 'Content-Type': file.type }, body: file })
      if (!put.ok) throw new Error('Tải ảnh lên thất bại')
      await apiClient.post('/api/users/me/avatar/confirm', { objectKey: data.objectKey })
      await queryClient.invalidateQueries({ queryKey: ['profile'] })
      setMessage({ ok: true, text: 'Đã cập nhật ảnh đại diện.' })
    } catch (err) {
      setMessage({ ok: false, text: getApiErrorMessage(err) })
    } finally {
      setAvatarBusy(false)
    }
  }

  async function removeAvatar() {
    await apiClient.delete('/api/users/me/avatar')
    await queryClient.invalidateQueries({ queryKey: ['profile'] })
  }
  const query = useQuery({
    queryKey: ['profile'],
    queryFn: () => apiClient.get<ProfileResponse>('/api/users/me/profile').then((r) => r.data),
  })
  const [fullName, setFullName] = useState('')
  const [phone, setPhone] = useState('')
  const [dob, setDob] = useState('')
  const [organization, setOrganization] = useState('')
  const [bio, setBio] = useState('')
  const [message, setMessage] = useState<{ ok: boolean; text: string } | null>(null)

  useEffect(() => {
    const p = query.data
    if (!p) return
    setFullName(p.fullName ?? '')
    setPhone(p.phone ?? '')
    setDob(p.dateOfBirth ?? '')
    setOrganization(p.organization ?? '')
    setBio(p.bio ?? '')
  }, [query.data])

  const save = useMutation({
    mutationFn: () =>
      apiClient.patch('/api/users/me/profile', {
        fullName,
        phone: phone || null,
        dateOfBirth: dob || null,
        organization: organization || null,
        bio: bio || null,
      }),
    onSuccess: async () => {
      await refreshMe()
      setMessage({ ok: true, text: 'Đã lưu thông tin.' })
    },
    onError: (err) => setMessage({ ok: false, text: getApiErrorMessage(err) }),
  })

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    setMessage(null)
    save.mutate()
  }

  return (
    <div className="mx-auto w-full max-w-4xl">
      {isStudent && <p className="mb-1 text-xs font-bold tracking-[0.12em] text-indigo-700 uppercase">Tài khoản</p>}
      <h1 className={isStudent ? 'mb-5 text-3xl font-extrabold tracking-tight text-slate-950' : 'mb-4 text-2xl font-extrabold tracking-tight text-slate-900'}>Hồ sơ cá nhân</h1>
      <div className={isStudent ? 'mb-5 flex flex-wrap items-center gap-4 rounded-2xl border border-indigo-100 bg-white p-4 shadow-sm sm:p-5' : 'mb-5 flex flex-wrap items-center gap-4 rounded-xl border border-slate-200 bg-white p-4 sm:p-5'}>
        <Avatar size={72} name={user?.fullName} />
        <div className="min-w-0 flex-1">
          <div className="mb-2 text-sm font-medium text-slate-800">Ảnh đại diện</div>
          <div className="flex flex-wrap items-center gap-3">
            <label className={isStudent ? 'inline-flex min-h-11 cursor-pointer items-center rounded-xl bg-indigo-50 px-3 text-sm font-semibold text-indigo-900 hover:bg-indigo-100 focus-within:outline-2 focus-within:outline-offset-2 focus-within:outline-indigo-600' : 'inline-flex h-8 cursor-pointer items-center rounded-md bg-slate-100 px-3 text-sm font-medium text-slate-900 hover:bg-slate-200'}>
              {avatarBusy ? 'Đang tải lên...' : 'Chọn ảnh'}
              <input type="file" accept="image/png,image/jpeg,image/webp,image/gif" className="hidden" disabled={avatarBusy}
                onChange={(e) => { const f = e.target.files?.[0]; if (f) uploadAvatar(f); e.target.value = '' }} />
            </label>
            {query.data?.avatarUrl && <button type="button" className={isStudent ? 'min-h-11 px-2 text-sm text-red-700 hover:underline focus-visible:outline-2 focus-visible:outline-indigo-600' : 'text-sm text-red-600 hover:underline'} onClick={removeAvatar}>Xóa ảnh</button>}
          </div>
          <p className="mt-1 text-xs text-slate-400">PNG, JPG, WEBP hoặc GIF, tối đa 2MB.</p>
        </div>
      </div>
      <form onSubmit={handleSubmit} className={isStudent ? 'grid grid-cols-1 gap-x-6 gap-y-4 rounded-2xl border border-indigo-100 bg-white p-4 shadow-sm sm:grid-cols-2 sm:p-6' : 'grid grid-cols-1 gap-x-6 gap-y-4 rounded-xl border border-slate-200 bg-white p-4 sm:grid-cols-2 sm:p-6'}>
        <div className="sm:col-span-2">
          <label className="mb-1 block text-sm font-medium text-slate-700">Email (không đổi được)</label>
          <Input value={query.data?.email ?? ''} disabled />
        </div>
        <div>
          <label className="mb-1 block text-sm font-medium text-slate-700">Họ và tên</label>
          <Input required value={fullName} onChange={(e) => setFullName(e.target.value)} />
        </div>
        <div>
          <label className="mb-1 block text-sm font-medium text-slate-700">Số điện thoại</label>
          <Input value={phone} onChange={(e) => setPhone(e.target.value)} />
        </div>
        <div>
          <label className="mb-1 block text-sm font-medium text-slate-700">Ngày sinh</label>
          <Input type="date" value={dob} onChange={(e) => setDob(e.target.value)} />
        </div>
        <div>
          <label className="mb-1 block text-sm font-medium text-slate-700">Trường / đơn vị</label>
          <Input value={organization} onChange={(e) => setOrganization(e.target.value)} />
        </div>
        <div className="sm:col-span-2">
          <label className="mb-1 block text-sm font-medium text-slate-700">Giới thiệu</label>
          <textarea value={bio} onChange={(e) => setBio(e.target.value)} rows={3} className={isStudent ? 'w-full rounded-xl border border-slate-300 px-3 py-2 text-sm outline-none focus:border-indigo-500 focus:ring-2 focus:ring-indigo-100' : 'w-full rounded-md border border-slate-300 px-3 py-2 text-sm'} />
        </div>
        {message && <p className={`text-sm sm:col-span-2 ${message.ok ? 'text-green-700' : 'text-red-600'}`}>{message.text}</p>}
        <div className="flex flex-wrap items-center justify-between gap-3 sm:col-span-2">
          <Button type="submit" disabled={save.isPending}>{save.isPending ? 'Đang lưu...' : 'Lưu thay đổi'}</Button>
          <Link to="/change-password" className="text-sm text-blue-600 hover:underline">Đổi mật khẩu</Link>
        </div>
      </form>
      <div className="surface mt-6 p-5">
        <h2 className="font-bold text-slate-900">Dữ liệu cá nhân của tôi</h2>
        <p className="mt-1 text-sm text-slate-500">Tải về toàn bộ dữ liệu nền tảng đang lưu về bạn (hồ sơ, đăng ký, tiến độ, bài làm, thông báo) dưới dạng JSON.</p>
        <Button className="mt-3" variant="secondary" onClick={async () => {
          const { data } = await apiClient.get('/api/users/me/export')
          const url = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' }))
          const a = document.createElement('a'); a.href = url; a.download = 'oep-du-lieu-cua-toi.json'; a.click(); URL.revokeObjectURL(url)
        }}>Tải dữ liệu của tôi</Button>
      </div>

      <div className="surface mt-6 p-5">
        <h2 className="font-bold text-slate-900">Thiết bị đang đăng nhập (tối đa 3)</h2>
        <p className="mt-1 text-sm text-slate-500">Khi đăng nhập trên thiết bị thứ 4, phiên cũ nhất sẽ tự động bị thu hồi.</p>
        <div className="mt-3 divide-y divide-slate-100">
          {devicesQuery.data?.map((d) => (
            <div key={d.id} className="flex items-center justify-between py-2.5 text-sm">
              <div>
                <div className="font-medium text-slate-800">
                  {d.deviceInfo || d.deviceId || 'Thiết bị Web'}{' '}
                  {d.current && <span className="ml-1 rounded-full bg-emerald-100 px-2 py-0.5 text-[10px] font-semibold text-emerald-700">Thiết bị này</span>}
                </div>
                <div className="text-xs text-slate-400">
                  IP: {d.ipAddress ?? '—'} · Hoạt động gần nhất: {new Date(d.lastUsedAt).toLocaleString('vi-VN')}
                </div>
              </div>
              {!d.current && (
                <Button
                  size="sm"
                  variant="secondary"
                  disabled={revokeDevice.isPending}
                  onClick={() => revokeDevice.mutate(d.id)}
                >
                  Đăng xuất từ xa
                </Button>
              )}
            </div>
          ))}
          {devicesQuery.data?.length === 0 && <p className="py-2 text-sm text-slate-400">Chưa có phiên hoạt động.</p>}
        </div>
      </div>

      {!user?.isRootAdmin && (
        <div className="surface mt-6 p-5">
          <h2 className="font-bold text-slate-900">Quyền riêng tư & Khóa/Xóa tài khoản</h2>
          <p className="mt-1 text-sm text-slate-500">
            Theo Luật Bảo vệ Dữ liệu Cá nhân 91/2025, bạn có thể tạm khóa tài khoản ngay lập tức hoặc gửi yêu cầu xóa/ẩn danh hóa dữ liệu cá nhân (hồ sơ học vụ & chứng chỉ được lưu giữ theo quy định).
          </p>
          <div className="mt-3 flex flex-wrap gap-2">
            <Button
              variant="secondary"
              onClick={() => { setPrivacyErr(null); setPrivacyPwd(''); setPrivacyReason(''); setPrivacyModal('LOCK') }}
            >
              Tự khóa tài khoản
            </Button>
            <Button
              variant="danger"
              onClick={() => { setPrivacyErr(null); setPrivacyPwd(''); setPrivacyReason(''); setPrivacyModal('DELETE') }}
            >
              Yêu cầu xóa dữ liệu
            </Button>
          </div>

          {(privacyQuery.data?.length ?? 0) > 0 && (
            <div className="mt-4 space-y-2 border-t border-slate-100 pt-3">
              {privacyQuery.data?.map((req) => (
                <div key={req.id} className="flex items-center justify-between text-xs text-slate-600">
                  <div>
                    <span className="font-semibold">{req.requestType === 'LOCK' ? 'Khóa tài khoản' : 'Xóa dữ liệu'}</span> ·{' '}
                    <Badge status={req.status} /> · {new Date(req.requestedAt).toLocaleString('vi-VN')}
                    {req.adminNote && <div className="text-slate-400">Ghi chú: {req.adminNote}</div>}
                  </div>
                  {req.status === 'PENDING' && (
                    <button
                      type="button"
                      onClick={() => cancelPrivacy.mutate(req.id)}
                      className="text-red-600 hover:underline"
                    >
                      Hủy yêu cầu
                    </button>
                  )}
                </div>
              ))}
            </div>
          )}
        </div>
      )}

      <Modal
        title={privacyModal === 'LOCK' ? 'Xác nhận tự khóa tài khoản' : 'Gửi yêu cầu xóa dữ liệu cá nhân'}
        open={privacyModal !== null}
        onClose={() => setPrivacyModal(null)}
      >
        <form
          onSubmit={(e) => {
            e.preventDefault()
            if (privacyModal) submitPrivacy.mutate(privacyModal)
          }}
        >
          <p className="mb-3 text-sm text-slate-600">
            {privacyModal === 'LOCK'
              ? 'Tài khoản sẽ bị vô hiệu hóa ngay lập tức và đăng xuất khỏi mọi thiết bị. Liên hệ Quản trị viên để mở khóa lại.'
              : 'Yêu cầu sẽ được gửi tới Quản trị viên phê duyệt để ẩn danh hóa thông tin cá nhân và xóa nhật ký hành vi xem video.'}
          </p>
          <label className="mb-1 block text-sm font-medium text-slate-700">Mật khẩu hiện tại</label>
          <Input type="password" required value={privacyPwd} onChange={(e) => setPrivacyPwd(e.target.value)} className="mb-3" />
          <label className="mb-1 block text-sm font-medium text-slate-700">Lý do (tùy chọn)</label>
          <textarea
            rows={2}
            value={privacyReason}
            onChange={(e) => setPrivacyReason(e.target.value)}
            className="mb-3 w-full rounded-md border border-slate-300 px-3 py-2 text-sm"
          />
          {privacyErr && <p className="mb-3 text-sm text-red-600">{privacyErr}</p>}
          <div className="flex justify-end gap-2">
            <Button type="button" variant="secondary" onClick={() => setPrivacyModal(null)}>Hủy</Button>
            <Button type="submit" variant={privacyModal === 'DELETE' ? 'danger' : 'primary'} disabled={submitPrivacy.isPending}>
              {submitPrivacy.isPending ? 'Đang xử lý...' : 'Xác nhận'}
            </Button>
          </div>
        </form>
      </Modal>

      <NotificationPrefsCard />
    </div>
  )
}
