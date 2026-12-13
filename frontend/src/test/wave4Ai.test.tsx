import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { apiClient } from '../lib/apiClient'
import { tokenStore } from '../lib/tokenStore'
import { examDraftStore } from '../lib/examDraftStore'
import { AiTutorPanel } from '../pages/student/course-viewer/AiTutorPanel'
import { LessonView } from '../pages/student/learn/LessonView'
import { CourseViewerPage } from '../pages/student/CourseViewerPage'
import { QuizTakingModal } from '../pages/student/course-viewer/QuizTakingModal'
import { MistakeExplanationCard } from '../components/MistakeExplanationCard'
import type { CourseOutlineResponse, StartAttemptResponse } from '../types/api'
import type { FlatLesson } from '../pages/student/learn/types'
import type { AiCitation, AiQuota, AiTutorStatus } from '../types/wave4Ai'

function makeClient() {
  return new QueryClient({
    defaultOptions: {
      queries: { retry: false },
      mutations: { retry: false },
    },
  })
}

function LocationDisplay() {
  const loc = useLocation()
  return <div data-testid="location-display">{`${loc.pathname}${loc.search}`}</div>
}

function makeSseResponse(chunks: string[], status = 200): Response {
  const encoder = new TextEncoder()
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      for (const chunk of chunks) {
        controller.enqueue(encoder.encode(chunk))
      }
      controller.close()
    },
  })
  return new Response(stream, {
    status,
    headers: { 'Content-Type': 'text/event-stream; charset=utf-8' },
  })
}

describe('Wave 4 Learner AI, Timestamp Jump (±90s) & Mistake Explanation UX', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    localStorage.clear()
    examDraftStore._resetMemoryForTests()
    tokenStore.setTokens('test-jwt-token', 'test-refresh')
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('AiTutorPanel renders quota badge 0/20 and disables composer when remaining <= 0', async () => {
    const status: AiTutorStatus = {
      status: 'READY',
      ready_sources: 2,
      indexing_sources: 0,
      failed_sources: 0,
    }
    const quota: AiQuota = {
      used: 20,
      limit: 20,
      remaining: 0,
      resetAt: '2026-12-01T00:00:00Z',
    }
    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url.endsWith('/ai/status')) return { data: status }
      if (url.endsWith('/ai/quota')) return { data: quota }
      if (url.includes('/ai/conversations')) return { data: { items: [] } }
      return { data: {} }
    })

    render(
      <QueryClientProvider client={makeClient()}>
        <AiTutorPanel courseId="c1" onOpenCitation={() => {}} />
      </QueryClientProvider>,
    )

    expect(await screen.findByTestId('ai-quota-badge')).toHaveTextContent('Còn 0/20 lượt trong 24 giờ')
    const input = screen.getByLabelText('Câu hỏi cho AI Tutor')
    expect(input).toBeDisabled()
    expect(screen.getByRole('button', { name: /Gửi/i })).toBeDisabled()
    expect(screen.getByRole('alert')).toHaveTextContent('hết lượt hỏi AI Tutor trong 24 giờ gần đây')
  })

  it('AiTutorPanel streams SSE events, renders FALLBACK amber banner with Top-3 citations and clickable MM:SS pills', async () => {
    const status: AiTutorStatus = {
      status: 'READY',
      ready_sources: 3,
      indexing_sources: 0,
      failed_sources: 0,
    }
    const quota: AiQuota = {
      used: 1,
      limit: 20,
      remaining: 19,
      resetAt: '2026-12-01T00:00:00Z',
    }
    const citations: AiCitation[] = [1, 2, 3, 4].map((n) => ({
      chunk_id: `chk-${n}`,
      content_id: `cnt-${n}`,
      lesson_id: 'l1',
      source_title: `Bài giảng Video #${n}`,
      excerpt: `Đoạn trích xác minh số ${n}`,
      version_number: 1,
      page_number: null,
      heading: null,
      json_path: null,
      start_seconds: n * 30,
      end_seconds: n * 30 + 25,
    }))

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url.endsWith('/ai/status')) return { data: status }
      if (url.endsWith('/ai/quota')) return { data: quota }
      if (url.includes('/messages')) return { data: { items: [] } }
      if (url.includes('/ai/conversations')) return { data: { items: [] } }
      return { data: {} }
    })
    vi.spyOn(apiClient, 'post').mockResolvedValue({
      data: { id: 'conv-1', title: 'Giải thích đạo hàm' },
    })

    const fetchMock = vi.fn().mockResolvedValue(
      makeSseResponse([
        'event: meta\ndata: {"message_id":"msg-1"}\n\n',
        'event: delta\ndata: {"delta":"Đang phân tích "}\n\n',
        `event: fallback\ndata: ${JSON.stringify({
          content: 'Chế độ trích xuất: Xem lại phần giới hạn và đạo hàm.',
          answer_status: 'FALLBACK',
          fallback_used: true,
          citations,
        })}\n\n`,
        `event: done\ndata: ${JSON.stringify({
          id: 'msg-1',
          role: 'ASSISTANT',
          content: 'Chế độ trích xuất: Xem lại phần giới hạn và đạo hàm.',
          answer_status: 'FALLBACK',
          fallback_used: true,
          citations,
        })}\n\n`,
      ]),
    )
    vi.stubGlobal('fetch', fetchMock)

    const onOpenCitation = vi.fn()
    render(
      <QueryClientProvider client={makeClient()}>
        <AiTutorPanel courseId="c1" onOpenCitation={onOpenCitation} />
      </QueryClientProvider>,
    )

    expect(await screen.findByTestId('ai-quota-badge')).toHaveTextContent('Còn 19/20 lượt trong 24 giờ')
    const input = screen.getByLabelText('Câu hỏi cho AI Tutor')
    fireEvent.change(input, { target: { value: 'Đạo hàm là gì?' } })
    fireEvent.click(screen.getByRole('button', { name: /Gửi/i }))

    expect(await screen.findByTestId('ai-fallback-banner')).toHaveTextContent('Chế độ dự phòng')
    expect(screen.getByText('Chế độ trích xuất: Xem lại phần giới hạn và đạo hàm.')).toBeInTheDocument()

    // Top-3 citations rendered (4th citation omitted in FALLBACK mode)
    expect(screen.getByText('Bài giảng Video #1')).toBeInTheDocument()
    expect(screen.getByText('Bài giảng Video #3')).toBeInTheDocument()
    expect(screen.queryByText('Bài giảng Video #4')).toBeNull()

    // Verify SSE headers
    expect(fetchMock).toHaveBeenCalledTimes(1)
    const [streamUrl, streamInit] = fetchMock.mock.calls[0]
    expect(String(streamUrl)).toContain('/api/courses/c1/ai/conversations/conv-1/messages/stream')
    expect(streamInit.headers.Accept).toBe('text/event-stream')
    expect(streamInit.headers.Authorization).toBe('Bearer test-jwt-token')
    expect(streamInit.headers['Idempotency-Key']).toBeTruthy()
    expect(streamInit.headers['X-Device-Id']).toBeTruthy()
    expect(streamInit.headers['X-Correlation-Id']).toBeTruthy()

    // Click MM:SS pill on citation #2 (60s -> 01:00)
    fireEvent.click(screen.getByRole('button', { name: /01:00/ }))
    expect(onOpenCitation).toHaveBeenCalledWith(expect.objectContaining({ chunk_id: 'chk-2', start_seconds: 60 }))
  })

  it('LessonView One-Click "Hỏi AI đoạn này (±90s)" opens drawer with timestampContext and seeks live video on citation click', async () => {
    const lesson: FlatLesson = {
      id: 'l1',
      moduleId: 'm1',
      moduleTitle: 'Chương 1',
      title: 'Bài 1: Khái niệm cơ bản',
      description: null,
      position: 0,
      required: true,
      locked: false,
      progressStatus: 'IN_PROGRESS',
      timeSpentSeconds: 10,
      watchedPercent: 20,
      completionRequirement: null,
      contents: [
        {
          id: 'cnt-video',
          contentType: 'VIDEO',
          title: 'Video bài giảng',
          textContent: null,
          externalUrl: null,
          fileName: 'lecture.mp4',
          mimeType: 'video/mp4',
          durationSeconds: 300,
          uploadStatus: 'AVAILABLE',
          transcodeStatus: 'READY',
        },
      ],
    }

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url.includes('/lesson-contents/cnt-video/view-url')) {
        return { data: { viewUrl: 'https://cdn.example.com/lecture.mp4', hlsUrl: '/api/hls/c1/master.m3u8' } }
      }
      if (url === '/api/courses/c1/messages') return { data: [] }
      if (url.endsWith('/ai/status')) {
        return { data: { status: 'READY', ready_sources: 1, indexing_sources: 0, failed_sources: 0 } }
      }
      if (url.endsWith('/ai/quota')) {
        return { data: { used: 0, limit: 20, remaining: 20, resetAt: '2026-12-01T00:00:00Z' } }
      }
      if (url.includes('/ai/conversations')) return { data: { items: [] } }
      return { data: {} }
    })

    vi.spyOn(apiClient, 'post').mockResolvedValue({ data: { id: 'conv-ts', title: 'Hỏi đoạn video' } })

    const fetchMock = vi.fn().mockResolvedValue(
      makeSseResponse([
        `event: done\ndata: ${JSON.stringify({
          id: 'msg-ts-1',
          role: 'ASSISTANT',
          content: 'Xem lại khái niệm ở phút 02:05 nhé.',
          answer_status: 'ANSWERED',
          citations: [
            {
              chunk_id: 'chk-same',
              content_id: 'cnt-video',
              lesson_id: 'l1',
              source_title: 'Phụ đề bài 1',
              excerpt: 'Định nghĩa chính nằm ở đây.',
              version_number: 1,
              page_number: null,
              heading: '02:05–02:30',
              json_path: null,
              start_seconds: 125,
              end_seconds: 150,
            },
            {
              chunk_id: 'chk-other',
              content_id: 'cnt-2',
              lesson_id: 'l2',
              source_title: 'Phụ đề bài 2',
              excerpt: 'Liên hệ mở rộng ở bài 2.',
              version_number: 1,
              page_number: null,
              heading: '01:05–01:20',
              json_path: null,
              start_seconds: 65,
              end_seconds: 80,
            },
          ],
        })}\n\n`,
      ]),
    )
    vi.stubGlobal('fetch', fetchMock)

    const onNavigateLessonTimestamp = vi.fn()
    const { container } = render(
      <MemoryRouter>
        <QueryClientProvider client={makeClient()}>
          <LessonView
            courseId="c1"
            lesson={lesson}
            prev={null}
            next={null}
            onGo={() => {}}
            quizzes={[]}
            assignments={[]}
            readOnly={false}
            initialSeekSeconds={45}
            onNavigateLessonTimestamp={onNavigateLessonTimestamp}
          />
        </QueryClientProvider>
      </MemoryRouter>,
    )

    // Initial seek applied to video element once view-url resolves
    await waitFor(() => {
      const video = container.querySelector('video')
      expect(video).not.toBeNull()
      expect(video!.currentTime).toBe(45)
    })

    // Simulate learner advancing playback to 95s (01:35)
    const video = container.querySelector('video')!
    video.currentTime = 95

    const askBtn = screen.getByRole('button', { name: /Hỏi AI đoạn này \(±90s\)/i })
    fireEvent.click(askBtn)

    expect(await screen.findByText(/Ngữ cảnh video 01:35 \(±90s\)/)).toBeInTheDocument()

    // Submit question and verify lessonId & videoTimestampSeconds=95 in payload
    fireEvent.change(screen.getByLabelText('Câu hỏi cho AI Tutor'), { target: { value: 'Đoạn này nói gì?' } })
    fireEvent.click(screen.getByRole('button', { name: /Gửi/i }))

    await waitFor(() => {
      expect(fetchMock).toHaveBeenCalled()
    })
    const bodySent = JSON.parse(String(fetchMock.mock.calls[0][1].body))
    expect(bodySent).toEqual({
      message: 'Đoạn này nói gì?',
      lessonId: 'l1',
      videoTimestampSeconds: 95,
    })

    // Click same-lesson citation pill 02:05 -> seeks live video to 125s in-place
    const pillSame = await screen.findByRole('button', { name: '02:05' })
    fireEvent.click(pillSame)
    expect(video.currentTime).toBe(125)

    // Click cross-lesson citation pill 01:05 -> delegates to onNavigateLessonTimestamp('l2', 65)
    const pillOther = screen.getByRole('button', { name: '01:05' })
    fireEvent.click(pillOther)
    expect(onNavigateLessonTimestamp).toHaveBeenCalledWith('l2', 65)
  })

  it('AiTutorPanel falls back to standard JSON POST when SSE returns 404 and disables composer on HTTP 429', async () => {
    const status: AiTutorStatus = {
      status: 'READY',
      ready_sources: 1,
      indexing_sources: 0,
      failed_sources: 0,
    }
    const quota: AiQuota = {
      used: 19,
      limit: 20,
      remaining: 1,
      resetAt: '2026-12-01T00:00:00Z',
    }
    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url.endsWith('/ai/status')) return { data: status }
      if (url.endsWith('/ai/quota')) return { data: quota }
      if (url.includes('/messages')) return { data: { items: [] } }
      if (url.includes('/ai/conversations')) return { data: { items: [] } }
      return { data: {} }
    })
    const postSpy = vi.spyOn(apiClient, 'post').mockImplementation(async (url) => {
      if (url.endsWith('/ai/conversations')) {
        return { data: { id: 'conv-fb', title: 'Fallback' } }
      }
      if (url.endsWith('/messages')) {
        return {
          data: {
            id: 'msg-json-1',
            role: 'ASSISTANT',
            content: 'Phản hồi JSON chuẩn khi SSE không khả dụng.',
            answer_status: 'ANSWERED',
            citations: [],
          },
        }
      }
      return { data: {} }
    })

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(new Response(null, { status: 404 }))
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({ code: 'AI_QUOTA_EXCEEDED', message: 'Bạn đã dùng hết 20 lượt hôm nay.' }),
          { status: 429, headers: { 'Content-Type': 'application/json' } },
        ),
      )
    vi.stubGlobal('fetch', fetchMock)

    render(
      <QueryClientProvider client={makeClient()}>
        <AiTutorPanel courseId="c1" onOpenCitation={() => {}} />
      </QueryClientProvider>,
    )

    expect(await screen.findByTestId('ai-quota-badge')).toHaveTextContent('Còn 1/20 lượt trong 24 giờ')
    const input = screen.getByLabelText('Câu hỏi cho AI Tutor')
    fireEvent.change(input, { target: { value: 'Câu 1?' } })
    fireEvent.click(screen.getByRole('button', { name: /Gửi/i }))

    expect(await screen.findByText('Phản hồi JSON chuẩn khi SSE không khả dụng.')).toBeInTheDocument()
    expect(postSpy).toHaveBeenCalledWith(
      '/api/courses/c1/ai/conversations/conv-fb/messages',
      { message: 'Câu 1?' },
      expect.objectContaining({ headers: expect.objectContaining({ 'Idempotency-Key': expect.any(String) }) }),
    )

    // Second send hits 429 from SSE -> disables composer immediately
    fireEvent.change(input, { target: { value: 'Câu 2?' } })
    fireEvent.click(screen.getByRole('button', { name: /Gửi/i }))

    await waitFor(() => {
      expect(input).toBeDisabled()
      expect(screen.getByTestId('ai-quota-badge')).toHaveTextContent('Còn 0/20 lượt trong 24 giờ')
    })
  })

  it('CourseViewerPage ?view=ai citation navigates to ?lesson=<id>&t=<seconds> and seeks on load', async () => {
    const outline: CourseOutlineResponse = {
      courseId: 'c1',
      title: 'Khóa học Toán',
      learningMode: 'FREE_NAVIGATION',
      enrollmentStatus: 'ACTIVE',
      readOnly: false,
      effectivelyArchived: false,
      modules: [
        {
          id: 'm1',
          title: 'Chương 1',
          description: null,
          position: 0,
          lessons: [
            {
              id: 'l2',
              title: 'Bài 2',
              description: null,
              position: 0,
              required: true,
              locked: false,
              progressStatus: 'IN_PROGRESS',
              timeSpentSeconds: 0,
              watchedPercent: 0,
              completionRequirement: null,
              contents: [
                {
                  id: 'cnt-v2',
                  contentType: 'VIDEO',
                  title: 'Video Bài 2',
                  textContent: null,
                  externalUrl: null,
                  fileName: 'b2.mp4',
                  mimeType: 'video/mp4',
                  durationSeconds: 300,
                  uploadStatus: 'AVAILABLE',
                  transcodeStatus: 'READY',
                },
              ],
            },
          ],
        },
      ],
    }

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/courses/c1/outline') return { data: outline }
      if (url.startsWith('/api/quizzes')) return { data: [] }
      if (url.startsWith('/api/assignments')) return { data: [] }
      if (url.includes('/lesson-contents/cnt-v2/view-url')) {
        return { data: { viewUrl: 'https://cdn.example.com/b2.mp4', hlsUrl: '/api/hls/c1/b2.m3u8' } }
      }
      if (url.endsWith('/ai/status')) return { data: { status: 'READY', ready_sources: 1, indexing_sources: 0, failed_sources: 0 } }
      if (url.endsWith('/ai/quota')) return { data: { used: 0, limit: 20, remaining: 20, resetAt: '2026-12-01T00:00:00Z' } }
      if (url.includes('/ai/conversations/conv-1/messages')) {
        return {
          data: {
            items: [
              {
                id: 'm-1',
                role: 'ASSISTANT',
                content: 'Xem tại bài 2 phút 01:15.',
                answer_status: 'ANSWERED',
                citations: [
                  {
                    chunk_id: 'chk-b2',
                    content_id: 'cnt-v2',
                    lesson_id: 'l2',
                    source_title: 'Video Bài 2',
                    excerpt: 'Nội dung phút 01:15',
                    version_number: 1,
                    page_number: null,
                    heading: null,
                    json_path: null,
                    start_seconds: 75,
                    end_seconds: 95,
                  },
                ],
              },
            ],
          },
        }
      }
      if (url.includes('/ai/conversations')) return { data: { items: [{ id: 'conv-1', title: 'Hỏi bài 2' }] } }
      if (url === '/api/courses/c1/messages') return { data: [] }
      return { data: {} }
    })

    const { container } = render(
      <MemoryRouter initialEntries={['/student/courses/c1?view=ai']}>
        <QueryClientProvider client={makeClient()}>
          <Routes>
            <Route
              path="/student/courses/:courseId"
              element={
                <>
                  <CourseViewerPage />
                  <LocationDisplay />
                </>
              }
            />
          </Routes>
        </QueryClientProvider>
      </MemoryRouter>,
    )

    fireEvent.click(await screen.findByRole('button', { name: 'Hỏi bài 2' }))
    fireEvent.click(await screen.findByRole('button', { name: '01:15' }))

    await waitFor(() => {
      expect(screen.getByTestId('location-display')).toHaveTextContent('/student/courses/c1?lesson=l2&t=75')
    })

    await waitFor(() => {
      const video = container.querySelector('video')
      expect(video).not.toBeNull()
      expect(video!.currentTime).toBe(75)
    })
  })

  it('QuizTakingModal & MistakeExplanationCard handle ARCHIVED_STATIC cache hit (200) and miss denied (403 ARCHIVED_LLM_DISABLED)', async () => {
    const start: StartAttemptResponse = {
      attemptId: 'att-mini-1',
      attemptNumber: 1,
      startedAt: new Date().toISOString(),
      timeLimitSeconds: null,
      quizType: 'MINI_QUIZ',
      questions: [
        {
          questionId: 'q-hit',
          questionType: 'SINGLE_CHOICE',
          questionText: '2 + 2 bằng mấy?',
          position: 0,
          points: 1,
          options: [
            { id: 'opt-hit-wrong', optionText: '5', position: 0 },
            { id: 'opt-hit-right', optionText: '4', position: 1 },
          ],
        },
        {
          questionId: 'q-miss',
          questionType: 'SINGLE_CHOICE',
          questionText: '3 x 3 bằng mấy?',
          position: 1,
          points: 1,
          options: [
            { id: 'opt-miss-wrong', optionText: '6', position: 0 },
            { id: 'opt-miss-right', optionText: '9', position: 1 },
          ],
        },
      ],
    }

    vi.spyOn(apiClient, 'post').mockImplementation(async (url, body) => {
      if (url === '/api/attempts/att-mini-1/submit') {
        return {
          status: 200,
          data: {
            attemptId: 'att-mini-1',
            attemptNumber: 1,
            status: 'GRADED',
            submittedAt: new Date().toISOString(),
            score: 0,
            pendingManual: 0,
            questionResults: [
              { questionId: 'q-hit', correct: false, awardedScore: 0 },
              { questionId: 'q-miss', correct: false, awardedScore: 0 },
            ],
          },
        }
      }
      if (url === '/api/courses/c1/mistakes/explain') {
        const req = body as { questionId: string; selectedOptionId: string; attemptId?: string }
        if (req.questionId === 'q-hit') {
          return {
            data: {
              questionId: 'q-hit',
              selectedOptionId: 'opt-hit-wrong',
              promptVersion: 'v1',
              explanation: 'Bạn đã cộng dư 1 đơn vị; hãy thử đếm lại 2 nhóm 2 phần tử.',
              source: 'AI_GENERATED',
              cacheHit: true,
              latencyMs: 14,
              model: 'llama-3.3-70b',
            },
          }
        }
        throw {
          isAxiosError: true,
          response: {
            status: 403,
            data: {
              code: 'ARCHIVED_LLM_DISABLED',
              message: 'Chế độ lưu trữ tĩnh: chưa có giải thích sẵn trong bộ nhớ đệm.',
            },
          },
        }
      }
      return { data: {} }
    })

    render(
      <QueryClientProvider client={makeClient()}>
        <QuizTakingModal
          quizId="quiz-mini"
          courseId="c1"
          start={start}
          quizType="MINI_QUIZ"
          archived
          onClose={() => {}}
        />
      </QueryClientProvider>,
    )

    // Select wrong option for Q1 and advance to Q2
    fireEvent.click(screen.getByLabelText(/5/))
    fireEvent.click(screen.getByRole('button', { name: 'Câu sau' }))
    fireEvent.click(screen.getByLabelText(/6/))

    // Submit quiz
    fireEvent.click(screen.getByRole('button', { name: 'Nộp bài' }))
    fireEvent.click(await screen.findByRole('button', { name: 'Nộp bài' }))

    const explainButtons = await screen.findAllByRole('button', { name: 'Giải thích lỗi sai' })
    expect(explainButtons).toHaveLength(2)

    // Click first button -> Cache Hit (200)
    fireEvent.click(explainButtons[0])
    expect(await screen.findByText(/Cache <50ms/)).toBeInTheDocument()
    expect(screen.getByText('Bạn đã cộng dư 1 đơn vị; hãy thử đếm lại 2 nhóm 2 phần tử.')).toBeInTheDocument()

    // Click second button -> Miss denied (403 ARCHIVED_LLM_DISABLED)
    fireEvent.click(explainButtons[1])
    expect(await screen.findByRole('alert')).toHaveTextContent('Chế độ lưu trữ tĩnh')
  })

  it('MistakeExplanationCard renders AI Socratic badge when cacheHit is false', async () => {
    vi.spyOn(apiClient, 'post').mockResolvedValue({
      data: {
        questionId: 'q1',
        selectedOptionId: 'o1',
        promptVersion: 'v1',
        explanation: 'Hãy xem lại định nghĩa hàm liên tục.',
        source: 'AI_GENERATED',
        cacheHit: false,
        latencyMs: 620,
        model: 'gpt-4o-mini',
      },
    })

    render(
      <QueryClientProvider client={makeClient()}>
        <MistakeExplanationCard courseId="c1" questionId="q1" selectedOptionId="o1" attemptId="att-1" />
      </QueryClientProvider>,
    )

    fireEvent.click(screen.getByRole('button', { name: 'Giải thích lỗi sai' }))
    expect(await screen.findByText('AI Socratic')).toBeInTheDocument()
    expect(screen.getByText('Hãy xem lại định nghĩa hàm liên tục.')).toBeInTheDocument()
  })
})
