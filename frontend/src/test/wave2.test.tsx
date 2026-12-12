import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent, waitFor, act } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { unzipSync } from 'fflate'
import { apiClient } from '../lib/apiClient'
import { buildSampleCourseZip, downloadSampleCourseZip } from '../lib/sampleCourseZip'
import * as uploadHelper from '../lib/uploadWithProgress'
import { parseImportEntries } from '../pages/admin/course-detail/ContentTab'
import { ImportWorkbenchModal } from '../pages/admin/course-detail/ImportWorkbenchModal'
<<<<<<< HEAD
import { StudentCoursesPage as CataloguePage } from '../pages/student/StudentCoursesPage'
=======
import { StudentCoursesPage } from '../pages/student/StudentCoursesPage'
>>>>>>> origin/prod
import { CourseViewerPage } from '../pages/student/CourseViewerPage'
import { LessonView } from '../pages/student/learn/LessonView'
import { HlsVideo, type VideoPlayerController } from '../pages/student/learn/HlsVideo'
import { useVideoProgress } from '../pages/student/learn/useVideoProgress'
import { CourseQaTab } from '../components/CourseQaTab'
import { QuizzesTab } from '../pages/student/course-viewer/QuizzesTab'
import { AssignmentsTab } from '../pages/student/course-viewer/AssignmentsTab'
import { ContentTab } from '../pages/teacher/course-view/ContentTab'
import { GradingTab } from '../pages/teacher/course-view/GradingTab'
import type {
  CourseContentResponse,
  CourseOutlineResponse,
  MessageResponse,
  RubricCriterionResponse,
  StudentAssignmentResponse,
  StudentCourseResponse,
  StudentQuizResponse,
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

describe('Wave 2 frontend features', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    localStorage.clear()
  })

  it('(a) CourseViewerPage renders Archived Static banner, fair-use counter/warning, Fast-Track badge, and redeems Extension Code', async () => {
    const outline: CourseOutlineResponse = {
      courseId: 'c1',
      enrollmentId: 'enr-1',
      title: 'Lập trình Web nâng cao',
      enrollmentStatus: 'ARCHIVED_STATIC',
      readOnly: true,
      learningMode: 'SEQUENTIAL',
      accessExpiresAt: '2026-11-20T10:00:00Z',
      effectivelyArchived: true,
      archivedMonthlyWatchedSeconds: 45000, // 12h 30m (>= 80% of 54000s)
      archivedMonthlyLimitSeconds: 54000,
      modules: [
        {
          id: 'm1',
          title: 'Chương 1',
          description: null,
          position: 1,
          lessons: [
            {
              id: 'l1',
              title: 'Bài 1: Tổng quan',
              description: 'Giới thiệu',
              position: 1,
              required: true,
              locked: false,
              progressStatus: 'IN_PROGRESS',
              watchedPercent: 0,
              timeSpentSeconds: 0,
              completionRequirement: null,
              contents: [{ id: 'cnt-1', contentType: 'TEXT', title: 'Đọc', textContent: 'Nội dung bài học', externalUrl: null, fileName: null, mimeType: null, durationSeconds: null, uploadStatus: 'AVAILABLE', transcodeStatus: null }],
              fastTracked: true,
            },
          ],
        },
      ],
    }

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/courses/c1/outline') return { data: outline }
      if (url === '/api/quizzes?courseId=c1') return { data: [] }
      if (url === '/api/assignments?courseId=c1') return { data: [] }
      if (url === '/api/courses/c1/messages') return { data: [] }
      if (url === '/api/lessons/l1/notes') return { data: { content: '' } }
      return { data: [] }
    })
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValue({ data: { status: 'ACTIVE' } })

    const qc = makeClient()
    const invalidateSpy = vi.spyOn(qc, 'invalidateQueries')

    render(
      <QueryClientProvider client={qc}>
        <MemoryRouter initialEntries={['/student/courses/c1?lesson=l1']}>
          <Routes>
            <Route path="/student/courses/:courseId" element={<CourseViewerPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )

    expect(await screen.findByText(/Chế độ Lưu trữ tĩnh \(ARCHIVED_STATIC — Chỉ đọc\)/)).toBeInTheDocument()
    expect(screen.getByText(/12g 30p \/ 15g 00p \(83%\)/)).toBeInTheDocument()
    expect(screen.getByText(/Đã sử dụng ≥ 80% hạn mức xem video tháng này/)).toBeInTheDocument()
    expect(screen.getAllByText(/Fast-Track \(Pre-test ≥ 85%\)/).length).toBeGreaterThanOrEqual(1)
    expect(screen.queryByRole('button', { name: /AI Tutor/i })).toBeNull()

    const input = screen.getByPlaceholderText('Nhập mã gia hạn (Extension Code)')
    fireEvent.change(input, { target: { value: 'ext-2026' } })
    fireEvent.click(screen.getByRole('button', { name: 'Gia hạn' }))

    await waitFor(() =>
      expect(postSpy).toHaveBeenCalledWith('/api/enrollments/enr-1/extend', { code: 'EXT-2026' }),
    )
    expect(await screen.findByText(/Gia hạn truy cập thành công!/)).toBeInTheDocument()
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['student', 'courses', 'c1', 'outline'] })
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['student', 'quizzes', 'c1'] })
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['student', 'assignments', 'c1'] })
  })

  it('(b) LessonView displays Fast-Track badge, doc-read confirm button & requirement line, and invalidates student progress key', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValue({ data: [] })
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValue({
      data: { docReadAt: '2026-11-29T09:15:00Z' },
    })
    const patchSpy = vi.spyOn(apiClient, 'patch').mockResolvedValue({ data: {} })

    const qc = makeClient()
    const invalidateSpy = vi.spyOn(qc, 'invalidateQueries')

    render(
      <QueryClientProvider client={qc}>
        <MemoryRouter>
          <LessonView
            courseId="c1"
            lesson={{
              id: 'l1',
              moduleId: 'm1',
              moduleTitle: 'Chương 1',
              title: 'Bài 1: Tài liệu đọc',
              description: null,
              position: 1,
              required: true,
              locked: false,
              progressStatus: 'IN_PROGRESS',
              watchedPercent: 0,
              timeSpentSeconds: 10,
              fastTracked: true,
              docReadAt: null,
              completionRequirement: {
                minimumTimeSeconds: 60,
                minVideoPercentage: 80,
                requireQuiz: false,
                requireAssignment: false,
                requireDocRead: true,
              },
              contents: [
                {
                  id: 'cnt-txt',
                  contentType: 'TEXT',
                  title: 'Tài liệu lý thuyết',
                  textContent: 'Nội dung cần đọc kỹ.',
                  externalUrl: null,
                  fileName: null,
                  mimeType: null,
                  durationSeconds: null,
                  uploadStatus: 'AVAILABLE',
                  transcodeStatus: null,
                },
              ],
            }}
            prev={null}
            next={null}
            onGo={() => {}}
            quizzes={[]}
            assignments={[]}
            readOnly={false}
          />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    expect(screen.getByText('Fast-Track (Pre-test ≥ 85%)')).toBeInTheDocument()
    expect(screen.getByText('Xác nhận đã đọc tài liệu bài học')).toBeInTheDocument()

    const confirmBtn = screen.getByRole('button', { name: /Xác nhận đã đọc tài liệu/i })
    fireEvent.click(confirmBtn)

    await waitFor(() => expect(postSpy).toHaveBeenCalledWith('/api/lessons/l1/doc-read'))
    expect(await screen.findByText(/Đã xác nhận đã đọc tài liệu/)).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: /Hoàn thành bài học/i }))
    await waitFor(() =>
      expect(patchSpy).toHaveBeenCalledWith('/api/lessons/l1/progress', { status: 'COMPLETED' }),
    )
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['student', 'progress'] })
  })

  it('(c) CourseQaTab attaches videoTimestampSeconds and triggers onSeekTimestamp when MM:SS badge is clicked', async () => {
    const messages: MessageResponse[] = [
      {
        id: 'msg-1',
        senderId: 'u1',
        senderName: 'Nguyễn Văn A',
        senderRole: 'STUDENT',
        lessonId: 'l1',
        content: 'Đoạn này giải thích chưa rõ',
        createdAt: '2026-11-29T08:00:00Z',
        attachments: [],
        videoTimestampSeconds: 125,
      },
    ]
    vi.spyOn(apiClient, 'get').mockResolvedValue({ data: messages })
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValue({
      data: {
        id: 'msg-2',
        senderId: 'u1',
        senderName: 'Nguyễn Văn A',
        senderRole: 'STUDENT',
        lessonId: 'l1',
        content: 'Hỏi tại mốc 75s',
        createdAt: '2026-11-29T08:05:00Z',
        attachments: [],
        videoTimestampSeconds: 75,
      },
    })
    const seekSpy = vi.fn()

    render(
      <QueryClientProvider client={makeClient()}>
        <CourseQaTab
          courseId="c1"
          lessonId="l1"
          getVideoTimestamp={() => 75}
          onSeekTimestamp={seekSpy}
        />
      </QueryClientProvider>,
    )

    const tsBadge = await screen.findByRole('button', { name: /02:05/ })
    fireEvent.click(tsBadge)
    expect(seekSpy).toHaveBeenCalledWith(125)

    expect(screen.getByText('Gắn mốc video hiện tại')).toBeInTheDocument()
    const input = screen.getByPlaceholderText('Nhập câu hỏi hoặc câu trả lời...')
    fireEvent.change(input, { target: { value: 'Hỏi tại mốc 75s' } })
    fireEvent.submit(input.closest('form')!)

    await waitFor(() =>
      expect(postSpy).toHaveBeenCalledWith('/api/courses/c1/messages', {
        content: 'Hỏi tại mốc 75s',
        lessonId: 'l1',
        videoTimestampSeconds: 75,
      }),
    )
  })

  it('(d) Teacher ContentTab submits Content/Rubric Flag Issue via modal', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValue({ data: [] })
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValue({ data: { id: 'flag-1' } })

    const courseContent: CourseContentResponse = {
      courseId: 'c1',
      title: 'Khóa học mẫu',
      modules: [
        {
          id: 'm1',
          title: 'Module 1',
          description: null,
          position: 1,
          lessons: [
            {
              id: 'l1',
              title: 'Bài 1: Biến và kiểu dữ liệu',
              description: null,
              position: 1,
              required: true,
              contents: [
                {
                  id: 'cnt-1',
                  contentType: 'TEXT',
                  title: 'Tóm tắt bài',
                  textContent: 'Nội dung',
                  externalUrl: null,
                  fileName: null,
                  uploadStatus: 'AVAILABLE',
                },
              ],
            },
          ],
        },
      ],
    }

    render(
      <QueryClientProvider client={makeClient()}>
        <ContentTab content={courseContent} />
      </QueryClientProvider>,
    )

    const flagButtons = screen.getAllByRole('button', { name: /Báo lỗi nội dung \/ Rubric/i })
    // Second button belongs to ContentView (LESSON_CONTENT)
    fireEvent.click(flagButtons[1])

    expect(screen.getByRole('dialog')).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText('Loại vấn đề'), { target: { value: 'RUBRIC_ISSUE' } })
    fireEvent.change(screen.getByLabelText('Mô tả chi tiết lỗi'), {
      target: { value: 'Rubric thiếu tiêu chí chấm điểm code style' },
    })
    fireEvent.click(screen.getByRole('button', { name: 'Gửi báo lỗi' }))

    await waitFor(() =>
      expect(postSpy).toHaveBeenCalledWith('/api/instructors/courses/c1/content-flags', {
        targetType: 'LESSON_CONTENT',
        targetId: 'cnt-1',
        category: 'RUBRIC_ISSUE',
        description: 'Rubric thiếu tiêu chí chấm điểm code style',
      }),
    )
    expect(await screen.findByText(/Đã gửi báo lỗi nội dung cho Admin xử lý/)).toBeInTheDocument()
  })

  it('(e) StudentCoursesPage reads ?courseId=&code= deep-link and displays ARCHIVED_STATIC badge', async () => {
    const courses: StudentCourseResponse[] = [
      {
        id: 'c1',
        title: 'Khóa QR Deep Link',
        description: null,
        subjectName: 'Toán',
        capacity: null,
        learningMode: 'SEQUENTIAL',
        feeAmount: null,
        enrolled: false,
        waitlisted: false,
        completed: false,
        archivedStatic: true,
        prerequisites: [],
        phase: 'ONGOING',
        startAt: null,
        endAt: null,
        instructors: [],
      },
      {
        id: 'c2',
        title: 'Khóa đã lưu trữ',
        description: null,
        subjectName: 'CNTT',
        capacity: null,
        learningMode: 'SEQUENTIAL',
        feeAmount: null,
        enrolled: true,
        waitlisted: false,
        completed: false,
        archivedStatic: false,
        prerequisites: [],
        phase: 'ONGOING',
        startAt: null,
        endAt: null,
        instructors: [],
      },
    ]
    vi.spyOn(apiClient, 'get').mockImplementation((url: string) =>
      Promise.resolve({ data: url === '/api/enrollments/progress' ? [] : courses }) as never,
    )

    render(
      <QueryClientProvider client={makeClient()}>
        <MemoryRouter initialEntries={['/student/my-courses?courseId=c1&code=qr2026']}>
          <StudentCoursesPage />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    expect(await screen.findByText(/Lưu trữ \(chỉ đọc\)/)).toBeInTheDocument()
    expect(await screen.findByText('Nhập mã khóa học: Khóa QR Deep Link')).toBeInTheDocument()
    expect(screen.getByPlaceholderText('VD: KB7GJ4FE')).toHaveValue('QR2026')
  })

  it('QuizzesTab displays quizType badges, weightPercent, and allows only MINI_QUIZ in archived mode', async () => {
    const quizzes: StudentQuizResponse[] = [
      {
        id: 'q1',
        courseId: 'c1',
        lessonId: null,
        title: 'Kiểm tra giữa kỳ',
        description: null,
        timeLimitSeconds: 1800,
        deadline: null,
        maxAttempts: 2,
        gradingPolicy: 'HIGHEST',
        locked: false,
        attemptsUsed: 0,
        canAttempt: true,
        bestScore: null,
        quizType: 'POST_TEST',
        weightPercent: 40,
      },
      {
        id: 'q2',
        courseId: 'c1',
        lessonId: 'l1',
        title: 'Ôn tập nhanh',
        description: null,
        timeLimitSeconds: 300,
        deadline: null,
        maxAttempts: 5,
        gradingPolicy: 'LATEST',
        locked: false,
        attemptsUsed: 0,
        canAttempt: true,
        bestScore: null,
        quizType: 'MINI_QUIZ',
        weightPercent: 0,
      },
    ]
    vi.spyOn(apiClient, 'get').mockResolvedValue({ data: quizzes })

    render(
      <QueryClientProvider client={makeClient()}>
        <QuizzesTab courseId="c1" archived />
      </QueryClientProvider>,
    )

    expect(await screen.findByText('POST_TEST (Sau bài)')).toBeInTheDocument()
    expect(screen.getByText('MINI_QUIZ (Luyện tập)')).toBeInTheDocument()
    expect(screen.getByText(/Trọng số: 40%/)).toBeInTheDocument()

    expect(screen.getByRole('button', { name: 'Đã khóa (Lưu trữ)' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Làm bài' })).toBeEnabled()
  })

  it('HlsVideo handles ARCHIVED_FAIR_USE_EXCEEDED by pausing and exposes seekTo controller', async () => {
    const pauseSpy = vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => {})
    vi.spyOn(apiClient, 'post').mockRejectedValue({
      isAxiosError: true,
      response: {
        status: 429,
        data: {
          code: 'ARCHIVED_FAIR_USE_EXCEEDED',
          message: 'Đã hết 15 giờ xem miễn phí trong tháng.',
        },
      },
    })

    const controllerHolder: { current: VideoPlayerController | null } = { current: null }
    const { container } = render(
      <HlsVideo
        hlsPath="/api/hls/c1/master.m3u8"
        fallbackUrl="https://cdn.example.com/v.mp4"
        onPercent={() => {}}
        lessonId="l1"
        contentId="cnt-1"
        onControllerReady={(ctrl) => {
          controllerHolder.current = ctrl
        }}
      />,
    )

    const video = container.querySelector('video')!
    expect(controllerHolder.current).not.toBeNull()
    act(() => {
      controllerHolder.current?.seekTo(42)
    })
    expect(video.currentTime).toBe(42)
    expect(controllerHolder.current?.getCurrentTime()).toBe(42)

    fireEvent.play(video)
    expect(await screen.findByRole('alert')).toHaveTextContent('Đã hết 15 giờ xem miễn phí trong tháng.')
    expect(pauseSpy).toHaveBeenCalled()
  })

  it('useVideoProgress skips PATCH /video-progress for uploaded VIDEO and sends PATCH for YouTube LINK', () => {
    const patchSpy = vi.spyOn(apiClient, 'patch').mockResolvedValue({ data: {} })
    const qc = makeClient()

    function Harness({ skip }: { skip: boolean }) {
      const report = useVideoProgress('c1', 'l1', true, skip)
      return (
        <div>
          <button type="button" onClick={() => report(25, 'VIDEO')}>video</button>
          <button type="button" onClick={() => report(25, 'LINK')}>link</button>
        </div>
      )
    }

    const { rerender } = render(
      <QueryClientProvider client={qc}>
        <Harness skip={false} />
      </QueryClientProvider>,
    )

    fireEvent.click(screen.getByRole('button', { name: 'video' }))
    expect(patchSpy).not.toHaveBeenCalled()

    fireEvent.click(screen.getByRole('button', { name: 'link' }))
    expect(patchSpy).toHaveBeenCalledWith('/api/lessons/l1/video-progress', { percent: 25 })

    patchSpy.mockClear()
    rerender(
      <QueryClientProvider client={qc}>
        <Harness skip={true} />
      </QueryClientProvider>,
    )
    fireEvent.click(screen.getByRole('button', { name: 'link' }))
    expect(patchSpy).not.toHaveBeenCalled()
  })

  it('Student AssignmentsTab and Teacher GradingTab display Rubric criteria and criterion breakdown', async () => {
    const rubric: RubricCriterionResponse[] = [
      { id: 'r1', assignmentId: 'a1', title: 'Kiến trúc rõ ràng', description: 'Tách module hợp lý', maxPoints: 6, position: 1, createdAt: '2026-11-01T00:00:00Z' },
      { id: 'r2', assignmentId: 'a1', title: 'Kiểm thử đầy đủ', description: 'Unit test đạt chuẩn', maxPoints: 4, position: 2, createdAt: '2026-11-01T00:00:00Z' },
    ]
    const studentAssignment: StudentAssignmentResponse = {
      id: 'a1',
      courseId: 'c1',
      lessonId: null,
      title: 'Đồ án giữa kỳ',
      instructions: 'Nộp PDF',
      deadline: null,
      maxSubmissions: 2,
      allowLateSubmission: false,
      allowText: true,
      allowFiles: false,
      maxScore: 10,
      submissionCount: 0,
      canSubmit: true,
      graded: false,
      score: null,
    }
    const teacherAssignment: TeacherAssignmentResponse = {
      id: 'a1',
      title: 'Đồ án giữa kỳ',
      instructions: null,
      deadline: null,
      maxScore: 10,
      submissionCount: 1,
    }
    const submissions: SubmissionForGradingResponse[] = [
      {
        submissionId: 'sub-1',
        studentId: null,
        studentName: 'Học viên ẩn danh #1',
        studentEmail: null,
        textContent: 'Bài làm của em',
        submissionCount: 1,
        status: 'SUBMITTED',
        submittedAt: '2026-11-29T07:00:00Z',
        late: false,
        files: [],
        score: null,
        feedback: null,
        version: 1,
        anonymous: true,
      },
    ]

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/assignments?courseId=c1') return { data: [studentAssignment] }
      if (url === '/api/assignments/a1/my-submission') return { status: 204, data: null }
      if (url === '/api/assignments/a1/rubric') return { data: rubric }
      if (url === '/api/assignments/by-course/c1') return { data: [teacherAssignment] }
      if (url === '/api/assignments/a1/submissions') return { data: submissions }
      return { data: [] }
    })

    const qc = makeClient()
    const { unmount } = render(
      <QueryClientProvider client={qc}>
        <AssignmentsTab courseId="c1" />
      </QueryClientProvider>,
    )

    fireEvent.click(await screen.findByRole('button', { name: 'Xem / Nộp bài' }))
    expect(await screen.findByText('Tiêu chí chấm điểm (Rubric)')).toBeInTheDocument()
    expect(screen.getByText('Kiến trúc rõ ràng')).toBeInTheDocument()
    expect(screen.getByText('Tách module hợp lý')).toBeInTheDocument()

    unmount()

    render(
      <QueryClientProvider client={makeClient()}>
        <GradingTab courseId="c1" />
      </QueryClientProvider>,
    )

    fireEvent.click(await screen.findByRole('button', { name: 'Xem bài nộp' }))
    expect(await screen.findByText('Chấm điểm theo tiêu chí Rubric')).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText('Điểm tiêu chí Kiến trúc rõ ràng'), { target: { value: '5' } })
    fireEvent.change(screen.getByLabelText('Điểm tiêu chí Kiểm thử đầy đủ'), { target: { value: '3.5' } })
    expect(screen.getByDisplayValue('8.5')).toBeInTheDocument()
  })

  it('builds a valid sample course ZIP and exposes template download & naming guide in ImportWorkbenchModal', async () => {
    const zipBytes = buildSampleCourseZip()
    const unzipped = unzipSync(zipBytes)
    const entries = Object.keys(unzipped)
      .filter((p) => !p.endsWith('/'))
      .map((path) => ({ path }))

    const parsed = parseImportEntries(entries)
    expect(parsed.modules).toHaveLength(2)
    expect(parsed.modules[0].title).toBe('01_Chuong_1_Gioi_thieu')
    expect(parsed.modules[0].lessons).toHaveLength(2)
    expect(parsed.modules[1].lessons).toHaveLength(1)
    expect(parsed.unassigned).toHaveLength(0)

    const createObjectUrlSpy = vi.fn(() => 'blob:mock-sample')
    const revokeObjectUrlSpy = vi.fn()
    Object.defineProperty(URL, 'createObjectURL', { configurable: true, writable: true, value: createObjectUrlSpy })
    Object.defineProperty(URL, 'revokeObjectURL', { configurable: true, writable: true, value: revokeObjectUrlSpy })
    const clickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})

    downloadSampleCourseZip()
    expect(createObjectUrlSpy).toHaveBeenCalledTimes(1)
    expect(clickSpy).toHaveBeenCalledTimes(1)
    expect(revokeObjectUrlSpy).toHaveBeenCalledWith('blob:mock-sample')

    vi.spyOn(apiClient, 'get').mockResolvedValue({ data: [] })
    render(
      <QueryClientProvider client={makeClient()}>
        <ImportWorkbenchModal courseId="c1" open onClose={() => {}} />
      </QueryClientProvider>,
    )

    expect(await screen.findByText('Hướng dẫn đặt tên thư mục / file .ZIP')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Tải file ZIP mẫu' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Sao chép cấu trúc mẫu' })).toBeInTheDocument()
    expect(screen.getByText(/01_Chuong_1_Gioi_thieu/)).toBeInTheDocument()
  })

  it('reads ZIP central directory upfront and extracts files lazily one-by-one during upload', async () => {
    if (!Blob.prototype.arrayBuffer) {
      Blob.prototype.arrayBuffer = function arrayBuffer() {
        return new Promise<ArrayBuffer>((resolve, reject) => {
          const reader = new FileReader()
          reader.onload = () => resolve(reader.result as ArrayBuffer)
          reader.onerror = () => reject(reader.error)
          reader.readAsArrayBuffer(this)
        })
      }
    }
    const zipBytes = buildSampleCourseZip()
    const zipCopy = new Uint8Array(zipBytes.byteLength)
    zipCopy.set(zipBytes)
    const zipFile = new File([zipCopy], 'course.zip', { type: 'application/zip' })

    let contentSeq = 0
    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/admin/courses/c1/learning-outcomes') return { data: [] }
      if (url === '/api/admin/courses/c1/modules') {
        return {
          data: [
            { id: 'm1', courseId: 'c1', title: '01_Chuong_1_Gioi_thieu', description: null, position: 0, isDefault: false },
            { id: 'm2', courseId: 'c1', title: '02_Chuong_2_Thuc_hanh', description: null, position: 1, isDefault: false },
          ],
        }
      }
      if (url === '/api/admin/modules/m1/lessons') {
        return {
          data: [
            { id: 'l1', moduleId: 'm1', title: '01_Bai_1_Tong_quan', description: null, position: 0, required: true },
            { id: 'l2', moduleId: 'm1', title: '02_Bai_2_Tai_lieu_doc', description: null, position: 1, required: true },
          ],
        }
      }
      if (url === '/api/admin/modules/m2/lessons') {
        return {
          data: [
            { id: 'l3', moduleId: 'm2', title: '01_Bai_1_Vi_du_minh_hoa', description: null, position: 0, required: true },
          ],
        }
      }
      return { data: [] }
    })

    const requestedNames: string[] = []
    vi.spyOn(apiClient, 'post').mockImplementation(async (url, body) => {
      if (url === '/api/admin/courses/c1/import-structure') {
        return { data: { createdOutcomes: 0, createdModules: 2, createdLessons: 3 } }
      }
      if (url.endsWith('/contents')) {
        contentSeq += 1
        return { data: { id: `cnt-${contentSeq}` } }
      }
      if (url.endsWith('/upload-url')) {
        requestedNames.push((body as { fileName: string }).fileName)
        return { data: { uploadUrl: 'http://minio/upload', objectKey: 'obj/k', expiresInSeconds: 600 } }
      }
      return { data: {} }
    })

    const uploadedBlobs: Blob[] = []
    vi.spyOn(uploadHelper, 'uploadWithProgress').mockImplementation(async (_url, blob) => {
      uploadedBlobs.push(blob)
    })

    const { container } = render(
      <QueryClientProvider client={makeClient()}>
        <ImportWorkbenchModal courseId="c1" open onClose={() => {}} />
      </QueryClientProvider>,
    )

    const zipInput = container.querySelector('input[type="file"][accept=".zip,application/zip"]') as HTMLInputElement
    expect(zipInput).not.toBeNull()

    await act(async () => {
      fireEvent.change(zipInput, { target: { files: [zipFile] } })
    })

    await screen.findByText('Xem trước cấu trúc (2 chương)')
    expect(screen.getByDisplayValue('01_Chuong_1_Gioi_thieu')).toBeInTheDocument()
    expect(screen.getByDisplayValue('02_Chuong_2_Thuc_hanh')).toBeInTheDocument()
    expect(uploadedBlobs).toHaveLength(0)

    fireEvent.click(screen.getByRole('button', { name: 'Bắt đầu Import & Tải lên' }))

    await waitFor(() => {
      expect(screen.getByText(/Tiến độ tải lên: 3\/3 tệp hoàn tất/)).toBeInTheDocument()
    })
    expect(uploadedBlobs).toHaveLength(3)
    expect(requestedNames).toEqual([
      '01_huong_dan_thay_video_va_phu_de.md',
      '01_tai_lieu_mau.md',
      '01_bai_tap_mau.md',
    ])
    for (const b of uploadedBlobs) {
      expect(b.size).toBeGreaterThan(20)
    }
    const firstText = new TextDecoder().decode(await uploadedBlobs[0].arrayBuffer())
    expect(firstText).toContain('Hướng dẫn thay thế Video')
  })
})
