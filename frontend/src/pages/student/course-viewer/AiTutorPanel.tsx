import { useEffect, useMemo, useRef, useState } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { AlertTriangle, BookOpen, Clock, Loader2, MessageSquarePlus, Send, Trash2, X } from 'lucide-react'
import { API_BASE_URL, apiClient, getApiErrorCode, getApiErrorMessage, uuidV4 } from '../../../lib/apiClient'
import { Tooltip } from '../../../components/ui/Tooltip'
import { getDeviceId } from '../../../lib/deviceId'
import { tokenStore } from '../../../lib/tokenStore'
import {
  formatVideoTimestamp,
  type AiCitation,
  type AiConversation,
  type AiMessage,
  type AiQuota,
  type AiTutorStatus,
  type TimestampContext,
} from '../../../types/wave4Ai'

export type Citation = AiCitation

type Page<T> = { items: T[] }

interface LocalTurn {
  conversationId: string
  userMsg: AiMessage
  assistantMsg: AiMessage
  expectedMinServerCount: number
}

interface ActiveStream {
  conversationId: string
  userMsg: AiMessage
  assistantMsg: AiMessage
}

const statusLabel: Record<AiTutorStatus['status'], string> = {
  NOT_READY: 'Chưa có tài liệu được lập chỉ mục',
  INDEXING: 'Đang xử lý tài liệu',
  READY: 'Sẵn sàng trả lời',
  DEGRADED: 'Có thể hỏi đáp, một số tài liệu đang xử lý',
}

class SseRequestError extends Error {
  status: number
  code: string | null
  constructor(message: string, status: number, code: string | null = null) {
    super(message)
    this.status = status
    this.code = code
  }
}

function parseSseFrame(rawFrame: string): { event: string; data: string } | null {
  const lines = rawFrame.split(/\r?\n/)
  let event = 'message'
  const dataLines: string[] = []
  for (const line of lines) {
    if (!line || line.startsWith(':')) continue
    if (line.startsWith('event:')) {
      event = line.slice(6).trim()
    } else if (line.startsWith('data:')) {
      dataLines.push(line.slice(5).trimStart())
    }
  }
  if (dataLines.length === 0) return null
  return { event, data: dataLines.join('\n') }
}

function safeJsonParse(raw: string): Record<string, unknown> | string | null {
  try {
    return JSON.parse(raw) as Record<string, unknown>
  } catch {
    return raw
  }
}

export function AiTutorPanel({
  courseId,
  onOpenCitation,
  timestampContext,
  onClearTimestampContext,
}: {

  courseId: string
  onOpenCitation: (citation: AiCitation) => void
  timestampContext?: TimestampContext | null
  onClearTimestampContext?: () => void
}) {
  const queryClient = useQueryClient()
  const root = `/api/courses/${courseId}/ai`
  const [conversationId, setConversationId] = useState<string | null>(null)
  const [draft, setDraft] = useState('')
  const [sending, setSending] = useState(false)
  const [deleting, setDeleting] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [quotaHit429, setQuotaHit429] = useState(false)
  const [retry, setRetry] = useState<{ text: string; key: string; conversationId: string } | null>(null)
  const [activeStream, setActiveStream] = useState<ActiveStream | null>(null)
  const [localTurns, setLocalTurns] = useState<LocalTurn[]>([])
  const abortRef = useRef<AbortController | null>(null)

  useEffect(() => () => abortRef.current?.abort(), [])

  const status = useQuery({
    queryKey: ['ai-tutor', courseId, 'status'],
    queryFn: () => apiClient.get<AiTutorStatus>(`${root}/status`).then((response) => response.data),
    refetchInterval: (query) => {
      if (query.state.error && getApiErrorCode(query.state.error) === 'QUIZ_LOCKED') return false
      return query.state.data?.status === 'READY' ? false : 10000
    },
    retry: false,
  })
  const isQuizLocked = status.isError && getApiErrorCode(status.error) === 'QUIZ_LOCKED'
  const quota = useQuery({
    queryKey: ['ai-tutor', courseId, 'quota'],
    queryFn: () => apiClient.get<AiQuota>(`${root}/quota`).then((response) => response.data),
    retry: false,
  })
  const conversations = useQuery({
    queryKey: ['ai-tutor', courseId, 'conversations'],
    enabled: !status.isPending && !isQuizLocked,
    queryFn: () => apiClient.get<Page<AiConversation>>(`${root}/conversations?page=1&page_size=100`).then((response) => response.data),
    retry: false,
  })
  const messages = useQuery({
    queryKey: ['ai-tutor', courseId, 'messages', conversationId],
    enabled: !!conversationId && !status.isPending && !isQuizLocked,
    queryFn: () => apiClient.get<Page<AiMessage>>(`${root}/conversations/${conversationId}/messages?page=1&page_size=100`).then((response) => response.data),
    retry: false,
  })

  const isQuotaExhausted = (quota.data !== undefined && quota.data.remaining <= 0) || quotaHit429

  const displayedMessages = useMemo(() => {
    const serverItems = messages.data?.items ?? []
    if (!conversationId) return []
    const serverIds = new Set(serverItems.map((item) => item.id))
    const pendingTurns = localTurns.filter(
      (turn) =>
        turn.conversationId === conversationId &&
        !serverIds.has(turn.assistantMsg.id) &&
        serverItems.length < turn.expectedMinServerCount,
    )
    const combined: AiMessage[] = [...serverItems]
    for (const turn of pendingTurns) {
      if (!serverIds.has(turn.userMsg.id)) combined.push(turn.userMsg)
      if (!serverIds.has(turn.assistantMsg.id)) combined.push(turn.assistantMsg)
    }
    if (activeStream && activeStream.conversationId === conversationId) {
      combined.push(activeStream.userMsg, activeStream.assistantMsg)
    }
    return combined
  }, [messages.data?.items, conversationId, localTurns, activeStream])

  async function tryStreamMessage(
    targetConversationId: string,
    payload: { message: string; lessonId?: string; videoTimestampSeconds?: number },
    idempotencyKey: string,
    userMsg: AiMessage,
  ): Promise<{ mode: 'streamed'; assistantMsg: AiMessage } | { mode: 'fallback-transport' }> {
    if (typeof fetch !== 'function') {
      return { mode: 'fallback-transport' }
    }

    const token = tokenStore.getAccessToken()
    const headers: Record<string, string> = {
      'Content-Type': 'application/json',
      Accept: 'text/event-stream',
      'Idempotency-Key': idempotencyKey,
      'X-Device-Id': getDeviceId(),
      'X-Correlation-Id': uuidV4(),
    }
    if (token) {
      headers.Authorization = `Bearer ${token}`
    }

    const controller = new AbortController()
    abortRef.current = controller
    let response: Response
    try {
      response = await fetch(`${API_BASE_URL}${root}/conversations/${targetConversationId}/messages/stream`, {
        method: 'POST',
        headers,
        body: JSON.stringify(payload),
        signal: controller.signal,
      })
    } catch {
      return { mode: 'fallback-transport' }
    }

    if (response.status === 429) {
      let msg = 'Bạn đã sử dụng hết lượt hỏi AI Tutor trong 24 giờ gần đây.'
      let code: string | null = 'AI_QUOTA_EXCEEDED'
      try {
        const body = (await response.json()) as { message?: string; code?: string }
        if (body?.message) msg = body.message
        if (body?.code) code = body.code
      } catch {
        // ignore parse failure
      }
      throw new SseRequestError(msg, 429, code)
    }

    if (response.status === 404 || response.status === 405 || response.status === 501 || response.status >= 500) {
      return { mode: 'fallback-transport' }
    }

    if (!response.ok) {
      let msg = 'Không thể gửi câu hỏi tới AI Tutor.'
      let code: string | null = null
      try {
        const body = (await response.json()) as { message?: string; code?: string }
        if (body?.message) msg = body.message
        if (body?.code) code = body.code
      } catch {
        // ignore parse failure
      }
      throw new SseRequestError(msg, response.status, code)
    }

    const contentType = response.headers?.get?.('content-type') ?? ''
    if (contentType.includes('application/json')) {
      const json = (await response.json()) as AiMessage | { message: AiMessage }
      const assistantMsg = 'message' in json && typeof json.message === 'object' ? json.message : (json as AiMessage)
      return { mode: 'streamed', assistantMsg }
    }

    let currentAssistant: AiMessage = {
      id: `stream-assistant-${uuidV4()}`,
      role: 'ASSISTANT',
      content: '',
      answer_status: 'ANSWERED',
      citations: [],
    }
    setActiveStream({ conversationId: targetConversationId, userMsg, assistantMsg: currentAssistant })

    const applyEvent = (event: string, rawData: string) => {
      const parsed = safeJsonParse(rawData)
      if ((event === 'meta' || event === 'start') && parsed && typeof parsed === 'object') {
        const id = typeof parsed.message_id === 'string' ? parsed.message_id : typeof parsed.id === 'string' ? parsed.id : null
        if (id) {
          currentAssistant = { ...currentAssistant, id }
          setActiveStream({ conversationId: targetConversationId, userMsg, assistantMsg: currentAssistant })
        }
        return
      }

      if (event === 'delta') {
        const chunk =
          typeof parsed === 'string'
            ? parsed
            : parsed && typeof parsed === 'object'
              ? String(parsed.delta ?? parsed.text ?? parsed.content ?? '')
              : ''
        if (chunk) {
          currentAssistant = { ...currentAssistant, content: `${currentAssistant.content}${chunk}` }
          setActiveStream({ conversationId: targetConversationId, userMsg, assistantMsg: currentAssistant })
        }
        return
      }

      if (event === 'fallback' && parsed && typeof parsed === 'object') {
        const citations = Array.isArray(parsed.citations) ? (parsed.citations as AiCitation[]) : currentAssistant.citations
        const fallbackContent =
          typeof parsed.content === 'string'
            ? parsed.content
            : typeof parsed.message === 'string'
              ? parsed.message
              : currentAssistant.content
        currentAssistant = {
          ...currentAssistant,
          content: fallbackContent,
          answer_status: 'FALLBACK',
          fallback_used: true,
          citations,
        }
        setActiveStream({ conversationId: targetConversationId, userMsg, assistantMsg: currentAssistant })
        return
      }

      if ((event === 'done' || event === 'final') && parsed && typeof parsed === 'object') {
        const finalObj =
          'assistant_message' in parsed && parsed.assistant_message && typeof parsed.assistant_message === 'object'
            ? (parsed.assistant_message as Partial<AiMessage>)
            : 'message' in parsed && parsed.message && typeof parsed.message === 'object'
              ? (parsed.message as Partial<AiMessage>)
              : (parsed as Partial<AiMessage>)
        const answerStatus =
          finalObj.answer_status ?? (finalObj.fallback_used ? 'FALLBACK' : currentAssistant.answer_status ?? 'ANSWERED')
        const isRetrievalFallback = answerStatus === 'FALLBACK' || answerStatus === 'RETRIEVED'
        currentAssistant = {
          ...currentAssistant,
          ...finalObj,
          id: finalObj.id ?? currentAssistant.id,
          role: 'ASSISTANT',
          content: finalObj.content ?? currentAssistant.content,
          answer_status: answerStatus,
          fallback_used: finalObj.fallback_used ?? (isRetrievalFallback || currentAssistant.fallback_used),
          citations: Array.isArray(finalObj.citations) ? finalObj.citations : currentAssistant.citations,
        }
        setActiveStream({ conversationId: targetConversationId, userMsg, assistantMsg: currentAssistant })
        return
      }

      if (event === 'error') {
        const msg =
          parsed && typeof parsed === 'object' && typeof parsed.message === 'string'
            ? parsed.message
            : typeof parsed === 'string' && parsed
              ? parsed
              : 'Lỗi khi nhận phản hồi từ AI Tutor.'
        const code = parsed && typeof parsed === 'object' && typeof parsed.code === 'string' ? parsed.code : null
        const statusCode =
          parsed && typeof parsed === 'object' && typeof parsed.status === 'number'
            ? parsed.status
            : code === 'AI_QUOTA_EXCEEDED' || code === 'AI_RATE_LIMITED'
              ? 429
              : 500
        throw new SseRequestError(msg, statusCode, code)
      }
    }

    if (response.body && typeof response.body.getReader === 'function') {
      const reader = response.body.getReader()
      const decoder = new TextDecoder()
      let buffer = ''
      while (true) {
        const { value, done } = await reader.read()
        if (done) break
        buffer += decoder.decode(value, { stream: true })
        const parts = buffer.split(/\r?\n\r?\n/)
        buffer = parts.pop() ?? ''
        for (const frame of parts) {
          const parsed = parseSseFrame(frame)
          if (parsed) applyEvent(parsed.event, parsed.data)
        }
      }
      buffer += decoder.decode()
      if (buffer.trim()) {
        for (const frame of buffer.split(/\r?\n\r?\n/)) {
          const parsed = parseSseFrame(frame)
          if (parsed) applyEvent(parsed.event, parsed.data)
        }
      }
    } else {
      const fullText = await response.text()
      for (const frame of fullText.split(/\r?\n\r?\n/)) {
        const parsed = parseSseFrame(frame)
        if (parsed) applyEvent(parsed.event, parsed.data)
      }
    }

    return { mode: 'streamed', assistantMsg: currentAssistant }
  }

  async function send() {
    const text = draft.trim()
    if (!text || sending || !status.data?.ready_sources || isQuotaExhausted) return
    setSending(true)
    setError(null)
    try {
      let target = conversationId
      if (!target) {
        const { data } = await apiClient.post<AiConversation>(`${root}/conversations`, { title: text.slice(0, 80) })
        target = data.id
        setConversationId(target)
        await queryClient.invalidateQueries({ queryKey: ['ai-tutor', courseId, 'conversations'] })
      }
      const key = retry?.text === text && retry.conversationId === target ? retry.key : uuidV4()
      setRetry({ text, key, conversationId: target })
      const payload: { message: string; lessonId?: string; videoTimestampSeconds?: number } = {
        message: text,
        ...(timestampContext
          ? {
              lessonId: timestampContext.lessonId,
              videoTimestampSeconds: Math.max(0, Math.floor(timestampContext.seconds)),
            }
          : {}),
      }

      const serverCountBefore = messages.data?.items.length ?? 0
      const optimisticUserMsg: AiMessage = {
        id: `local-user-${key}`,
        role: 'USER',
        content: text,
        citations: [],
        video_timestamp_seconds: payload.videoTimestampSeconds ?? null,
      }

      const streamOutcome = await tryStreamMessage(target, payload, key, optimisticUserMsg)
      let finalAssistantMsg: AiMessage

      if (streamOutcome.mode === 'streamed') {
        finalAssistantMsg = streamOutcome.assistantMsg
      } else {
        setActiveStream(null)
        const { data } = await apiClient.post<AiMessage>(`${root}/conversations/${target}/messages`, payload, {
          headers: { 'Idempotency-Key': key },
        })
        finalAssistantMsg = data
      }

      setActiveStream(null)
      setLocalTurns((prev) => [
        ...prev,
        {
          conversationId: target,
          userMsg: optimisticUserMsg,
          assistantMsg: finalAssistantMsg,
          expectedMinServerCount: serverCountBefore + 2,
        },
      ])
      setDraft('')
      setRetry(null)
      await queryClient.invalidateQueries({ queryKey: ['ai-tutor', courseId, 'messages', target] })
      await queryClient.invalidateQueries({ queryKey: ['ai-tutor', courseId, 'conversations'] })
      await queryClient.invalidateQueries({ queryKey: ['ai-tutor', courseId, 'status'] })
      await queryClient.invalidateQueries({ queryKey: ['ai-tutor', courseId, 'quota'] })
    } catch (cause) {
      setActiveStream(null)
      if (cause instanceof SseRequestError) {
        if (cause.status === 429 || cause.code === 'AI_QUOTA_EXCEEDED' || cause.code === 'AI_RATE_LIMITED') {
          setQuotaHit429(true)
          void queryClient.invalidateQueries({ queryKey: ['ai-tutor', courseId, 'quota'] })
        }
        setError(cause.message)
      } else {
        const errCode = getApiErrorCode(cause)
        const statusCode = (cause as { response?: { status?: number } })?.response?.status
        if (statusCode === 429 || errCode === 'AI_QUOTA_EXCEEDED' || errCode === 'AI_RATE_LIMITED') {
          setQuotaHit429(true)
          void queryClient.invalidateQueries({ queryKey: ['ai-tutor', courseId, 'quota'] })
        }
        setError(getApiErrorMessage(cause))
      }
    } finally {
      abortRef.current = null
      setSending(false)
    }
  }

  async function removeConversation() {
    if (!conversationId || deleting) return
    setDeleting(true)
    setError(null)
    try {
      await apiClient.delete(`${root}/conversations/${conversationId}`)
      setLocalTurns((prev) => prev.filter((t) => t.conversationId !== conversationId))
      setConversationId(null)
      setRetry(null)
      await queryClient.invalidateQueries({ queryKey: ['ai-tutor', courseId, 'conversations'] })
    } catch (cause) {
      setError(getApiErrorMessage(cause))
    } finally {
      setDeleting(false)
    }
  }

  return (
    <section className="overflow-hidden rounded-2xl border border-indigo-100 bg-white shadow-sm" aria-label="AI Tutor">
      <div className="border-b border-indigo-100 bg-gradient-to-r from-indigo-50 to-white p-5">
        <div className="flex items-start justify-between gap-3">
          <div>
            <h2 className="text-xl font-semibold text-slate-900">AI Tutor</h2>
            <p className="mt-1 text-sm text-slate-600">Hỏi đáp dựa trên tài liệu của khóa học, kèm nguồn trích dẫn.</p>
          </div>
          <button
            type="button"
            disabled={isQuizLocked}
            onClick={() => {
              abortRef.current?.abort()
              setConversationId(null)
              setActiveStream(null)
              setDraft('')
              setRetry(null)
              setError(null)
            }}
            className="inline-flex items-center gap-1 rounded-lg border border-indigo-200 bg-white px-3 py-2 text-sm font-medium text-indigo-700 hover:bg-indigo-50 disabled:cursor-not-allowed disabled:opacity-50"
          >
            <MessageSquarePlus size={16} /> Cuộc trò chuyện mới
          </button>
        </div>
        {status.isLoading && <p className="mt-3 text-sm text-slate-500">Đang kiểm tra tài liệu...</p>}
        {status.isError && (
          <p className="mt-3 text-sm text-rose-700">
            {getApiErrorCode(status.error) === 'QUIZ_LOCKED'
              ? 'AI Tutor tạm khóa trong lúc bạn đang có bài kiểm tra chính thức chưa hoàn tất.'
              : `AI Tutor chưa khả dụng: ${getApiErrorMessage(status.error)}`}
          </p>
        )}
        <div className="mt-3 flex flex-wrap items-center gap-2 text-xs">
          {status.data && (
            <>
              <span className="rounded-full bg-indigo-100 px-3 py-1 font-medium text-indigo-800">{statusLabel[status.data.status]}</span>
              <span className="text-slate-500">{status.data.ready_sources} tài liệu sẵn sàng</span>
              {status.data.indexing_sources > 0 && <span className="text-amber-700">{status.data.indexing_sources} đang xử lý</span>}
              {status.data.failed_sources > 0 && <span className="text-rose-700">{status.data.failed_sources} cần kiểm tra</span>}
            </>
          )}
          {quota.data && (
            <span
              data-testid="ai-quota-badge"
              className={`rounded-full px-3 py-1 font-semibold ${
                isQuotaExhausted
                  ? 'bg-rose-100 text-rose-800'
                  : quota.data.remaining <= 3
                    ? 'bg-amber-100 text-amber-800'
                    : 'bg-emerald-50 text-emerald-800'
              }`}
            >
              Còn {quotaHit429 ? 0 : quota.data.remaining}/{quota.data.limit} lượt trong 24 giờ
            </span>
          )}
        </div>
      </div>

      <div className="grid min-h-[480px] md:grid-cols-[190px_minmax(0,1fr)]">
        <aside className="border-b border-slate-100 bg-slate-50 p-3 md:border-r md:border-b-0">
          <p className="mb-2 px-2 text-xs font-semibold uppercase tracking-wide text-slate-500">Lịch sử</p>
          {isQuizLocked && <p className="px-2 text-xs text-slate-500">Lịch sử tạm ẩn trong khi đang làm bài kiểm tra.</p>}
          {!isQuizLocked && conversations.isLoading && <p className="px-2 text-xs text-slate-500">Đang tải...</p>}
          {!isQuizLocked && conversations.isError && <p className="px-2 text-xs text-rose-700">Không tải được lịch sử.</p>}
          {conversations.data?.items.length === 0 && <p className="px-2 text-xs text-slate-500">Chưa có cuộc trò chuyện.</p>}
          <div className="max-h-44 space-y-1 overflow-y-auto md:max-h-[520px]">
            {conversations.data?.items.map((item) => (
              <button
                key={item.id}
                type="button"
                onClick={() => {
                  setConversationId(item.id)
                  setActiveStream(null)
                  setRetry(null)
                  setError(null)
                }}
                className={`w-full truncate rounded-lg px-2 py-2 text-left text-sm ${
                  item.id === conversationId ? 'bg-indigo-100 font-medium text-indigo-800' : 'text-slate-600 hover:bg-slate-100'
                }`}
              >
                {item.title}
              </button>
            ))}
          </div>
        </aside>

        <div className="flex min-w-0 flex-col">
          <div className="flex min-h-[340px] flex-1 flex-col gap-4 p-5" aria-live="polite">
            {conversationId && (
              <div className="flex justify-end">
                <button
                  type="button"
                  disabled={deleting}
                  onClick={removeConversation}
                  className="inline-flex items-center gap-1 text-xs text-slate-500 hover:text-rose-700 disabled:opacity-50"
                >
                  <Trash2 size={13} /> Xóa cuộc trò chuyện
                </button>
              </div>
            )}
            {messages.isLoading && conversationId && <p className="text-sm text-slate-500">Đang tải tin nhắn...</p>}
            {messages.isError && <p className="text-sm text-rose-700">Không tải được tin nhắn.</p>}
            {(!conversationId || displayedMessages.length === 0) && !messages.isLoading && (
              <div className="my-auto text-center text-slate-500">
                <BookOpen size={30} className="mx-auto mb-3 text-indigo-400" />
                <p className="text-sm">Đặt câu hỏi về nội dung trong tài liệu của khóa học.</p>
              </div>
            )}
            {displayedMessages.map((message) => {
              const isFallback =
                message.role === 'ASSISTANT' &&
                (message.answer_status === 'FALLBACK' || message.answer_status === 'RETRIEVED' || Boolean(message.fallback_used))
              const citations = isFallback ? message.citations.slice(0, 3) : message.citations
              return (
                <article
                  key={message.id}
                  className={`max-w-[92%] rounded-xl px-4 py-3 text-sm ${
                    message.role === 'USER' ? 'ml-auto bg-indigo-600 text-white' : 'border border-slate-200 bg-slate-50 text-slate-800'
                  }`}
                >
                  <p className="whitespace-pre-wrap break-words">{message.content || (sending && message.role === 'ASSISTANT' ? '...' : '')}</p>
                  {message.role === 'ASSISTANT' && message.answer_status === 'ABSTAINED' && (
                    <p className="mt-2 text-xs text-slate-500">Chưa đủ bằng chứng trong tài liệu.</p>
                  )}
                  {isFallback && (
                    <div
                      role="status"
                      data-testid="ai-fallback-banner"
                      className="mt-2 flex items-start gap-2 rounded-lg border border-amber-300 bg-amber-50 px-3 py-2 text-xs text-amber-900"
                    >
                      <AlertTriangle size={14} className="mt-0.5 shrink-0 text-amber-600" />
                      <span>
                        Chế độ dự phòng (chỉ trích xuất tài liệu): AI tạm thời gián đoạn, hiển thị Top-3 nguồn đã xác minh liên quan nhất.
                      </span>
                    </div>
                  )}
                  {citations.length > 0 && (
                    <div className="mt-3 space-y-2 border-t border-slate-200 pt-3">
                      <p className="text-xs font-semibold text-slate-600">
                        {isFallback ? 'Nguồn tham khảo đã xác minh (Top 3)' : 'Nguồn tham khảo'}
                      </p>
                      {citations.map((citation) => (
                        <div
                          key={citation.chunk_id}
                          className="rounded-lg border border-indigo-100 bg-white p-2 text-left text-xs text-slate-700 transition hover:border-indigo-300 hover:bg-indigo-50/60"
                        >
                          <div className="flex items-start justify-between gap-2">
                            <button
                              type="button"
                              onClick={() => onOpenCitation(citation)}
                              className="min-w-0 flex-1 text-left"
                            >
                              <span className="font-semibold text-indigo-700 hover:underline">{citation.source_title.replace(/\.pdf$/i, '').replace(/^#\d+\s*[-?]\s*/, '').trim()}</span>
                              <span className="ml-1 text-slate-500">
                                {citation.page_number
                                  ? `· Trang ${citation.page_number}`
                                  : citation.heading
                                    ? `· ${citation.heading}`
                                    : citation.json_path
                                      ? `· ${citation.json_path}`
                                      : ''}
                              </span>

                            </button>
                            {citation.start_seconds != null && (
                              <Tooltip content={`Mở tại mốc ${formatVideoTimestamp(citation.start_seconds)}`}>
                                <button
                                  type="button"
                                  onClick={() => onOpenCitation(citation)}
                                  className="inline-flex shrink-0 items-center gap-1 rounded-full bg-indigo-100 px-2 py-0.5 font-mono text-[11px] font-semibold text-indigo-700 hover:bg-indigo-200"
                                >
                                  <Clock size={11} />
                                  {formatVideoTimestamp(citation.start_seconds)}
                                </button>
                              </Tooltip>
                            )}
                          </div>
                        </div>
                      ))}
                    </div>
                  )}
                </article>
              )
            })}

          </div>
          <div className="border-t border-slate-100 p-4">
            {timestampContext && (
              <div className="mb-2 flex items-center justify-between gap-2 rounded-lg border border-indigo-200 bg-indigo-50 px-3 py-1.5 text-xs text-indigo-800">
                <span className="inline-flex items-center gap-1.5 font-medium">
                  <Clock size={13} className="shrink-0 text-indigo-600" />
                  <span>Ngữ cảnh video {formatVideoTimestamp(timestampContext.seconds)} (±90s)</span>
                  {timestampContext.lessonTitle && <span className="text-indigo-600/80">· {timestampContext.lessonTitle}</span>}
                </span>
                {onClearTimestampContext && (
                  <button
                    type="button"
                    onClick={onClearTimestampContext}
                    aria-label="Xóa ngữ cảnh video"
                    className="rounded p-0.5 text-indigo-600 hover:bg-indigo-100 hover:text-indigo-900"
                  >
                    <X size={13} />
                  </button>
                )}
              </div>
            )}
            {isQuotaExhausted && (
              <p role="alert" className="mb-2 rounded-lg border border-rose-200 bg-rose-50 px-3 py-2 text-xs font-medium text-rose-800">
                Bạn đã dùng hết lượt hỏi AI Tutor trong 24 giờ gần đây ({quotaHit429 ? 0 : quota.data?.remaining ?? 0}/{quota.data?.limit ?? 20}). Vui lòng thử lại khi lượt hỏi cũ hết hạn.
              </p>
            )}
            {error && (
              <p className="mb-2 text-sm text-rose-700" role="alert">
                {error}
              </p>
            )}
            <form
              onSubmit={(event) => {
                event.preventDefault()
                void send()
              }}
              className="flex gap-2"
            >
              <label className="sr-only" htmlFor="ai-tutor-question">
                Câu hỏi cho AI Tutor
              </label>
              <input
                id="ai-tutor-question"
                value={draft}
                maxLength={1000}
                onChange={(event) => setDraft(event.target.value)}
                placeholder={
                  isQuizLocked
                    ? 'AI Tutor tạm khóa trong lúc làm bài kiểm tra'
                    : isQuotaExhausted
                      ? 'Đã hết lượt hỏi AI Tutor trong 24 giờ gần đây'
                      : status.data?.ready_sources
                        ? 'Hỏi về tài liệu của khóa học...'
                        : 'Đang chờ tài liệu sẵn sàng'
                }
                disabled={isQuizLocked || !status.data?.ready_sources || sending || isQuotaExhausted}
                className="min-w-0 flex-1 rounded-lg border border-slate-300 px-3 py-2 text-sm outline-none focus:border-indigo-500 disabled:bg-slate-50"
              />
              <span className="self-center text-xs tabular-nums text-slate-400">{draft.length}/1000</span>
              <button
                type="submit"
                disabled={!draft.trim() || sending || !status.data?.ready_sources || isQuotaExhausted}
                className="inline-flex items-center gap-1 rounded-lg bg-indigo-600 px-4 py-2 text-sm font-medium text-white hover:bg-indigo-700 disabled:cursor-not-allowed disabled:opacity-50"
              >
                {sending ? <Loader2 size={16} className="animate-spin" /> : <Send size={16} />} Gửi
              </button>
            </form>
            <p className="mt-2 text-xs text-slate-500">Câu trả lời có thể thiếu sót; hãy mở trích dẫn để đối chiếu tài liệu.</p>
          </div>
        </div>
      </div>
    </section>
  )
}
