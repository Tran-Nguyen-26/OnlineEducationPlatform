import { API_BASE_URL, refreshAccessToken } from './apiClient'
import { tokenStore } from './tokenStore'

type StreamEvent = 'start' | 'delta' | 'final' | 'error'

export async function streamAiTutorTurn(
  path: string,
  message: string,
  key: string,
  onDelta: (text: string) => void,
  signal: AbortSignal,
): Promise<void> {
  const send = (token: string | null) => fetch(`${API_BASE_URL}${path}`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Accept: 'text/event-stream',
      'Idempotency-Key': key,
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    body: JSON.stringify({ message }),
    signal,
  })
  let response = await send(tokenStore.getAccessToken())
  if (response.status === 401) {
    const refreshed = await refreshAccessToken()
    if (refreshed) response = await send(refreshed)
  }
  if (!response.ok) {
    const body = await response.json().catch(() => null)
    throw new Error(body?.detail ?? body?.error?.message ?? `AI Tutor trả về lỗi ${response.status}.`)
  }
  if (!response.headers.get('content-type')?.startsWith('text/event-stream') || !response.body) {
    throw new Error('AI Tutor không trả về luồng dữ liệu hợp lệ.')
  }

  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  let terminal = false
  try {
    while (!terminal) {
      const { done, value } = await reader.read()
      if (done) break
      buffer = (buffer + decoder.decode(value, { stream: true })).replace(/\r\n/g, '\n')
      if (buffer.length > 1_000_000) throw new Error('Luồng AI Tutor quá lớn.')
      let boundary: number
      while ((boundary = buffer.indexOf('\n\n')) >= 0) {
        const frame = buffer.slice(0, boundary)
        buffer = buffer.slice(boundary + 2)
        const event = frame.match(/^event: (start|delta|final|error)$/m)?.[1] as StreamEvent | undefined
        const dataLine = frame.split('\n').find((line) => line.startsWith('data: '))
        if (!event || !dataLine) throw new Error('Khung dữ liệu AI Tutor không hợp lệ.')
        const data = JSON.parse(dataLine.slice(6))
        if (event === 'delta') {
          if (typeof data.text !== 'string') throw new Error('Nội dung AI Tutor không hợp lệ.')
          onDelta(data.text)
        } else if (event === 'final') {
          if (!data.assistant_message || !data.user_message) {
            throw new Error('Kết quả AI Tutor không hợp lệ.')
          }
          terminal = true
          break
        } else if (event === 'error') {
          throw new Error(typeof data.message === 'string' ? data.message : 'AI Tutor chưa thể trả lời.')
        }
      }
    }
    if (!terminal) throw new Error('Kết nối AI Tutor kết thúc trước khi lưu câu trả lời. Hãy thử lại.')
  } finally {
    await reader.cancel().catch(() => undefined)
  }
}
