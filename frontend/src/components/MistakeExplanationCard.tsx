import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { AlertCircle, Lightbulb, Loader2, Sparkles, Zap } from 'lucide-react'
import { apiClient, getApiErrorCode, getApiErrorMessage } from '../lib/apiClient'
import type { MistakeExplanationResponse } from '../types/wave4Ai'

interface MistakeErrorShape {
  response?: {
    status?: number
    data?: {
      code?: string
      message?: string
    }
  }
}

export function MistakeExplanationCard({
  courseId,
  questionId,
  selectedOptionId,
  attemptId,
  archived,
}: {
  courseId: string
  questionId: string
  selectedOptionId: string
  attemptId?: string
  archived?: boolean
}) {
  const [data, setData] = useState<MistakeExplanationResponse | null>(null)
  const [errorMessage, setErrorMessage] = useState<string | null>(null)

  const explainMutation = useMutation({
    mutationFn: () =>
      apiClient
        .post<MistakeExplanationResponse>(`/api/courses/${courseId}/mistakes/explain`, {
          questionId,
          selectedOptionId,
          ...(attemptId ? { attemptId } : {}),
        })
        .then((res) => res.data),
    onSuccess: (res) => {
      setErrorMessage(null)
      setData(res)
    },
    onError: (err) => {
      const errObj = err as MistakeErrorShape
      const code = getApiErrorCode(err) ?? errObj?.response?.data?.code ?? null
      const status = errObj?.response?.status
      const backendMessage = errObj?.response?.data?.message

      if (code === 'ARCHIVED_LLM_DISABLED') {
        setErrorMessage(
          backendMessage ||
            'Chế độ lưu trữ tĩnh: Câu trả lời này chưa có sẵn trong bộ nhớ đệm và AI giải thích mới đã bị tắt.',
        )
        return
      }
      if (status === 403) {
        setErrorMessage(
          backendMessage || 'Chưa được phép xem giải thích lỗi sai cho lượt làm bài này.',
        )
        return
      }
      setErrorMessage(backendMessage || getApiErrorMessage(err))
    },
  })

  return (
    <div className="mt-2 rounded-lg border border-slate-200/80 bg-white/90 p-2.5">
      {!data && (
        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            disabled={explainMutation.isPending}
            onClick={() => explainMutation.mutate()}
            className="inline-flex items-center gap-1.5 rounded-md border border-indigo-200 bg-indigo-50 px-2.5 py-1 text-xs font-medium text-indigo-700 transition hover:bg-indigo-100 disabled:cursor-not-allowed disabled:opacity-60"
          >
            {explainMutation.isPending ? (
              <Loader2 size={13} className="animate-spin" />
            ) : (
              <Lightbulb size={13} />
            )}
            {explainMutation.isPending ? 'Đang giải thích...' : 'Giải thích lỗi sai'}
          </button>
          {archived && !errorMessage && (
            <span className="text-[11px] text-slate-500">Hỗ trợ giải thích có sẵn trong cache</span>
          )}
        </div>
      )}

      {data && (
        <div className="space-y-1.5">
          <div className="flex flex-wrap items-center gap-2">
            {data.cacheHit ? (
              <span className="inline-flex items-center gap-1 rounded-full bg-emerald-100 px-2 py-0.5 text-[11px] font-semibold text-emerald-800">
                <Zap size={11} /> Cache &lt;50ms
              </span>
            ) : (
              <span className="inline-flex items-center gap-1 rounded-full bg-indigo-100 px-2 py-0.5 text-[11px] font-semibold text-indigo-800">
                <Sparkles size={11} /> AI Socratic
              </span>
            )}
            {data.source === 'ADMIN_EDITED' && (
              <span className="rounded-full bg-slate-100 px-2 py-0.5 text-[11px] font-medium text-slate-700">
                Đã hiệu đính
              </span>
            )}
            <span className="text-[11px] text-slate-400">{data.latencyMs}ms</span>
          </div>
          <p className="whitespace-pre-wrap text-xs leading-relaxed text-slate-700">{data.explanation}</p>
        </div>
      )}

      {errorMessage && (
        <div
          role="alert"
          className="mt-2 flex items-start gap-1.5 rounded-md border border-amber-200 bg-amber-50 px-2.5 py-1.5 text-xs text-amber-900"
        >
          <AlertCircle size={13} className="mt-0.5 shrink-0 text-amber-700" />
          <span>{errorMessage}</span>
        </div>
      )}
    </div>
  )
}
