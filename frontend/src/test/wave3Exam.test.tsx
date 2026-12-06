import { useState } from 'react'
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor, act } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { apiClient } from '../lib/apiClient'
import { examDraftStore } from '../lib/examDraftStore'
import { Modal } from '../components/ui/Modal'
import { Badge } from '../components/Badge'
import { QuizTakingModal } from '../pages/student/course-viewer/QuizTakingModal'
import { QuizzesTab as StudentQuizzesTab } from '../pages/student/course-viewer/QuizzesTab'
import { LessonItem } from '../pages/admin/course-detail/LessonItem'
import { QuizzesTab as AdminQuizzesTab } from '../pages/admin/course-detail/QuizzesTab'
import { QuizFormModal } from '../pages/admin/course-detail/QuizFormModal'
import { CourseDetailPage } from '../pages/admin/CourseDetailPage'
import { OpsPage } from '../pages/admin/OpsPage'
import type {
  CourseResponse,
  LessonResponse,
  QuizResponse,
  StartAttemptResponse,
  StudentQuizResponse,
} from '../types/api'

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

describe('Wave 3 Exam, Offline DS-06, WCAG GAP-23, CH-03 Quick-Link & Ops Panic', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    localStorage.clear()
    examDraftStore._resetMemoryForTests()
    document.body.style.overflow = ''
    Object.defineProperty(window.navigator, 'onLine', {
      value: true,
      configurable: true,
    })
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('Badge renders Wave 3 Vietnamese labels for CLAIMED, QUEUED, and AUTO_FINALIZED', () => {
    render(
      <div>
        <Badge status="CLAIMED" />
        <Badge status="QUEUED" />
        <Badge status="AUTO_FINALIZED" />
      </div>,
    )
    expect(screen.getByText('Đang khóa chấm')).toBeInTheDocument()
    expect(screen.getByText('Đang xếp hàng chấm')).toBeInTheDocument()
    expect(screen.getByText('Tự động chốt bài')).toBeInTheDocument()
  })

  it('Modal applies aria-labelledby, traps Tab/Shift+Tab focus, locks body scroll, handles top-of-stack Escape, and restores focus', () => {
    function NestedHost() {
      const [outerOpen, setOuterOpen] = useState(false)
      const [innerOpen, setInnerOpen] = useState(false)
      return (
        <div>
          <button type="button" onClick={() => setOuterOpen(true)}>
            Mở modal ngoài
          </button>
          <Modal title="Modal Ngoài" open={outerOpen} onClose={() => setOuterOpen(false)}>
            <button type="button" onClick={() => setInnerOpen(true)}>
              Mở modal trong
            </button>
            <button type="button">Nút cuối ngoài</button>
            <Modal title="Modal Trong" open={innerOpen} onClose={() => setInnerOpen(false)}>
              <input aria-label="Ô nhập trong" />
              <button type="button">Lưu trong</button>
            </Modal>
          </Modal>
        </div>
      )
    }

    render(<NestedHost />)
    const trigger = screen.getByRole('button', { name: 'Mở modal ngoài' })
    trigger.focus()
    expect(document.activeElement).toBe(trigger)

    fireEvent.click(trigger)
    const outerDialog = screen.getByRole('dialog', { name: 'Modal Ngoài' })
    expect(outerDialog).toHaveAttribute('aria-labelledby')
    expect(document.body.style.overflow).toBe('hidden')

    // Initial focus moved inside outer modal (close button)
    const closeOuterBtn = screen.getByRole('button', { name: 'Đóng' })
    expect(document.activeElement).toBe(closeOuterBtn)

    // Shift+Tab on first focusable wraps to last focusable ("Nút cuối ngoài")
    fireEvent.keyDown(window, { key: 'Tab', shiftKey: true })
    const lastOuterBtn = screen.getByRole('button', { name: 'Nút cuối ngoài' })
    expect(document.activeElement).toBe(lastOuterBtn)

    // Tab on last focusable wraps back to first focusable
    fireEvent.keyDown(window, { key: 'Tab' })
    expect(document.activeElement).toBe(closeOuterBtn)

    // Open nested inner modal
    fireEvent.click(screen.getByRole('button', { name: 'Mở modal trong' }))
    expect(screen.getByRole('dialog', { name: 'Modal Trong' })).toBeInTheDocument()

    // Escape closes ONLY the top-of-stack inner modal
    fireEvent.keyDown(window, { key: 'Escape' })
    expect(screen.queryByRole('dialog', { name: 'Modal Trong' })).toBeNull()
    expect(screen.getByRole('dialog', { name: 'Modal Ngoài' })).toBeInTheDocument()
    expect(document.body.style.overflow).toBe('hidden')

    // Escape again closes outer modal, unlocks scroll, and restores focus to trigger
    fireEvent.keyDown(window, { key: 'Escape' })
    expect(screen.queryByRole('dialog', { name: 'Modal Ngoài' })).toBeNull()
    expect(document.body.style.overflow).toBe('')
    expect(document.activeElement).toBe(trigger)
  })

  it('QuizTakingModal supports WCAG keyboard nav (ArrowRight, 1-9, ignores inside input, Escape confirms exit)', async () => {
    const confirmSpy = vi.spyOn(window, 'confirm').mockReturnValue(true)
    const onClose = vi.fn()
    const start: StartAttemptResponse = {
      attemptId: 'att-kbd',
      attemptNumber: 1,
      startedAt: new Date().toISOString(),
      timeLimitSeconds: 600,
      quizType: 'POST_TEST',
      questions: [
        {
          questionId: 'q1',
          questionType: 'SINGLE_CHOICE',
          questionText: 'Thủ đô Việt Nam?',
          position: 0,
          points: 1,
          options: [
            { id: 'o1', optionText: 'Hà Nội', position: 0 },
            { id: 'o2', optionText: 'TP.HCM', position: 1 },
          ],
        },
        {
          questionId: 'q2',
          questionType: 'KEYWORD_FILL',
          questionText: 'Điền từ khóa',
          position: 1,
          points: 1,
          options: [],
        },
      ],
    }

    render(
      <QueryClientProvider client={makeClient()}>
        <QuizTakingModal quizId="quiz-1" courseId="c1" start={start} onClose={onClose} />
      </QueryClientProvider>,
    )

    // Press "1" to select option 1 ("Hà Nội")
    fireEvent.keyDown(window, { key: '1' })
    const radio1 = screen.getByRole('radio', { name: /Hà Nội/ }) as HTMLInputElement
    expect(radio1.checked).toBe(true)

    // ArrowRight moves to question 2
    fireEvent.keyDown(window, { key: 'ArrowRight' })
    expect(await screen.findByText(/Câu 2 \(1 điểm\): Điền từ khóa/)).toBeInTheDocument()

    // Typing "1" inside KEYWORD_FILL input must NOT be intercepted as option shortcut
    const keywordInput = screen.getByPlaceholderText('Nhập câu trả lời')
    keywordInput.focus()
    fireEvent.keyDown(keywordInput, { key: '1' })
    fireEvent.change(keywordInput, { target: { value: '123' } })
    expect(keywordInput).toHaveValue('123')

    // Escape triggers confirm exit
    fireEvent.keyDown(window, { key: 'Escape' })
    expect(confirmSpy).toHaveBeenCalled()
    expect(onClose).toHaveBeenCalledTimes(1)
  })

  it('examDraftStore persists locally, hydrates latest clientSeq, and serializes concurrent delta flushes without losing in-flight edits', async () => {
    // Hydrate with server draft (clientSeq=1) vs newer local draft (clientSeq=2)
    await examDraftStore.recordAnswer('att-sync', 'q1', {
      selectedOptionId: 'o1',
      selectedOptionIds: ['o1'],
    })
    await examDraftStore.recordAnswer('att-sync', 'q1', {
      selectedOptionId: 'o2',
      selectedOptionIds: ['o2'],
    })

    const hydrated = await examDraftStore.hydrateAttempt('att-sync', [
      {
        questionId: 'q1',
        selectedOptionId: 'o1',
        selectedOptionIds: ['o1'],
        interactionTimestamp: '2026-01-01T00:00:00.000Z',
        clientSeq: 1,
      },
      {
        questionId: 'q2',
        textAnswer: 'server-text',
        interactionTimestamp: '2026-01-01T00:00:00.000Z',
        clientSeq: 1,
      },
    ])

    expect(hydrated.answers.q1.selectedOptionId).toBe('o2')
    expect(hydrated.answers.q2.textAnswer).toBe('server-text')
    expect(hydrated.dirtyQuestionIds.has('q1')).toBe(true)
    expect(hydrated.dirtyQuestionIds.has('q2')).toBe(false)

    // Simulate slow in-flight PUT while q1 is edited again -> second flush must pick up newer seq=3
    let releaseFirst!: () => void
    const calls: unknown[] = []
    const mockPut = vi.fn().mockImplementation((_url: string, body: unknown) => {
      calls.push(body)
      if (calls.length === 1) {
        return new Promise<void>((resolve) => {
          releaseFirst = resolve
        })
      }
      return Promise.resolve({ data: { attemptId: 'att-sync', syncedCount: 1, syncedAt: new Date().toISOString() } })
    })

    const flush1 = examDraftStore.flushDraft('att-sync', mockPut)
    // Wait until flush1 actually starts its HTTP PUT before mutating q1 in flight
    await waitFor(() => expect(mockPut).toHaveBeenCalledTimes(1))
    // User edits q1 while flush1 is in flight (seq advances from 2 -> 3)
    await examDraftStore.recordAnswer('att-sync', 'q1', {
      selectedOptionId: 'o3',
      selectedOptionIds: ['o3'],
    })
    const flush2 = examDraftStore.flushDraft('att-sync', mockPut)

    releaseFirst()
    const [r1, r2] = await Promise.all([flush1, flush2])

    expect(mockPut).toHaveBeenCalledTimes(2)
    expect(r1.remainingDirty).toBe(1) // q1 stayed dirty after flush1 because seq advanced!
    expect(r2.remainingDirty).toBe(0) // flush2 synced seq=3 and cleared dirty!
    expect(examDraftStore.getDirtyQuestionIds('att-sync').size).toBe(0)
  })

  it('QuizTakingModal flushes dirty delta immediately on window online event and updates sync indicator', async () => {
    Object.defineProperty(window.navigator, 'onLine', { value: false, configurable: true })
    const putSpy = vi.spyOn(apiClient, 'put').mockResolvedValue({
      data: { attemptId: 'att-online', syncedCount: 1, syncedAt: new Date().toISOString() },
    })

    const start: StartAttemptResponse = {
      attemptId: 'att-online',
      attemptNumber: 1,
      startedAt: new Date().toISOString(),
      timeLimitSeconds: 600,
      quizType: 'MASS_EXAM',
      questions: [
        {
          questionId: 'q1',
          questionType: 'SINGLE_CHOICE',
          questionText: 'Chọn đáp án đúng',
          position: 0,
          points: 2,
          options: [
            { id: 'o1', optionText: 'Đáp án A', position: 0 },
            { id: 'o2', optionText: 'Đáp án B', position: 1 },
          ],
        },
      ],
    }

    render(
      <QueryClientProvider client={makeClient()}>
        <QuizTakingModal quizId="quiz-1" courseId="c1" start={start} onClose={() => {}} />
      </QueryClientProvider>,
    )

    expect(screen.getByTestId('draft-sync-status')).toHaveTextContent('Đang lưu offline')

    fireEvent.click(screen.getByRole('radio', { name: /Đáp án A/ }))
    await waitFor(() => expect(examDraftStore.getDirtyQuestionIds('att-online').has('q1')).toBe(true))

    // Simulate reconnect
    await act(async () => {
      Object.defineProperty(window.navigator, 'onLine', { value: true, configurable: true })
      window.dispatchEvent(new Event('online'))
    })

    await waitFor(() =>
      expect(putSpy).toHaveBeenCalledWith(
        '/api/attempts/att-online/draft',
        expect.objectContaining({
          answers: expect.arrayContaining([
            expect.objectContaining({ questionId: 'q1', selectedOptionIds: ['o1'] }),
          ]),
        }),
      ),
    )
    await waitFor(() => expect(screen.getByTestId('draft-sync-status')).toHaveTextContent('Đã đồng bộ'))
  })

  it('QuizTakingModal handles 202 QUEUED response and polls /status until GRADED', async () => {
    vi.spyOn(apiClient, 'post').mockResolvedValue({
      status: 202,
      data: {
        attemptId: 'att-mass',
        attemptNumber: 1,
        status: 'QUEUED',
        submittedAt: new Date().toISOString(),
        score: null,
        questionResults: [],
        pendingManual: 0,
        queued: true,
      },
    })

    let pollCount = 0
    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/attempts/att-mass/status') {
        pollCount += 1
        if (pollCount === 1) {
          return { data: { attemptId: 'att-mass', status: 'QUEUED', result: null } }
        }
        return {
          data: {
            attemptId: 'att-mass',
            status: 'GRADED',
            result: {
              attemptId: 'att-mass',
              attemptNumber: 1,
              status: 'GRADED',
              submittedAt: new Date().toISOString(),
              score: 9.5,
              questionResults: [{ questionId: 'q1', correct: true, awardedScore: 9.5 }],
              pendingManual: 0,
            },
          },
        }
      }
      return { data: {} }
    })

    const start: StartAttemptResponse = {
      attemptId: 'att-mass',
      attemptNumber: 1,
      startedAt: new Date().toISOString(),
      timeLimitSeconds: 1800,
      quizType: 'MASS_EXAM',
      serverTime: new Date().toISOString(),
      endsAt: new Date(Date.now() + 600_000).toISOString(),
      graceSeconds: 30,
      questions: [
        {
          questionId: 'q1',
          questionType: 'SINGLE_CHOICE',
          questionText: 'Câu 1 kỳ thi',
          position: 0,
          points: 10,
          options: [{ id: 'o1', optionText: 'Lựa chọn 1', position: 0 }],
        },
      ],
    }

    render(
      <QueryClientProvider client={makeClient()}>
        <QuizTakingModal quizId="quiz-mass" courseId="c1" start={start} onClose={() => {}} />
      </QueryClientProvider>,
    )

    fireEvent.click(screen.getByRole('button', { name: 'Nộp bài' }))
    fireEvent.click(await screen.findByRole('button', { name: 'Nộp bài' }))

    expect(await screen.findByText('Đang xếp hàng chấm')).toBeInTheDocument()
    expect(screen.getByText('Bài làm đang xếp hàng chấm điểm')).toBeInTheDocument()

    // Wait for 2s poll to resolve GRADED
    expect(await screen.findByText('Điểm của bạn: 9.5', {}, { timeout: 5000 })).toBeInTheDocument()
  })

  it('Student QuizzesTab renders MASS_EXAM schedule/late notice, POST_TEST remediation/cooldown banner, and MINI_QUIZ unlimited badge + Socratic hints', async () => {
    const quizzes: StudentQuizResponse[] = [
      {
        id: 'q-mass',
        courseId: 'c1',
        lessonId: null,
        title: 'Kỳ thi cuối kỳ',
        description: null,
        timeLimitSeconds: 3600,
        deadline: null,
        maxAttempts: 1,
        gradingPolicy: 'HIGHEST',
        locked: false,
        attemptsUsed: 0,
        canAttempt: true,
        bestScore: null,
        quizType: 'MASS_EXAM',
        startTime: '2026-12-01T08:00:00Z',
        endTime: '2026-12-01T09:00:00Z',
        lateEntryCutoff: '2026-12-01T08:15:00Z',
      },
      {
        id: 'q-post',
        courseId: 'c1',
        lessonId: 'l1',
        title: 'Kiểm tra chương 1',
        description: null,
        timeLimitSeconds: 900,
        deadline: null,
        maxAttempts: 3,
        gradingPolicy: 'HIGHEST',
        locked: false,
        attemptsUsed: 1,
        canAttempt: false,
        bestScore: 5,
        quizType: 'POST_TEST',
        remediationRequired: true,
        remediationVideoPercent: 60,
        cooldownUntil: '2026-12-02T10:00:00Z',
      },
      {
        id: 'q-mini',
        courseId: 'c1',
        lessonId: 'l1',
        title: 'Ôn tập nhẹ',
        description: null,
        timeLimitSeconds: 300,
        deadline: null,
        maxAttempts: 1,
        gradingPolicy: 'LATEST',
        locked: false,
        attemptsUsed: 2,
        canAttempt: true,
        bestScore: 6,
        quizType: 'MINI_QUIZ',
      },
    ]

    vi.spyOn(apiClient, 'get').mockResolvedValue({ data: quizzes })
    vi.spyOn(apiClient, 'post').mockImplementation(async (url) => {
      if (url === '/api/quizzes/q-mini/attempts') {
        return {
          data: {
            attemptId: 'att-mini',
            attemptNumber: 3,
            startedAt: new Date().toISOString(),
            timeLimitSeconds: 300,
            quizType: 'MINI_QUIZ',
            questions: [
              {
                questionId: 'qm1',
                questionType: 'SINGLE_CHOICE',
                questionText: 'Câu ôn tập',
                position: 0,
                points: 10,
                options: [{ id: 'om1', optionText: 'Đáp án đúng', position: 0 }],
              },
            ],
          } satisfies StartAttemptResponse,
        }
      }
      return {
        status: 200,
        data: {
          attemptId: 'att-mini',
          attemptNumber: 3,
          status: 'GRADED',
          submittedAt: new Date().toISOString(),
          score: 5,
          questionResults: [{ questionId: 'qm1', correct: false, awardedScore: 5 }],
          pendingManual: 0,
          socraticHints: ['Xem lại khái niệm Vòng đời Component ở Chương 1', 'Kiểm tra phần Hooks cơ bản'],
        },
      }
    })

    render(
      <QueryClientProvider client={makeClient()}>
        <StudentQuizzesTab courseId="c1" />
      </QueryClientProvider>,
    )

    expect(await screen.findByText(/Chỉ được phép vào phòng thi trong vòng ≤ 15 phút/)).toBeInTheDocument()
    expect(screen.getByText(/Video ôn tập: 60% \/ 100%/)).toBeInTheDocument()
    expect(screen.getByText(/Chờ 24h thi lại đến:/)).toBeInTheDocument()
    expect(screen.getByText('Không giới hạn lượt')).toBeInTheDocument()

    // Start MINI_QUIZ and submit to get <70% socraticHints
    const startButtons = screen.getAllByRole('button', { name: 'Làm bài' })
    fireEvent.click(startButtons[1])
    expect(await screen.findByText(/Câu 1 \(10 điểm\): Câu ôn tập/)).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Nộp bài' }))
    fireEvent.click(await screen.findByRole('button', { name: 'Nộp bài' }))

    expect((await screen.findAllByText('Gợi ý ôn tập (Socratic)')).length).toBeGreaterThanOrEqual(1)
    expect(screen.getAllByText('Xem lại khái niệm Vòng đời Component ở Chương 1').length).toBeGreaterThanOrEqual(1)
    // Close modal and verify Socratic hints card remains visible on QuizRow
    fireEvent.click(screen.getAllByRole('button', { name: 'Đóng' })[0])
    expect(await screen.findByText('Gợi ý ôn tập (Socratic)')).toBeInTheDocument()
  })

  it('CH-03: LessonItem quick-links navigate to ?tab=quizzes&lessonId=... and auto-open QuizFormModal with lesson prefilled & strip param on close', async () => {
    const lesson: LessonResponse = {
      id: 'les-99',
      moduleId: 'mod-1',
      title: 'Bài học 1',
      description: null,
      position: 0,
      required: true,
    }
    const course: CourseResponse = {
      id: 'c1',
      subjectId: 's1',
      subjectName: 'Toán',
      title: 'Khóa học test',
      description: null,
      lifecycleStatus: 'PUBLISHED',
      capacity: null,
      startAt: null,
      endAt: null,
      learningMode: 'FREE_NAVIGATION',
      feeAmount: null,
      createdByEmail: 'admin@oep.vn',
      createdAt: '2026-01-01T00:00:00Z',
      updatedAt: '2026-01-01T00:00:00Z',
      quizWeightPercent: 50,
      passingPercent: 50,
      phase: 'ONGOING',
      version: 1,
    }

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/admin/courses/c1') return { data: course }
      if (url === '/api/admin/lessons/les-99/contents') return { data: [] }
      if (url === '/api/admin/courses/c1/learning-outcomes') return { data: [] }
      if (url === '/api/admin/courses/c1/quizzes') return { data: [] }
      if (url === '/api/courses/c1/content') {
        return {
          data: {
            courseId: 'c1',
            title: 'Khóa học test',
            enrollmentStatus: 'ACTIVE',
            readOnly: false,
            learningMode: 'FREE_NAVIGATION',
            modules: [
              {
                id: 'mod-1',
                title: 'Chương 1',
                description: null,
                position: 0,
                lessons: [{ id: 'les-99', title: 'Bài học 1', description: null, position: 0, required: true, locked: false, progressStatus: 'NOT_STARTED', watchedPercent: 0, timeSpentSeconds: 0, completionRequirement: null, contents: [] }],
              },
            ],
          },
        }
      }
      return { data: [] }
    })

    function QuickLinkHarness() {
      return (
        <Routes>
          <Route
            path="/admin/courses/:courseId"
            element={
              <div>
                <LocationDisplay />
                <LessonItem lesson={lesson} courseId="c1" />
                <AdminQuizzesTab courseId="c1" />
              </div>
            }
          />
        </Routes>
      )
    }

    render(
      <QueryClientProvider client={makeClient()}>
        <MemoryRouter initialEntries={['/admin/courses/c1?tab=content']}>
          <QuickLinkHarness />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    fireEvent.click(screen.getByRole('button', { name: '+ Quiz' }))
    await waitFor(() =>
      expect(screen.getByTestId('location-display')).toHaveTextContent('/admin/courses/c1?tab=quizzes&lessonId=les-99'),
    )
    expect(await screen.findByRole('dialog', { name: 'Tạo quiz' })).toBeInTheDocument()
    expect(await screen.findByRole('option', { name: 'Chương 1 › Bài học 1' })).toBeInTheDocument()

    // Select matching lesson should be preselected
    const lessonSelect = screen.getByDisplayValue('Chương 1 › Bài học 1') as HTMLSelectElement
    expect(lessonSelect.value).toBe('les-99')

    // Closing modal strips lessonId param cleanly
    fireEvent.click(screen.getByRole('button', { name: 'Hủy' }))
    await waitFor(() =>
      expect(screen.getByTestId('location-display')).toHaveTextContent('/admin/courses/c1?tab=quizzes'),
    )

    // Also test CourseDetailPage setTab strips lessonId when manually switching tabs
    render(
      <QueryClientProvider client={makeClient()}>
        <MemoryRouter initialEntries={['/admin/courses/c1?tab=quizzes&lessonId=les-99']}>
          <Routes>
            <Route
              path="/admin/courses/:courseId"
              element={
                <div>
                  <LocationDisplay />
                  <CourseDetailPage />
                </div>
              }
            />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )

    const overviewTab = await screen.findByRole('tab', { name: 'Tổng quan' })
    fireEvent.click(overviewTab)
    await waitFor(() => {
      const locs = screen.getAllByTestId('location-display')
      expect(locs[locs.length - 1]).toHaveTextContent('/admin/courses/c1?tab=overview')
    })
  })

  it('QuizFormModal locks maxAttempts=1 for MASS_EXAM/PRE_TEST, shows startTime/endTime, and triggers Pre-warm', async () => {
    const existingMassQuiz: QuizResponse = {
      version: 1,
      id: 'qz-mass-1',
      courseId: 'c1',
      lessonId: null,
      title: 'Thi cuối kỳ',
      description: null,
      timeLimitSeconds: 3600,
      deadline: null,
      maxAttempts: 1,
      gradingPolicy: 'HIGHEST',
      randomizeQuestions: true,
      randomizeAnswers: true,
      showScore: true,
      showCorrectAnswers: false,
      locked: false,
      questionCount: 20,
      randomQuestionCount: null,
      quizType: 'MASS_EXAM',
      startTime: '2026-12-01T08:00:00Z',
      endTime: '2026-12-01T09:00:00Z',
    }

    vi.spyOn(apiClient, 'get').mockResolvedValue({ data: { modules: [] } })
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValue({ data: { warmed: true } })

    render(
      <QueryClientProvider client={makeClient()}>
        <QuizFormModal courseId="c1" quiz={existingMassQuiz} open onClose={() => {}} />
      </QueryClientProvider>,
    )

    expect(await screen.findByText('Lịch thi tập trung (MASS_EXAM)')).toBeInTheDocument()
    expect(screen.getByText(/Tự động khóa 1 lần làm cho Thi tập trung/)).toBeInTheDocument()

    const prewarmBtn = screen.getByRole('button', { name: /Làm nóng đề \(Pre-warm\)/ })
    fireEvent.click(prewarmBtn)

    await waitFor(() => expect(postSpy).toHaveBeenCalledWith('/api/admin/quizzes/qz-mass-1/prewarm'))
    expect(await screen.findByText('Đã làm nóng cache đề thi thành công.')).toBeInTheDocument()
  })

  it('OpsPage renders examSubmissionQueue depth card and toggles Exam Panic Mode with reason & confirmation', async () => {
    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/admin/ops/status') {
        return {
          data: {
            outbox: { pending: 2, processed: 100, failed: 0, oldestPendingAgeSeconds: 1 },
            notificationQueue: { name: 'notif', messages: 3, consumers: 2 },
            deadLetterQueue: { name: 'dlq', messages: 0, consumers: 1 },
            examSubmissionQueue: 47,
            examPanicMode: false,
          },
        }
      }
      if (url === '/api/admin/ops/exam-panic') {
        return { data: { enabled: false, reason: null, since: null } }
      }
      return { data: {} }
    })

    const putSpy = vi.spyOn(apiClient, 'put').mockResolvedValue({
      data: { enabled: true, reason: 'Thi tập trung 500 CCU', since: '2026-11-29T15:00:00Z' },
    })

    render(
      <QueryClientProvider client={makeClient()}>
        <OpsPage />
      </QueryClientProvider>,
    )

    expect(await screen.findByText('47')).toBeInTheDocument()
    expect(screen.getByText('Hàng đợi nộp bài thi')).toBeInTheDocument()
    expect(screen.getByText('Đang TẮT')).toBeInTheDocument()

    const reasonInput = screen.getByLabelText('Lý do Exam Panic Mode')
    fireEvent.change(reasonInput, { target: { value: 'Thi tập trung 500 CCU' } })
    fireEvent.click(screen.getByRole('button', { name: /Bật Exam Panic Mode/ }))

    expect(await screen.findByText(/Xác nhận BẬT Exam Panic Mode/)).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Xác nhận bật' }))

    await waitFor(() =>
      expect(putSpy).toHaveBeenCalledWith('/api/admin/ops/exam-panic', {
        enabled: true,
        reason: 'Thi tập trung 500 CCU',
      }),
    )
  })
})
