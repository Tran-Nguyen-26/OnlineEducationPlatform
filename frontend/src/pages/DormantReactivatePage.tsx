import { useState, type FormEvent } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { AuthShell } from '../components/AuthShell'
import { useAuth } from '../auth/AuthContext'
import { apiClient, getApiErrorMessage } from '../lib/apiClient'
import type { AuthResponse } from '../types/api'
import { Button } from '../components/ui/Button'
import { Input } from '../components/ui/Input'

export function DormantReactivatePage() {
  const [params] = useSearchParams()
  const navigate = useNavigate()
  const { completeAuth } = useAuth()
  const [email, setEmail] = useState(params.get('email') ?? '')
  const [otp, setOtp] = useState('')
  const [sent, setSent] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [info, setInfo] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  async function requestOtp() {
    if (!email.trim()) {
      setError('Vui lòng nhập email tài khoản.')
      return
    }
    setBusy(true)
    setError(null)
    setInfo(null)
    try {
      await apiClient.post('/api/auth/dormant/request-otp', { email: email.trim() })
      setSent(true)
      setInfo('Nếu tài khoản đang ở trạng thái ngủ đông, mã OTP khôi phục đã được gửi tới email gốc của bạn.')
    } catch (err) {
      setError(getApiErrorMessage(err))
    } finally {
      setBusy(false)
    }
  }

  async function handleReactivate(e: FormEvent) {
    e.preventDefault()
    setBusy(true)
    setError(null)
    try {
      const { data } = await apiClient.post<AuthResponse>('/api/auth/dormant/reactivate', {
        email: email.trim(),
        otp: otp.trim(),
      })
      const me = await completeAuth(data)
      navigate(me.role === 'ADMIN' ? '/admin' : me.role === 'INSTRUCTOR' ? '/teacher' : '/student', { replace: true })
    } catch (err) {
      setError(getApiErrorMessage(err))
    } finally {
      setBusy(false)
    }
  }

  return (
    <AuthShell>
      <form onSubmit={handleReactivate} className="w-full max-w-sm rounded-2xl bg-white p-8 shadow-depth ring-1 ring-slate-200/70">
        <h1 className="mb-1 text-xl font-bold text-slate-900">Kích hoạt lại tài khoản</h1>
        <p className="mb-5 text-sm text-slate-500">Tài khoản không hoạt động trên 24 tháng cần xác thực OTP qua email gốc.</p>

        <label className="mb-1 block text-sm font-medium text-slate-700">Email</label>
        <div className="mb-4 flex gap-2">
          <Input type="email" required value={email} onChange={(e) => setEmail(e.target.value)} />
          <Button type="button" variant="secondary" disabled={busy} onClick={requestOtp}>
            Gửi OTP
          </Button>
        </div>

        {(sent || otp) && (
          <>
            <label className="mb-1 block text-sm font-medium text-slate-700">Mã OTP</label>
            <Input
              required
              minLength={6}
              maxLength={12}
              placeholder="123456"
              value={otp}
              onChange={(e) => setOtp(e.target.value)}
              className="mb-4 font-mono tracking-widest"
            />
          </>
        )}

        {info && <p className="mb-3 text-sm text-emerald-700">{info}</p>}
        {error && <p className="mb-3 text-sm text-red-600">{error}</p>}

        <Button type="submit" disabled={busy || !otp.trim()} className="w-full">
          {busy ? 'Đang kích hoạt...' : 'Xác thực & kích hoạt lại'}
        </Button>

        <p className="mt-4 text-center text-xs text-slate-500">
          <Link to="/login" className="hover:underline">Quay lại đăng nhập</Link>
        </p>
      </form>
    </AuthShell>
  )
}
