import { AuthShell } from '../components/AuthShell'
import { useState, type FormEvent } from 'react'
import { Link, Navigate, useLocation, useNavigate } from 'react-router-dom'
import { useAuth } from '../auth/AuthContext'
import { getApiErrorCode, getApiErrorMessage } from '../lib/apiClient'
import { Button } from '../components/ui/Button'
import { Input } from '../components/ui/Input'
import { Modal } from '../components/ui/Modal'

function homeFor(role: string) {
  if (role === 'ADMIN') return '/admin'
  if (role === 'INSTRUCTOR') return '/teacher'
  return '/student'
}

export function LoginPage() {
  const { user, login } = useAuth()
  const navigate = useNavigate()
  const location = useLocation()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [errorCode, setErrorCode] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)
  const [handoverOpen, setHandoverOpen] = useState(false)

  const fromLoc = (location.state as { from?: { pathname: string; search?: string; hash?: string } } | null)?.from
  const fromPath = fromLoc && fromLoc.pathname && fromLoc.pathname !== '/login'
    ? `${fromLoc.pathname}${fromLoc.search ?? ''}${fromLoc.hash ?? ''}`
    : null

  if (user) {
    return <Navigate to={fromPath ?? homeFor(user.role)} replace />
  }

  async function doLogin(confirmHandover: boolean) {
    setSubmitting(true)
    setError(null)
    setErrorCode(null)
    try {
      const me = await login(email, password, confirmHandover)
      setHandoverOpen(false)
      navigate(me.mustChangePassword ? '/change-password' : (fromPath ?? homeFor(me.role)), { replace: true })
    } catch (err) {
      const code = getApiErrorCode(err)
      setErrorCode(code)
      if (code === 'EXAM_LOCKED_OTHER_DEVICE') {
        setHandoverOpen(true)
      } else {
        setError(getApiErrorMessage(err))
      }
    } finally {
      setSubmitting(false)
    }
  }

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    void doLogin(false)
  }

  return (
    <AuthShell>
      <form onSubmit={handleSubmit} className="w-full max-w-sm rounded-2xl bg-white p-8 shadow-depth ring-1 ring-slate-200/70">
        <h1 className="mb-1 text-xl font-bold text-slate-900">OEP</h1>
        <p className="mb-6 text-sm text-slate-500">Đăng nhập để tiếp tục</p>

        <label htmlFor="login-email" className="mb-1 block text-sm font-medium text-slate-700">Email</label>
        <Input id="login-email" name="email" type="email" autoComplete="email" required value={email} onChange={(e) => setEmail(e.target.value)} className="mb-4" />

        <div className="mb-1 flex items-center justify-between">
          <label htmlFor="login-password" className="block text-sm font-medium text-slate-700">Mật khẩu</label>
          <Link to="/forgot-password" className="text-xs text-slate-500 hover:underline">
            Quên mật khẩu?
          </Link>
        </div>
        <Input
          id="login-password"
          name="password"
          type="password"
          autoComplete="current-password"
          required
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          className="mb-4"
        />

        {error && (
          <div className="mb-4 text-sm text-red-600">
            <p>{error}</p>
            {errorCode === 'EMAIL_NOT_VERIFIED' && (
              <Link to={`/verify-email?email=${encodeURIComponent(email.trim())}`} className="mt-1 inline-block font-medium text-indigo-600 hover:underline">
                Đi tới trang xác thực OTP →
              </Link>
            )}
            {errorCode === 'ACCOUNT_DORMANT' && (
              <Link to={`/reactivate-account?email=${encodeURIComponent(email.trim())}`} className="mt-1 inline-block font-medium text-indigo-600 hover:underline">
                Kích hoạt lại tài khoản qua OTP →
              </Link>
            )}
          </div>
        )}

        <Button type="submit" disabled={submitting} className="w-full">
          {submitting ? 'Đang đăng nhập...' : 'Đăng nhập'}
        </Button>

        <p className="mt-4 text-center text-sm text-slate-500">
          Chưa có tài khoản?{' '}
          <Link to="/register" className="font-medium text-slate-900 hover:underline">
            Đăng ký làm học sinh
          </Link>
        </p>
      </form>

      <Modal title="Đang làm bài thi trên thiết bị khác" open={handoverOpen} onClose={() => setHandoverOpen(false)}>
        <p className="mb-4 text-sm text-slate-600">
          Tài khoản của bạn hiện đang có phiên làm bài kiểm tra giới hạn thời gian trên một thiết bị khác.
          Nếu tiếp tục trên thiết bị này, phiên trên thiết bị cũ sẽ bị hủy và thao tác bàn giao sẽ được ghi nhật ký hệ thống.
        </p>
        <div className="flex justify-end gap-2">
          <Button type="button" variant="secondary" onClick={() => setHandoverOpen(false)}>
            Hủy bỏ
          </Button>
          <Button type="button" disabled={submitting} onClick={() => void doLogin(true)}>
            {submitting ? 'Đang chuyển phiên...' : 'Hủy phiên cũ & tiếp tục'}
          </Button>
        </div>
      </Modal>
    </AuthShell>
  )
}
