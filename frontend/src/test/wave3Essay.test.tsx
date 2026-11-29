import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor, act } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { useState } from 'react'
import { MarkdownEditor, countEssayMetrics } from '../components/MarkdownEditor'
import { AssignmentsTab } from '../pages/student/course-viewer/AssignmentsTab'
import { GradingTab } from '../pages/teacher/course-view/GradingTab'
import { PendingGradingPage } from '../pages/teacher/PendingGradingPage'
import { AuthProvider } from '../auth/AuthContext'
import { apiClient } from '../lib/apiClient'
import { tokenStore } from '../lib/tokenStore'
import type {
  AppealResponse,
  MeResponse,
  MySubmissionResponse,
  PendingGradingResponse,
  RubricCriterionResponse,
  StudentAssignmentResponse,
  SubmissionForGradingResponse,
  TeacherAssignmentResponse,
} from '../types/api'

function makeClient() {
  return new QueryClient({
    defaultOptions: {
      queries: { retry: false },
      mutations: { retry: false },
    },
  })
}

function ControlledEditor({ initial = '' }: { initial?: string }) {
  const [val, setVal] = useState(initial)
  return <MarkdownEditor value={val} onChange={setVal} />
}

describe('Wave 3 Essay, Claim/Lock, Rubric & Appeals UI', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    localStorage.clear()
    sessionStorage.clear()
    tokenStore.clear()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('1. MarkdownEditor toolbar formats text, toggles Preview via <Markdown />, and highlights >=50 Vietnamese Unicode words & >=300 chars', () => {
    render(<ControlledEditor />)

    const textarea = screen.getByLabelText('Trình soạn thảo Markdown') as HTMLTextAreaElement
    expect(screen.getByTestId('markdown-word-char-count')).toHaveTextContent('0 từ · 0 ký tự')
    expect(screen.getByTestId('markdown-target-status')).toHaveTextContent('Mục tiêu: ≥ 50 từ, ≥ 300 ký tự')

    // Toolbar buttons insert Markdown formatting
    fireEvent.click(screen.getByRole('button', { name: 'Tiêu đề' }))
    expect(textarea.value).toContain('## Tiêu đề')

    fireEvent.change(textarea, { target: { value: 'Trí tuệ nhân tạo' } })
    textarea.setSelectionRange(0, 16)
    fireEvent.click(screen.getByRole('button', { name: 'In đậm' }))
    expect(textarea.value).toBe('**Trí tuệ nhân tạo**')

    fireEvent.change(textarea, { target: { value: 'luận điểm' } })
    textarea.setSelectionRange(0, 9)
    fireEvent.click(screen.getByRole('button', { name: 'In nghiêng' }))
    expect(textarea.value).toBe('*luận điểm*')

    fireEvent.change(textarea, { target: { value: '' } })
    fireEvent.click(screen.getByRole('button', { name: 'Danh sách' }))
    expect(textarea.value).toBe('- Mục danh sách')

    fireEvent.change(textarea, { target: { value: 'const x = 1' } })
    textarea.setSelectionRange(0, 11)
    fireEvent.click(screen.getByRole('button', { name: 'Khối mã' }))
    expect(textarea.value).toContain('```\nconst x = 1\n```')

    // 60 Vietnamese words but only 230 non-whitespace chars -> still below 300-char target
    const shortChars50Words = Array.from({ length: 10 }, () => 'giáo dục trực tuyến hiện đại').join(' ')
    fireEvent.change(textarea, { target: { value: shortChars50Words } })
    expect(screen.getByTestId('markdown-word-char-count')).toHaveTextContent('60 từ · 230 ký tự')
    expect(screen.getByTestId('markdown-target-status')).toHaveTextContent('Mục tiêu: ≥ 50 từ, ≥ 300 ký tự')

    // Build Vietnamese essay with >= 50 words and >= 300 non-whitespace chars
    const vietnameseEssayBody = Array.from({ length: 10 }, () => 'phương pháp học tập trực tuyến tương tác').join(' ')
    const metrics = countEssayMetrics(vietnameseEssayBody)
    expect(metrics.words).toBe(80)
    expect(metrics.chars).toBeGreaterThanOrEqual(300)

    const markdownEssay = `## Mở bài\n\n**Quan điểm chính** của bài viết.\n\n${vietnameseEssayBody}`
    fireEvent.change(textarea, { target: { value: markdownEssay } })

    expect(screen.getByTestId('markdown-target-status')).toHaveTextContent('Đạt mục tiêu (≥ 50 từ, ≥ 300 ký tự)')

    // Switch to Preview tab and verify <Markdown /> renders elements (not raw markdown syntax)
    fireEvent.click(screen.getByRole('tab', { name: 'Xem trước' }))
    const preview = screen.getByTestId('markdown-preview')
    expect(preview.querySelector('h2')?.textContent).toBe('Mở bài')
    expect(preview.querySelector('strong')?.textContent).toBe('Quan điểm chính')
  })

  it('2. Student AssignmentsTab renders MarkdownEditor, PDF/DOCX extracted counts, CLAIMED lock banner, and saved rubricScores', async () => {
    const claimedAssignment: StudentAssignmentResponse = {
      id: 'a-claimed',
      courseId: 'c1',
      lessonId: null,
      title: 'Bài luận giữa kỳ',
      instructions: 'Phân tích kiến trúc hệ thống',
      deadline: null,
      maxSubmissions: 3,
      allowLateSubmission: false,
      allowText: true,
      allowFiles: true,
      maxScore: 10,
      submissionCount: 1,
      canSubmit: true,
      graded: true,
      score: 8.5,
    }

    const openAssignment: StudentAssignmentResponse = {
      ...claimedAssignment,
      id: 'a-open',
      title: 'Bài tập tự do',
      graded: false,
      score: null,
      submissionCount: 0,
    }

    const claimedSubmission: MySubmissionResponse = {
      id: 'sub-1',
      textContent: '## Phần 1\n\nNội dung **bài làm** của học viên.',
      submissionCount: 1,
      status: 'CLAIMED',
      submittedAt: '2026-11-29T09:00:00Z',
      late: false,
      claimedBy: 'inst-1',
      claimedByName: 'Thầy Nguyễn Văn A',
      claimExpiresAt: '2026-11-29T10:30:00Z',
      files: [
        {
          id: 'file-1',
          fileName: 'bai-luan.pdf',
          fileType: 'application/pdf',
          fileSize: 24500,
          uploadStatus: 'AVAILABLE',
          extractedWordCount: 120,
          extractedCharCount: 680,
        },
      ],
      score: 8.5,
      feedback: 'Lập luận tốt',
      rubricScores: [
        {
          criterionId: 'crit-1',
          criterionTitle: 'Cấu trúc bài viết',
          maxPoints: 5,
          awardedPoints: 4.5,
          comment: 'Rõ ràng, mạch lạc',
          position: 0,
        },
        {
          criterionId: 'crit-2',
          criterionTitle: 'Dẫn chứng thực tế',
          maxPoints: 5,
          awardedPoints: 4,
          comment: null,
          position: 1,
        },
      ],
    }

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/assignments?courseId=c1') return { data: [claimedAssignment, openAssignment] }
      if (url === '/api/assignments/a-claimed/my-submission') return { status: 200, data: claimedSubmission }
      if (url === '/api/assignments/a-open/my-submission') return { status: 204, data: null }
      if (url === '/api/assignments/a-claimed/rubric' || url === '/api/assignments/a-open/rubric') return { data: [] }
      return { data: [] }
    })

    render(
      <QueryClientProvider client={makeClient()}>
        <AssignmentsTab courseId="c1" />
      </QueryClientProvider>,
    )

    const toggleBtns = await screen.findAllByRole('button', { name: 'Xem / Nộp bài' })
    fireEvent.click(toggleBtns[0])

    expect(await screen.findByText(/Bài nộp đang được giảng viên nhận chấm — tạm khóa nộp lại/)).toBeInTheDocument()
    expect(screen.getByText(/Thầy Nguyễn Văn A/)).toBeInTheDocument()
    // Submitted Markdown rendered as HTML elements
    expect(screen.getByText('Phần 1').tagName).toBe('H2')
    expect(screen.getByText('bài làm').tagName).toBe('STRONG')
    // Extracted counts on file chip
    expect(screen.getByText('120 từ · 680 ký tự')).toBeInTheDocument()
    // Saved rubric breakdown
    expect(screen.getByText('Chi tiết điểm Rubric')).toBeInTheDocument()
    expect(screen.getByText('Cấu trúc bài viết')).toBeInTheDocument()
    expect(screen.getByText('4.5/5')).toBeInTheDocument()
    expect(screen.getByText('Rõ ràng, mạch lạc')).toBeInTheDocument()
    // Resubmission prevented while CLAIMED
    expect(screen.queryByRole('button', { name: 'Nộp lại' })).toBeNull()

    // Open un-claimed assignment and verify MarkdownEditor + PDF/DOCX requirement note
    fireEvent.click(toggleBtns[1])
    expect(await screen.findByLabelText('Trình soạn thảo Markdown')).toBeInTheDocument()
    expect(screen.getByText(/Hỗ trợ \.pdf, \.docx có văn bản tìm kiếm được \(≥ 50 từ, ≥ 300 ký tự\)/)).toBeInTheDocument()
  })

  it('3a. Teacher GradingTab claim -> 30m countdown -> 5m heartbeat -> rubric scoring with lockToken -> release', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    vi.setSystemTime(new Date('2026-11-29T10:00:00Z'))

    const teacherAssignment: TeacherAssignmentResponse = {
      id: 'a1',
      title: 'Tiểu luận cuối khóa',
      instructions: null,
      deadline: null,
      maxScore: 10,
      submissionCount: 1,
    }

    const rubric: RubricCriterionResponse[] = [
      { id: 'c1', assignmentId: 'a1', title: 'Lập luận', description: null, maxPoints: 6, position: 0, createdAt: '2026-11-29T00:00:00Z' },
      { id: 'c2', assignmentId: 'a1', title: 'Trình bày', description: null, maxPoints: 4, position: 1, createdAt: '2026-11-29T00:00:00Z' },
    ]

    let currentSub: SubmissionForGradingResponse = {
      submissionId: 'sub-1',
      studentId: 'stu-1',
      studentName: 'Lê Thị B',
      studentEmail: 'b@oep.local',
      textContent: '## Bài viết\n\n**Nội dung** chi tiết.',
      submissionCount: 1,
      status: 'SUBMITTED',
      submittedAt: '2026-11-29T08:00:00Z',
      late: false,
      files: [],
      score: null,
      feedback: null,
      version: 1,
      anonymous: false,
      rubricScores: [
        { criterionId: 'c1', criterionTitle: 'Lập luận', maxPoints: 6, awardedPoints: 4, comment: 'Khá ổn', position: 0 },
      ],
    }

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/assignments/by-course/c1') return { data: [teacherAssignment] }
      if (url === '/api/assignments/a1/submissions') return { data: [currentSub] }
      if (url === '/api/assignments/a1/rubric') return { data: rubric }
      return { data: [] }
    })

    const postSpy = vi.spyOn(apiClient, 'post').mockImplementation(async (url) => {
      if (url === '/api/submissions/sub-1/claim') {
        const claimResp = {
          submissionId: 'sub-1',
          claimedBy: 'inst-1',
          claimedAt: '2026-11-29T10:00:00Z',
          claimExpiresAt: '2026-11-29T10:30:00Z',
          lockToken: 'lock-uuid-123',
          version: 2,
        }
        currentSub = {
          ...currentSub,
          status: 'CLAIMED',
          claimedBy: 'inst-1',
          claimedByName: 'GV 1',
          claimedAt: claimResp.claimedAt,
          claimExpiresAt: claimResp.claimExpiresAt,
          version: 2,
        }
        return { data: claimResp }
      }
      if (url === '/api/submissions/sub-1/claim/heartbeat') {
        return {
          data: {
            submissionId: 'sub-1',
            claimedBy: 'inst-1',
            claimedAt: '2026-11-29T10:00:00Z',
            claimExpiresAt: '2026-11-29T10:35:00Z',
            lockToken: 'lock-uuid-123',
            version: 2,
          },
        }
      }
      if (url === '/api/submissions/sub-1/claim/release') {
        currentSub = { ...currentSub, status: 'SUBMITTED', claimedBy: null, claimedByName: null, claimExpiresAt: null }
        return { data: {} }
      }
      if (url === '/api/submissions/sub-1/grade') {
        currentSub = { ...currentSub, status: 'GRADED', score: 7.5, version: 3 }
        return { data: {} }
      }
      return { data: {} }
    })

    const { unmount } = render(
      <QueryClientProvider client={makeClient()}>
        <GradingTab courseId="c1" currentUserId="inst-1" />
      </QueryClientProvider>,
    )

    fireEvent.click(await screen.findByRole('button', { name: 'Xem bài nộp' }))

    // Markdown rendered in teacher view + rubric hydrated from saved rubricScores
    expect(await screen.findByText('Bài viết')).toBeInTheDocument()
    expect((screen.getByLabelText('Điểm tiêu chí Lập luận') as HTMLInputElement).value).toBe('4')

    // Click claim button
    fireEvent.click(screen.getByRole('button', { name: /Nhận chấm \(khóa 30p\)/ }))

    await waitFor(() => expect(postSpy).toHaveBeenCalledWith('/api/submissions/sub-1/claim'))
    expect(await screen.findByTestId('claim-countdown-sub-1')).toHaveTextContent('30:00')

    // Advance 5 minutes -> triggers heartbeat
    await act(async () => {
      vi.advanceTimersByTime(5 * 60 * 1000)
    })
    await waitFor(() =>
      expect(postSpy).toHaveBeenCalledWith('/api/submissions/sub-1/claim/heartbeat', { lockToken: 'lock-uuid-123' }),
    )

    // Test release button
    fireEvent.click(screen.getByRole('button', { name: /Hủy khóa/ }))
    await waitFor(() =>
      expect(postSpy).toHaveBeenCalledWith('/api/submissions/sub-1/claim/release', { lockToken: 'lock-uuid-123' }),
    )

    // Re-claim then grade with rubricScores + lockToken
    fireEvent.click(await screen.findByRole('button', { name: /Nhận chấm \(khóa 30p\)/ }))
    await screen.findByTestId('claim-countdown-sub-1')

    fireEvent.change(screen.getByLabelText('Điểm tiêu chí Trình bày'), { target: { value: '3.5' } })
    fireEvent.change(screen.getByPlaceholderText('Nhận xét cho học sinh'), { target: { value: 'Tốt' } })
    fireEvent.click(screen.getByRole('button', { name: 'Chấm điểm' }))

    await waitFor(() =>
      expect(postSpy).toHaveBeenCalledWith(
        '/api/submissions/sub-1/grade',
        expect.objectContaining({
          score: 7.5,
          feedback: 'Tốt',
          version: 2,
          lockToken: 'lock-uuid-123',
          rubricScores: [
            expect.objectContaining({ criterionId: 'c1', awardedPoints: 4, comment: 'Khá ổn' }),
            expect.objectContaining({ criterionId: 'c2', awardedPoints: 3.5 }),
          ],
        }),
      ),
    )

    // Unmount cleanly without errors
    unmount()
  })

  it('3b. Teacher GradingTab disables grading inputs when submission is CLAIMED by another instructor', async () => {
    const teacherAssignment: TeacherAssignmentResponse = {
      id: 'a1',
      title: 'Bài tập khóa',
      instructions: null,
      deadline: null,
      maxScore: 10,
      submissionCount: 1,
    }
    const subClaimedByOther: SubmissionForGradingResponse = {
      submissionId: 'sub-other',
      studentId: 'stu-2',
      studentName: 'Trần Văn C',
      studentEmail: 'c@oep.local',
      textContent: 'Nội dung bài làm',
      submissionCount: 1,
      status: 'CLAIMED',
      submittedAt: '2026-11-29T08:00:00Z',
      late: false,
      files: [],
      score: null,
      feedback: null,
      version: 2,
      anonymous: false,
      claimedBy: 'inst-2',
      claimedByName: 'Cô Phạm Thị D',
      claimExpiresAt: '2099-11-29T10:30:00Z',
    }

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/assignments/by-course/c1') return { data: [teacherAssignment] }
      if (url === '/api/assignments/a1/submissions') return { data: [subClaimedByOther] }
      if (url === '/api/assignments/a1/rubric') return { data: [] }
      return { data: [] }
    })

    render(
      <QueryClientProvider client={makeClient()}>
        <GradingTab courseId="c1" currentUserId="inst-1" />
      </QueryClientProvider>,
    )

    fireEvent.click(await screen.findByRole('button', { name: 'Xem bài nộp' }))
    expect(await screen.findByText(/Bài nộp đang được giảng viên khác giữ khóa chấm:/)).toBeInTheDocument()
    expect(screen.getByText('Cô Phạm Thị D')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Chấm điểm' })).toBeDisabled()
    expect(screen.getByPlaceholderText('Nhận xét cho học sinh')).toBeDisabled()
  })

  it('4a. PendingGradingPage enables Root Admin fallback appeal form when canResolve=true, shows high-delta >15% badge & CLAIMED pending info', async () => {
    tokenStore.setTokens('access', 'refresh')
    const rootAdmin: MeResponse = {
      id: 'admin-root',
      email: 'root@oep.local',
      role: 'ADMIN',
      fullName: 'Root Admin',
      mustChangePassword: false,
      accountStatus: 'ACTIVE',
      isRootAdmin: true,
    }
    const pendingRows: PendingGradingResponse[] = [
      {
        submissionId: 'sub-claimed',
        assignmentId: 'a1',
        assignmentTitle: 'Bài luận',
        courseId: 'c1',
        courseTitle: 'Ngữ văn',
        studentName: 'Học viên 1',
        studentEmail: 'hv1@oep.local',
        status: 'CLAIMED',
        late: false,
        submittedAt: '2026-11-29T08:00:00Z',
        claimedBy: 'inst-1',
        claimedByName: 'Thầy Hoàng',
        claimExpiresAt: '2026-11-29T10:30:00Z',
      },
    ]
    const appeals: AppealResponse[] = [
      {
        id: 'ap-1',
        targetType: 'ASSIGNMENT_SUBMISSION',
        targetId: 'sub-1',
        targetTitle: 'Bài luận',
        courseId: 'c1',
        courseTitle: 'Ngữ văn',
        studentName: 'Học viên 1',
        studentEmail: 'hv1@oep.local',
        reason: 'Xin xem lại tiêu chí 2',
        status: 'OPEN',
        response: null,
        createdAt: '2026-11-29T09:00:00Z',
        resolvedAt: null,
        canResolve: true,
        deltaPercent: 20,
        highDeltaAlert: true,
      },
      {
        id: 'ap-2',
        targetType: 'ASSIGNMENT_SUBMISSION',
        targetId: 'sub-2',
        targetTitle: 'Bài tập 2',
        courseId: 'c2',
        courseTitle: 'Toán',
        studentName: 'Học viên 2',
        studentEmail: 'hv2@oep.local',
        reason: 'Cộng nhầm điểm',
        status: 'OPEN',
        response: null,
        createdAt: '2026-11-29T09:05:00Z',
        resolvedAt: null,
        canResolve: false,
      },
    ]

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/auth/me') return { data: rootAdmin }
      if (url === '/api/gradebook/pending-grading') return { data: pendingRows }
      if (url === '/api/attempts/pending-essays') return { data: [] }
      if (url === '/api/appeals') return { data: appeals }
      return { data: [] }
    })

    render(
      <QueryClientProvider client={makeClient()}>
        <MemoryRouter>
          <AuthProvider>
            <PendingGradingPage />
          </AuthProvider>
        </MemoryRouter>
      </QueryClientProvider>,
    )

    // Root Admin fallback notice & editable controls for ap-1 (canResolve=true)
    expect(await screen.findByText(/Chế độ Root Admin xử lý ngoại lệ cuối cùng/)).toBeInTheDocument()
    expect(screen.getByPlaceholderText('Phản hồi cho học sinh (bắt buộc)')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Chấp nhận' })).toBeInTheDocument()
    // ap-2 (canResolve=false) is blocked for Root Admin when another instructor exists
    expect(screen.getByText(/Môn học vẫn còn giảng viên độc lập khác — Root Admin không được phép xử lý phúc khảo này/)).toBeInTheDocument()
    // High-delta > 15% warning badge
    expect(screen.getByText(/Lệch > 15% \(20\.0%\)/)).toBeInTheDocument()
    // CLAIMED owner & expiry in pending assignments table
    expect(screen.getByText(/Đang khóa bởi: Thầy Hoàng/)).toBeInTheDocument()
  })

  it('4b. PendingGradingPage keeps normal Admin (isRootAdmin=false) read-only for appeals', async () => {
    tokenStore.setTokens('access', 'refresh')
    const normalAdmin: MeResponse = {
      id: 'admin-2',
      email: 'admin@oep.local',
      role: 'ADMIN',
      fullName: 'Normal Admin',
      mustChangePassword: false,
      accountStatus: 'ACTIVE',
      isRootAdmin: false,
    }
    const appeals: AppealResponse[] = [
      {
        id: 'ap-1',
        targetType: 'ASSIGNMENT_SUBMISSION',
        targetId: 'sub-1',
        targetTitle: 'Bài luận',
        courseId: 'c1',
        courseTitle: 'Ngữ văn',
        studentName: 'Học viên 1',
        studentEmail: 'hv1@oep.local',
        reason: 'Xin xem lại',
        status: 'OPEN',
        response: null,
        createdAt: '2026-11-29T09:00:00Z',
        resolvedAt: null,
        canResolve: true,
        deltaPercent: 18.5,
        highDeltaAlert: true,
      },
    ]

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/auth/me') return { data: normalAdmin }
      if (url === '/api/gradebook/pending-grading') return { data: [] }
      if (url === '/api/attempts/pending-essays') return { data: [] }
      if (url === '/api/appeals') return { data: appeals }
      return { data: [] }
    })

    render(
      <QueryClientProvider client={makeClient()}>
        <MemoryRouter>
          <AuthProvider>
            <PendingGradingPage />
          </AuthProvider>
        </MemoryRouter>
      </QueryClientProvider>,
    )

    expect(await screen.findByText(/Đang chờ giáo viên phụ trách xử lý/)).toBeInTheDocument()
    expect(screen.queryByPlaceholderText('Phản hồi cho học sinh (bắt buộc)')).toBeNull()
    expect(screen.getByText(/Lệch > 15% \(18\.5%\)/)).toBeInTheDocument()
  })
})
