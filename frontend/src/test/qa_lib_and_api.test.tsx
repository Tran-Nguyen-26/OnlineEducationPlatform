import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import axios, { AxiosError, AxiosHeaders, type AxiosResponse } from 'axios'
import { apiClient, API_BASE_URL, getApiErrorCode, getApiErrorMessage, refreshAccessToken } from '../lib/apiClient'
import { tokenStore } from '../lib/tokenStore'
import { getDeviceId, getDeviceInfo } from '../lib/deviceId'
import { extractHeadings, Markdown } from '../lib/markdown'
import { ENTRY_LABEL, printReceipt } from '../lib/receipt'
import { streamAiTutorTurn } from '../lib/aiTutorStream'

describe('QA Frontend Lib & API Client Unit Suite', () => {
  const originalAdapter = apiClient.defaults.adapter
  const originalLocation = window.location

  beforeEach(() => {
    vi.restoreAllMocks()
    localStorage.clear()
    apiClient.defaults.adapter = originalAdapter
  })

  afterEach(() => {
    apiClient.defaults.adapter = originalAdapter
    Object.defineProperty(window, 'location', { value: originalLocation, configurable: true, writable: true })
  })

  it('tokenStore persists, reads, and clears both access and refresh tokens', () => {
    expect(tokenStore.getAccessToken()).toBeNull()
    expect(tokenStore.getRefreshToken()).toBeNull()

    tokenStore.setTokens('acc-123', 'ref-456')
    expect(tokenStore.getAccessToken()).toBe('acc-123')
    expect(tokenStore.getRefreshToken()).toBe('ref-456')

    tokenStore.clear()
    expect(tokenStore.getAccessToken()).toBeNull()
    expect(tokenStore.getRefreshToken()).toBeNull()
  })

  it('deviceId generates/reuses localStorage UUID, falls back on storage failure, and parses User-Agent matrix', () => {
    const first = getDeviceId()
    expect(first).toMatch(/^[0-9a-f-]{36}$/)
    expect(getDeviceId()).toBe(first)

    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new Error('QuotaExceeded')
    })
    const memId = getDeviceId()
    expect(memId).toMatch(/^[0-9a-f-]{36}$/)
    expect(getDeviceId()).toBe(memId)
    vi.restoreAllMocks()

    const uaMatrix: Array<[string, string]> = [
      ['Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0 Edg/124.0', 'Edge · Windows'],
      ['Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) Chrome/124.0.0.0 Safari/537.36', 'Chrome · macOS'],
      ['Mozilla/5.0 (Android 14; Mobile; rv:125.0) Gecko/125.0 Firefox/125.0', 'Firefox · Android'],
      ['Mozilla/5.0 (iPhone; CPU iOS 17_4) Version/17.4 Safari/604.1', 'Safari · iOS'],
      ['Mozilla/5.0 (X11; Linux x86_64)', 'Trình duyệt Web · Linux'],
      ['CustomBot/1.0', 'Trình duyệt Web'],
    ]
    const origUa = navigator.userAgent
    try {
      for (const [ua, expected] of uaMatrix) {
        Object.defineProperty(navigator, 'userAgent', { value: ua, configurable: true })
        expect(getDeviceInfo()).toBe(expected)
      }
    } finally {
      Object.defineProperty(navigator, 'userAgent', { value: origUa, configurable: true })
    }
  })

  it('apiClient injects correlation, device, auth, and idempotency headers accurately', async () => {
    tokenStore.setTokens('jwt-access-1', 'jwt-refresh-1')
    const seenConfigs: Array<Record<string, unknown>> = []

    apiClient.defaults.adapter = async (config) => {
      seenConfigs.push({
        method: config.method,
        url: config.url,
        correlation: config.headers['X-Correlation-Id'],
        deviceId: config.headers['X-Device-Id'],
        deviceInfo: config.headers['X-Device-Info'],
        idempotency: config.headers['Idempotency-Key'],
        auth: config.headers.Authorization,
      })
      return { data: { ok: true }, status: 200, statusText: 'OK', headers: {}, config } as AxiosResponse
    }

    await apiClient.get('/api/courses')
    await apiClient.post('/api/enrollments', { courseId: 'c1' })
    await apiClient.post('/api/auth/login', { email: 'a@b.c', password: 'pw' })

    expect(seenConfigs[0].correlation).toMatch(/^[0-9a-f-]{36}$/)
    expect(seenConfigs[0].deviceId).toBeTruthy()
    expect(seenConfigs[0].deviceInfo).toBeTruthy()
    expect(seenConfigs[0].auth).toBe('Bearer jwt-access-1')
    expect(seenConfigs[0].idempotency).toBeUndefined()

    expect(seenConfigs[1].idempotency).toMatch(/^[0-9a-f-]{36}$/)
    expect(seenConfigs[2].idempotency).toBeUndefined()
  })

  it('apiClient retries transient 429/503 with Retry-After while preserving Idempotency-Key', async () => {
    vi.useFakeTimers()
    try {
      const seenKeys: string[] = []
      let callCount = 0

      apiClient.defaults.adapter = async (config) => {
        callCount++
        seenKeys.push(String(config.headers['Idempotency-Key']))
        if (callCount === 1) {
          throw new AxiosError(
            'Too Many Requests',
            'ERR_BAD_RESPONSE',
            config,
            {},
            {
              data: { code: 'RATE_LIMITED', message: 'Slow down' },
              status: 429,
              statusText: 'Too Many Requests',
              headers: { 'retry-after': '1' },
              config,
            },
          )
        }
        if (callCount === 2) {
          throw new AxiosError(
            'Bad Gateway',
            'ERR_BAD_RESPONSE',
            config,
            {},
            {
              data: { code: 'BAD_GATEWAY', message: 'Upstream error' },
              status: 502,
              statusText: 'Bad Gateway',
              headers: {},
              config,
            },
          )
        }
        return { data: { saved: true }, status: 200, statusText: 'OK', headers: {}, config } as AxiosResponse
      }

      const promise = apiClient.post('/api/quizzes/q1/submit', { answers: [] })
      await vi.runAllTimersAsync()
      const res = await promise

      expect(res.data).toEqual({ saved: true })
      expect(callCount).toBe(3)
      expect(seenKeys[0]).toMatch(/^[0-9a-f-]{36}$/)
      expect(seenKeys[1]).toBe(seenKeys[0])
      expect(seenKeys[2]).toBe(seenKeys[0])
    } finally {
      vi.useRealTimers()
    }
  })

  it('apiClient deduplicates concurrent 401 token refreshes and redirects to /login on refresh failure', async () => {
    tokenStore.setTokens('expired-token', 'valid-refresh')

    const postSpy = vi.spyOn(axios, 'post').mockImplementation(async () => {
      await new Promise((r) => setTimeout(r, 20))
      return {
        data: { accessToken: 'fresh-access-token', refreshToken: 'fresh-refresh-token' },
      } as AxiosResponse
    })

    const authHeadersSeen: string[] = []
    apiClient.defaults.adapter = async (config) => {
      const auth = String(config.headers.Authorization ?? '')
      authHeadersSeen.push(auth)
      if (auth === 'Bearer expired-token') {
        throw new AxiosError(
          'Unauthorized',
          'ERR_BAD_RESPONSE',
          config,
          {},
          { data: { code: 'UNAUTHORIZED', message: 'Expired' }, status: 401, statusText: 'Unauthorized', headers: {}, config },
        )
      }
      return { data: { url: config.url, auth }, status: 200, statusText: 'OK', headers: {}, config } as AxiosResponse
    }

    const [r1, r2] = await Promise.all([apiClient.get('/api/users/me/profile'), apiClient.get('/api/enrollments/progress')])
    expect(postSpy).toHaveBeenCalledTimes(1)
    expect(postSpy).toHaveBeenCalledWith(
      `${API_BASE_URL}/api/auth/refresh`,
      { refreshToken: 'valid-refresh' },
      expect.any(Object),
    )
    expect(r1.data.auth).toBe('Bearer fresh-access-token')
    expect(r2.data.auth).toBe('Bearer fresh-access-token')
    expect(tokenStore.getAccessToken()).toBe('fresh-access-token')

    // Now simulate refresh failure -> clears tokens and redirects to /login
    const mockLoc = { href: 'http://localhost:5173/student' }
    Object.defineProperty(window, 'location', { value: mockLoc, configurable: true, writable: true })
    postSpy.mockRejectedValueOnce(new Error('Refresh expired'))
    tokenStore.setTokens('expired-token', 'dead-refresh')

    await expect(apiClient.get('/api/courses')).rejects.toBeTruthy()
    expect(tokenStore.getAccessToken()).toBeNull()
    expect(mockLoc.href).toBe('/login')

    // Missing refresh token returns null immediately
    expect(await refreshAccessToken()).toBeNull()
  })

  it('getApiErrorMessage and getApiErrorCode extract structured API errors with safe fallbacks', () => {
    const axErr = new AxiosError(
      'Conflict',
      'ERR_BAD_RESPONSE',
      undefined,
      {},
      {
        data: { code: 'DUPLICATE_EMAIL', message: 'Email đã tồn tại.', status: 409, timestamp: '', correlationId: 'c1' },
        status: 409,
        statusText: 'Conflict',
        headers: {},
        config: { headers: new AxiosHeaders() },
      },
    )
    expect(getApiErrorMessage(axErr)).toBe('Email đã tồn tại.')
    expect(getApiErrorCode(axErr)).toBe('DUPLICATE_EMAIL')
    expect(getApiErrorMessage(new Error('boom'))).toBe('Đã có lỗi xảy ra, vui lòng thử lại.')
    expect(getApiErrorCode(new Error('boom'))).toBeNull()
  })

  it('Markdown sanitizes javascript:/data: URLs, extracts Vietnamese headings, and renders blocks/callouts', async () => {
    const md = [
      '# Tiêu đề chính',
      '## Định lý Đồng dư',
      '### Ví dụ thực tế',
      '#### Mục nhỏ',
      '',
      'Đoạn văn có `code`, **in đậm**, *in nghiêng*, [An toàn](https://example.com/docs) và [Độc hại](javascript:alert(1)).',
      '',
      '![Sơ đồ](javascript:evil)',
      '![Ảnh hợp lệ](/assets/diagram.png)',
      '',
      '---',
      '',
      '- Mục 1',
      '- Mục 2',
      '',
      '1. Bước một',
      '2. Bước hai',
      '',
      '> [!NOTE]',
      '> Ghi chú quan trọng',
      '',
      '> [!TIP]',
      '> Mẹo học nhanh',
      '',
      '> [!WARNING]',
      '> Cảnh báo bảo mật',
      '',
      '> Trích dẫn thường',
      '',
      '| Cột A | Cột B |',
      '| --- | --- |',
      '| Giá trị 1 | Giá trị 2 |',
      '',
      '```python',
      'print("hello")',
      '```',
    ].join('\n')

    const headings = extractHeadings(md, 'sec')
    expect(headings).toEqual([
      { id: 'sec-dinh-ly-dong-du-1', level: 2, text: 'Định lý Đồng dư' },
      { id: 'sec-vi-du-thuc-te-2', level: 3, text: 'Ví dụ thực tế' },
    ])

    const writeText = vi.fn().mockResolvedValue(undefined)
    Object.assign(navigator, { clipboard: { writeText } })

    render(<Markdown text={md} idPrefix="sec" />)

    const safeLink = screen.getByRole('link', { name: 'An toàn' })
    const xssLink = screen.getByRole('link', { name: 'Độc hại' })
    expect(safeLink).toHaveAttribute('href', 'https://example.com/docs')
    expect(xssLink).toHaveAttribute('href', '#')

    const badImg = screen.getByAltText('Sơ đồ')
    const okImg = screen.getByAltText('Ảnh hợp lệ')
    expect(badImg).toHaveAttribute('src', '#')
    expect(okImg).toHaveAttribute('src', '/assets/diagram.png')

    expect(screen.getByText('Lưu ý')).toBeInTheDocument()
    expect(screen.getByText('Mẹo')).toBeInTheDocument()
    expect(screen.getByText('Cảnh báo')).toBeInTheDocument()
    expect(screen.getByText('Trích dẫn thường')).toBeInTheDocument()
    expect(screen.getByText('Giá trị 1')).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: /Sao chép/i }))
    await waitFor(() => expect(writeText).toHaveBeenCalledWith('print("hello")'))
  })

  it('printReceipt escapes HTML entities, formats entry types, and triggers window.print on load', () => {
    expect(ENTRY_LABEL.PAYMENT).toBe('Thu học phí')
    const openSpy = vi.spyOn(window, 'open').mockReturnValueOnce(null)
    printReceipt({
      receiptNo: 'R-001',
      type: 'PAYMENT',
      amount: 1500000,
      paidAt: '2026-12-06T10:00:00Z',
      studentName: 'Nguyễn Văn A',
      courseTitle: 'Toán rời rạc',
      recordedBy: 'Admin',
    })
    expect(openSpy).toHaveBeenCalledTimes(1)

    let writtenHtml = ''
    let loadCb: (() => void) | undefined
    const fakeWin = {
      opener: window,
      document: {
        write: vi.fn((html: string) => {
          writtenHtml += html
        }),
        close: vi.fn(),
      },
      addEventListener: vi.fn((_ev: string, cb: () => void) => {
        loadCb = cb
      }),
      print: vi.fn(),
    }
    openSpy.mockReturnValueOnce(fakeWin as unknown as Window)

    printReceipt({
      receiptNo: 'R-<script>',
      type: 'REFUND',
      amount: 500000,
      paidAt: '2026-12-06T10:00:00Z',
      studentName: 'Lê <B> & "C"',
      studentEmail: 'b@example.com',
      courseTitle: 'Giải thuật',
      note: 'Hoàn 50%',
      recordedBy: 'Kế toán',
    })

    expect(fakeWin.opener).toBeNull()
    expect(writtenHtml).toContain('PHIẾU HOÀN TIỀN')
    expect(writtenHtml).toContain('R-&lt;script&gt;')
    expect(writtenHtml).toContain('Lê &lt;B&gt; &amp; &quot;C&quot;')
    expect(fakeWin.document.close).toHaveBeenCalled()
    loadCb?.()
    expect(fakeWin.print).toHaveBeenCalledTimes(1)
  })

  it('streamAiTutorTurn parses SSE frames, retries 401 via refreshAccessToken, and surfaces stream errors', async () => {
    tokenStore.setTokens('old-tok', 'ref-tok')
    vi.spyOn(axios, 'post').mockResolvedValueOnce({
      data: { accessToken: 'new-tok', refreshToken: 'new-ref' },
    } as AxiosResponse)

    const encoder = new TextEncoder()
    const sseBody = new ReadableStream({
      start(controller) {
        controller.enqueue(encoder.encode('event: start\ndata: {"request_id":"r1"}\n\n'))
        controller.enqueue(encoder.encode('event: delta\ndata: {"text":"Xin chào "}\n\n'))
        controller.enqueue(
          encoder.encode(
            'event: final\ndata: {"user_message":{"id":"u1"},"assistant_message":{"id":"a1","content":"Xin chào [1]"}}\n\n',
          ),
        )
        controller.close()
      },
    })

    const fetchSpy = vi
      .spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(new Response(null, { status: 401 }))
      .mockResolvedValueOnce(
        new Response(sseBody, {
          status: 200,
          headers: { 'Content-Type': 'text/event-stream' },
        }),
      )

    const deltas: string[] = []
    await streamAiTutorTurn('/api/ai/stream', 'Câu hỏi?', 'key-1', (t) => deltas.push(t), new AbortController().signal)
    expect(fetchSpy).toHaveBeenCalledTimes(2)
    expect(deltas).toEqual(['Xin chào '])

    // Error event in SSE stream throws message
    const errStream = new ReadableStream({
      start(controller) {
        controller.enqueue(encoder.encode('event: error\ndata: {"message":"Quá tải hệ thống"}\n\n'))
        controller.close()
      },
    })
    fetchSpy.mockResolvedValueOnce(
      new Response(errStream, { status: 200, headers: { 'Content-Type': 'text/event-stream' } }),
    )
    await expect(
      streamAiTutorTurn('/api/ai/stream', 'Câu hỏi?', 'key-2', () => {}, new AbortController().signal),
    ).rejects.toThrow('Quá tải hệ thống')
  })
})
