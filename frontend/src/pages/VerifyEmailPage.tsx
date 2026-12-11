import { useEffect, useState, type FormEvent } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { AuthShell } from '../components/AuthShell'
import { useAuth } from '../auth/AuthContext'
import { apiClient, getApiErrorMessage } from '../lib/apiClient'
import type { AuthResponse } from '../types/api'
import { Button } from '../components/ui/Button'
import { Input } from '../components/ui/Input'

export function VerifyEmailPage() {
  const [params] = useSearchParams()
  const navigate = useNavigate()
  const { completeAuth } = useAuth()
  const tokenFromUrl = params.get('token') ?? ''
  const [email, setEmail] = useState(params.get('email') ?? '')
  const [otp, setOtp] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [info, setInfo] = useState<string | null>(
    params.get('email') ? 'Mã OTP 6 chữ số đã được gửi tới email của bạn (hiệu lực 15 phút).' : null,
  )
  const [submitting, setSubmitting] = useState(false)
  const [cooldown, setCooldown] = useState(0)

  useEffect(() => {
    if (!tokenFromUrl) return
    let cancelled = false
    setSubmitting(true)
    apiClient
      .post<AuthResponse>('/api/auth/verify-email', { token: tokenFromUrl })
      .then(async ({ data }) => {
        if (cancelled) return
        await completeAuth(data)
        navigate('/student', { replace: true })
      })
      .catch((err) => {
        if (!cancelled) setError(getApiErrorMessage(err))
      })
      .finally(() => {
        if (!cancelled) setSubmitting(false)
      })
    return () => {
      cancelled = true
    }
  }, [completeAuth, navigate, tokenFromUrl])

  useEffect(() => {
    if (cooldown <= 0) return
    const t = window.setTimeout(() => setCooldown((c) => Math.max(0, c - 1)), 1000)
    return () => window.clearTimeout(t)
  }, [cooldown])

  async function handleSubmit(e: FormEvent) {
    e.preventDefault()
    setSubmitting(true)
    setError(null)
    try {
      const { data } = await apiClient.post<AuthResponse>('/api/auth/verify-email', {
        email: email.trim(),
        otp: otp.trim(),
      })
      await completeAuth(data)
      navigate('/student', { replace: true })
    } catch (err) {
      setError(getApiErrorMessage(err))
    } finally {
      setSubmitting(false)
    }
  }

  async function handleResend() {
    if (!email.trim()) {
      setError('Vui lòng nhập email trước khi gửi lại mã.')
      return
    }
    setError(null)
    setInfo(null)
    try {
      await apiClient.post('/api/auth/resend-verification', { email: email.trim() })
      setCooldown(60)
      setInfo('Nếu tài khoản chưa xác thực, mã OTP mới đã được gửi tới email của bạn.')
    } catch (err) {
      setError(getApiErrorMessage(err))
    }
  }

  return (
    <AuthShell>
      <form onSubmit={handleSubmit} className="w-full max-w-sm rounded-2xl bg-white p-8 shadow-depth ring-1 ring-slate-200/70">
        <h1 className="mb-1 text-xl font-bold text-slate-900">Xác thực email</h1>
        <p className="mb-5 text-sm text-slate-500">Nhập mã OTP 6 chữ số để kích hoạt tài khoản OEP</p>

        <label className="mb-1 block text-sm font-medium text-slate-700">Email</label>
        <Input type="email" required value={email} onChange={(e) => setEmail(e.target.value)} className="mb-4" />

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

        {info && <p className="mb-3 text-sm text-emerald-700">{info}</p>}
        {error && <p className="mb-3 text-sm text-red-600">{error}</p>}

        <Button type="submit" disabled={submitting} className="w-full">
          {submitting ? 'Đang xác thực...' : 'Xác thực & đăng nhập'}
        </Button>

        <div className="mt-4 flex items-center justify-between text-xs text-slate-500">
          <button
            type="button"
            disabled={cooldown > 0}
            onClick={handleResend}
            className="font-medium text-indigo-600 hover:underline disabled:text-slate-400"
          >
            {cooldown > 0 ? `Gửi lại mã sau ${cooldown}s` : 'Gửi lại mã OTP'}
          </button>
          <Link to="/login" className="hover:underline">Quay lại đăng nhập</Link>
        </div>
      </form>
    </AuthShell>
  )
}
