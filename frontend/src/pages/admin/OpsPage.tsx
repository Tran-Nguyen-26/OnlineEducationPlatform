import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Activity, AlertTriangle, ClipboardCheck, Inbox, Layers, RotateCcw, ShieldAlert, SkullIcon } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import { Button } from '../../components/ui/Button'
import { Input } from '../../components/ui/Input'
import { PageHeader, StatCard } from '../../components/ui/Page'

interface QueueInfo {
  name?: string
  messages: number
  consumers?: number
}

type QueueValue = number | QueueInfo

interface OpsStatus {
  outbox: { pending: number; processed?: number; failed: number; oldestPendingAgeSeconds?: number }
  notificationQueue: QueueValue
  deadLetterQueue: QueueValue
  examSubmissionQueue?: QueueValue
  examPanicMode?: boolean
  examPanicReason?: string | null
  examPanicSince?: string | null
}

interface ExamPanicResponse {
  enabled?: boolean
  examPanicMode?: boolean
  reason?: string | null
  since?: string | null
}

function getQueueMessages(q?: QueueValue): number | '—' {
  if (q === undefined || q === null) return '—'
  return typeof q === 'number' ? q : q.messages
}

function getQueueHint(q?: QueueValue): string | undefined {
  if (!q || typeof q === 'number' || q.consumers === undefined) return undefined
  return `${q.consumers} worker đang nghe`
}

/** Health of the asynchronous pipeline (outbox → RabbitMQ → worker) + Exam Panic Mode control. */
export function OpsPage() {
  const queryClient = useQueryClient()
  const [reasonInput, setReasonInput] = useState('')
  const [confirmingPanic, setConfirmingPanic] = useState(false)
  const [panicFormError, setPanicFormError] = useState<string | null>(null)

  const status = useQuery({
    queryKey: ['admin', 'ops'],
    refetchInterval: 5000,
    queryFn: () => apiClient.get<OpsStatus>('/api/admin/ops/status').then((r) => r.data),
  })

  const panicStatus = useQuery({
    queryKey: ['admin', 'ops', 'exam-panic'],
    refetchInterval: 5000,
    queryFn: () => apiClient.get<ExamPanicResponse>('/api/admin/ops/exam-panic').then((r) => r.data),
  })

  const retry = useMutation({
    mutationFn: () => apiClient.post('/api/admin/ops/outbox/retry-failed'),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['admin', 'ops'] }),
  })

  const replay = useMutation({
    mutationFn: () => apiClient.post('/api/admin/ops/dlq/replay?max=200'),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['admin', 'ops'] }),
  })

  const s = status.data
  const panicEnabled =
    panicStatus.data?.enabled ?? panicStatus.data?.examPanicMode ?? s?.examPanicMode ?? false
  const activePanicReason = panicStatus.data?.reason ?? s?.examPanicReason ?? null
  const activePanicSince = panicStatus.data?.since ?? s?.examPanicSince ?? null

  const togglePanic = useMutation({
    mutationFn: (nextEnabled: boolean) =>
      apiClient.put<ExamPanicResponse>('/api/admin/ops/exam-panic', {
        enabled: nextEnabled,
        reason: reasonInput.trim() || (nextEnabled ? 'Kích hoạt khẩn cấp từ trang Vận hành' : 'Kết thúc kỳ thi'),
      }),
    onSuccess: () => {
      setConfirmingPanic(false)
      setPanicFormError(null)
      setReasonInput('')
      queryClient.invalidateQueries({ queryKey: ['admin', 'ops'] })
      queryClient.invalidateQueries({ queryKey: ['admin', 'ops', 'exam-panic'] })
    },
    onError: (err) => {
      setPanicFormError(getApiErrorMessage(err))
      setConfirmingPanic(false)
    },
  })

  const dlqCount = getQueueMessages(s?.deadLetterQueue)
  const oldestAge = s?.outbox.oldestPendingAgeSeconds ?? 0
  const healthy =
    s && s.outbox.failed === 0 && (dlqCount === '—' || dlqCount === 0) && oldestAge < 60 && !panicEnabled

  function handleRequestToggle() {
    setPanicFormError(null)
    if (!panicEnabled && !reasonInput.trim()) {
      setPanicFormError('Vui lòng nhập lý do trước khi bật Exam Panic Mode.')
      return
    }
    setConfirmingPanic(true)
  }

  return (
    <div>
      <PageHeader
        title="Vận hành"
        subtitle="Theo dõi đường truyền thông báo bất đồng bộ, hàng đợi nộp bài thi và chế độ bảo vệ kỳ thi. Tự làm mới mỗi 5 giây."
      />
      {status.isError && <p className="mb-4 text-red-600">{getApiErrorMessage(status.error)}</p>}
      {s && (
        <div
          className={`mb-6 rounded-xl p-4 text-sm font-medium ring-1 ${
            panicEnabled
              ? 'bg-rose-50 text-rose-800 ring-rose-200'
              : healthy
                ? 'bg-emerald-50 text-emerald-800 ring-emerald-200'
                : 'bg-amber-50 text-amber-800 ring-amber-200'
          }`}
        >
          {panicEnabled
            ? 'Cảnh báo: Exam Panic Mode đang BẬT — hệ thống đang giới hạn các API không thiết yếu để ưu tiên phòng thi.'
            : healthy
              ? 'Đường truyền thông báo và hàng đợi thi đang khỏe mạnh.'
              : 'Có mục cần chú ý: xem các số liệu bên dưới.'}
        </div>
      )}

      <div className="grid grid-cols-2 gap-3 lg:grid-cols-5">
        <StatCard
          label="Outbox đang chờ gửi"
          value={s?.outbox.pending ?? '—'}
          icon={Inbox}
          tone="sky"
          hint={s?.outbox.oldestPendingAgeSeconds !== undefined ? `cũ nhất ${s.outbox.oldestPendingAgeSeconds}s` : undefined}
        />
        <StatCard
          label="Outbox lỗi (đã bỏ cuộc)"
          value={s?.outbox.failed ?? '—'}
          icon={Activity}
          tone={s && s.outbox.failed > 0 ? 'rose' : 'teal'}
        />
        <StatCard
          label="Hàng đợi thông báo"
          value={getQueueMessages(s?.notificationQueue)}
          icon={Layers}
          tone="indigo"
          hint={getQueueHint(s?.notificationQueue)}
        />
        <StatCard
          label="Hàng đợi tin lỗi (DLQ)"
          value={dlqCount}
          icon={SkullIcon}
          tone={typeof dlqCount === 'number' && dlqCount > 0 ? 'rose' : 'teal'}
        />
        <StatCard
          label="Hàng đợi nộp bài thi"
          value={getQueueMessages(s?.examSubmissionQueue)}
          icon={ClipboardCheck}
          tone="amber"
          hint={getQueueHint(s?.examSubmissionQueue) ?? 'MASS_EXAM queue'}
        />
      </div>

      {/* Exam Panic Mode (GW-02) */}
      <div className="surface mt-6 p-5">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div>
            <div className="flex items-center gap-2">
              <ShieldAlert size={18} className={panicEnabled ? 'text-rose-600' : 'text-slate-600'} />
              <h2 className="font-bold text-slate-900">Chế độ Khẩn cấp Phòng thi (Exam Panic Mode)</h2>
              <span
                className={`rounded-full px-2.5 py-0.5 text-xs font-semibold ${
                  panicEnabled ? 'bg-rose-100 text-rose-800' : 'bg-emerald-100 text-emerald-700'
                }`}
              >
                {panicEnabled ? 'Đang BẬT' : 'Đang TẮT'}
              </span>
            </div>
            <p className="mt-1 text-sm text-slate-500">
              Khi bật, API Gateway chỉ cho phép lưu lượng phòng thi (/api/auth, /api/quizzes, /api/attempts, /api/admin/ops) và trả về 503 cho các dịch vụ phụ trợ.
            </p>
            {panicEnabled && (activePanicReason || activePanicSince) && (
              <div className="mt-2 rounded-lg border border-rose-200 bg-rose-50/80 px-3 py-2 text-xs text-rose-900">
                {activePanicReason && (
                  <div>
                    <span className="font-semibold">Lý do hiện tại:</span> {activePanicReason}
                  </div>
                )}
                {activePanicSince && (
                  <div className="mt-0.5 text-rose-700">
                    Kích hoạt lúc: {new Date(activePanicSince).toLocaleString('vi-VN')}
                  </div>
                )}
              </div>
            )}
          </div>
        </div>

        <div className="mt-4 flex flex-col gap-3 sm:flex-row sm:items-center">
          <div className="flex-1">
            <Input
              value={reasonInput}
              onChange={(e) => {
                setReasonInput(e.target.value)
                if (panicFormError) setPanicFormError(null)
              }}
              placeholder={
                panicEnabled
                  ? 'Ghi chú khi tắt chế độ khẩn cấp (tùy chọn)'
                  : 'Nhập lý do kích hoạt (VD: Thi tập trung 500 thí sinh)'
              }
              aria-label="Lý do Exam Panic Mode"
            />
          </div>
          {!confirmingPanic && (
            <Button
              type="button"
              variant={panicEnabled ? 'secondary' : 'danger'}
              disabled={togglePanic.isPending}
              onClick={handleRequestToggle}
            >
              <AlertTriangle size={16} />
              {panicEnabled ? 'Tắt Exam Panic Mode' : 'Bật Exam Panic Mode'}
            </Button>
          )}
        </div>

        {confirmingPanic && (
          <div className="mt-3 flex flex-wrap items-center justify-between gap-3 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2.5 text-sm text-amber-900">
            <span>
              {panicEnabled
                ? 'Xác nhận TẮT Exam Panic Mode và mở lại toàn bộ lưu lượng API?'
                : `Xác nhận BẬT Exam Panic Mode với lý do: "${reasonInput.trim()}"?`}
            </span>
            <div className="flex items-center gap-2">
              <Button
                type="button"
                size="sm"
                variant="secondary"
                disabled={togglePanic.isPending}
                onClick={() => setConfirmingPanic(false)}
              >
                Hủy
              </Button>
              <Button
                type="button"
                size="sm"
                variant={panicEnabled ? 'primary' : 'danger'}
                disabled={togglePanic.isPending}
                onClick={() => togglePanic.mutate(!panicEnabled)}
              >
                {togglePanic.isPending ? 'Đang xử lý...' : panicEnabled ? 'Xác nhận tắt' : 'Xác nhận bật'}
              </Button>
            </div>
          </div>
        )}

        {panicFormError && <p className="mt-2 text-sm text-rose-600">{panicFormError}</p>}
      </div>

      <div className="mt-6 grid gap-4 lg:grid-cols-2">
        <div className="surface p-5">
          <h2 className="font-bold text-slate-900">Outbox lỗi</h2>
          <p className="mt-1 text-sm text-slate-500">
            Các sự kiện gửi thất bại quá nhiều lần được "đỗ" lại. Nhấn để đưa chúng vào hàng đợi gửi lại.
          </p>
          <Button
            className="mt-4"
            variant="secondary"
            disabled={retry.isPending || !s || s.outbox.failed === 0}
            onClick={() => retry.mutate()}
          >
            <RotateCcw size={16} /> Gửi lại {s?.outbox.failed ?? 0} sự kiện lỗi
          </Button>
          {retry.isSuccess && <p className="mt-2 text-sm text-green-700">Đã đưa vào hàng đợi gửi lại.</p>}
        </div>
        <div className="surface p-5">
          <h2 className="font-bold text-slate-900">Tin nhắn trong DLQ</h2>
          <p className="mt-1 text-sm text-slate-500">
            Thông báo worker xử lý lỗi sau 5 lần thử. Sau khi khắc phục nguyên nhân, phát lại để xử lý.
          </p>
          <Button
            className="mt-4"
            variant="secondary"
            disabled={replay.isPending || !s || dlqCount === '—' || dlqCount === 0}
            onClick={() => replay.mutate()}
          >
            <RotateCcw size={16} /> Phát lại {dlqCount === '—' ? 0 : dlqCount} tin
          </Button>
          {replay.isSuccess && <p className="mt-2 text-sm text-green-700">Đã phát lại.</p>}
        </div>
      </div>
    </div>
  )
}
