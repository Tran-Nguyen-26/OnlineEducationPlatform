import { useState, type FormEvent } from 'react'
import { useMutation } from '@tanstack/react-query'
import { LoaderCircle, Send } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import { Button } from '../../components/ui/Button'
import { Input } from '../../components/ui/Input'

const AUDIENCE_OPTIONS = [
  { value: 'STUDENTS', label: 'Học sinh', detail: 'Tất cả học sinh' },
  { value: 'INSTRUCTORS', label: 'Giáo viên', detail: 'Tất cả giáo viên' },
  { value: 'ALL', label: 'Mọi người', detail: 'Học sinh và giáo viên' },
] as const

export function BroadcastPage() {
  const [audience, setAudience] = useState('STUDENTS')
  const [title, setTitle] = useState('')
  const [message, setMessage] = useState('')
  const [result, setResult] = useState<{ ok: boolean; text: string } | null>(null)

  const send = useMutation({
    mutationFn: () => apiClient.post<{ recipients: number }>('/api/admin/broadcast', { audience, title, message }).then((response) => response.data),
    onSuccess: (data) => {
      setResult({ ok: true, text: `Đã gửi tới ${data.recipients} người dùng.` })
      setTitle('')
      setMessage('')
    },
    onError: (error) => setResult({ ok: false, text: getApiErrorMessage(error) }),
  })

  function submit(event: FormEvent) {
    event.preventDefault()
    setResult(null)
    if (window.confirm('Gửi thông báo này tới toàn bộ nhóm người nhận đã chọn?')) send.mutate()
  }

  return (
    <div className="mx-auto w-full max-w-2xl pb-8">
      <header className="mb-6">
        <h1 className="mb-1 text-2xl font-extrabold tracking-tight text-slate-900">Thông báo toàn hệ thống</h1>
        <p className="text-sm leading-6 text-slate-500">
          Gửi thông tin quan trọng đến học sinh, giáo viên hoặc cả hai nhóm. Để thông báo riêng cho một khóa, hãy dùng tab “Thông báo” trong khóa đó.
        </p>
      </header>

      <form onSubmit={submit} aria-busy={send.isPending} className="space-y-6 rounded-2xl border border-slate-200 bg-white p-5 shadow-soft sm:p-7">
        <fieldset>
          <legend className="mb-2 text-sm font-semibold text-slate-800">Người nhận</legend>
          <div className="grid grid-cols-1 gap-2 sm:grid-cols-3">
            {AUDIENCE_OPTIONS.map((option) => {
              const selected = audience === option.value
              return (
                <label
                  key={option.value}
                  className={`flex cursor-pointer items-start gap-2.5 rounded-xl border p-3 transition-colors ${
                    selected
                      ? 'border-indigo-300 bg-indigo-50/70 ring-2 ring-indigo-500/10'
                      : 'border-slate-200 bg-white hover:border-slate-300 hover:bg-slate-50'
                  }`}
                >
                  <input
                    type="radio"
                    name="audience"
                    value={option.value}
                    checked={selected}
                    onChange={(event) => setAudience(event.currentTarget.value)}
                    className="mt-0.5 h-4 w-4 shrink-0 accent-indigo-600"
                  />
                  <span className="min-w-0">
                    <span className="block text-sm font-semibold text-slate-800">{option.label}</span>
                    <span className="mt-0.5 block text-xs leading-5 text-slate-500">{option.detail}</span>
                  </span>
                </label>
              )
            })}
          </div>
          <p className="mt-2 text-xs leading-5 text-slate-400">
            Thông báo được gửi đến các tài khoản đang hoạt động thuộc nhóm đã chọn.
          </p>
        </fieldset>

        <div>
          <div className="mb-1.5 flex items-center justify-between gap-3">
            <label htmlFor="broadcast-title" className="text-sm font-semibold text-slate-800">Tiêu đề</label>
            <span className="text-xs tabular-nums text-slate-400">{title.length}/255</span>
          </div>
          <Input
            id="broadcast-title"
            required
            maxLength={255}
            value={title}
            onChange={(event) => setTitle(event.currentTarget.value)}
            placeholder="Nhập tiêu đề ngắn gọn"
          />
        </div>

        <div>
          <div className="mb-1.5 flex items-center justify-between gap-3">
            <label htmlFor="broadcast-message" className="text-sm font-semibold text-slate-800">Nội dung</label>
            <span className="text-xs tabular-nums text-slate-400">{message.length}/2.000</span>
          </div>
          <textarea
            id="broadcast-message"
            required
            rows={5}
            maxLength={2000}
            value={message}
            onChange={(event) => setMessage(event.currentTarget.value)}
            placeholder="Viết nội dung thông báo rõ ràng, dễ hiểu..."
            className="w-full resize-y rounded-lg border border-slate-300 bg-white px-3 py-2.5 text-sm leading-6 text-slate-800 outline-none transition placeholder:text-slate-400 hover:border-slate-400 focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/15"
          />
        </div>

        {result && (
          <p
            role={result.ok ? 'status' : 'alert'}
            className={`rounded-lg border px-3.5 py-3 text-sm leading-5 ${
              result.ok
                ? 'border-emerald-200 bg-emerald-50 text-emerald-800'
                : 'border-rose-200 bg-rose-50 text-rose-700'
            }`}
          >
            {result.text}
          </p>
        )}

        <div className="flex flex-col-reverse gap-3 border-t border-slate-100 pt-5 sm:flex-row sm:items-center sm:justify-between">
          <p className="text-xs leading-5 text-slate-400">Hãy kiểm tra nội dung trước khi gửi thông báo.</p>
          <Button type="submit" disabled={send.isPending} className="w-full sm:w-auto">
            {send.isPending ? <LoaderCircle size={16} className="animate-spin" aria-hidden="true" /> : <Send size={16} aria-hidden="true" />}
            {send.isPending ? 'Đang gửi...' : 'Gửi thông báo'}
          </Button>
        </div>
      </form>
    </div>
  )
}
