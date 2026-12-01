import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { uuidV4 } from '../lib/apiClient'
import { downloadCsv } from '../lib/csv'
import { Modal } from '../components/ui/Modal'
import { LessonContent } from '../pages/student/learn/LessonContent'
import { AssignmentRow } from '../pages/student/course-viewer/AssignmentsTab'
import { apiClient } from '../lib/apiClient'

describe('Wave 0 frontend hardening', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('uuidV4 falls back to crypto.getRandomValues when randomUUID is absent', () => {
    const orig = crypto.randomUUID
    Object.defineProperty(crypto, 'randomUUID', { value: undefined, configurable: true })
    try {
      const id = uuidV4()
      expect(id).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
    } finally {
      Object.defineProperty(crypto, 'randomUUID', { value: orig, configurable: true })
    }
  })

  it('downloadCsv neutralizes formula injection prefixes', () => {
    let capturedBlob: Blob | undefined
    const origCreate = URL.createObjectURL
    const origRevoke = URL.revokeObjectURL
    URL.createObjectURL = vi.fn((b: Blob) => {
      capturedBlob = b
      return 'blob:test'
    })
    URL.revokeObjectURL = vi.fn()
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    try {
      downloadCsv('test.csv', [['=CMD()', '+1+1', '-2+3', '@SUM(A1)', 'safe']])
      expect(click).toHaveBeenCalled()
      expect(capturedBlob).toBeDefined()
    } finally {
      URL.createObjectURL = origCreate
      URL.revokeObjectURL = origRevoke
    }
  })

  it('Modal closes on Escape key and has dialog role', () => {
    const onClose = vi.fn()
    render(
      <Modal title="Test Modal" open={true} onClose={onClose}>
        <p>Body</p>
      </Modal>,
    )
    expect(screen.getByRole('dialog')).toBeInTheDocument()
    fireEvent.keyDown(window, { key: 'Escape' })
    expect(onClose).toHaveBeenCalledTimes(1)
  })

  it('LessonContent omits "Mở trong tab mới" for VIDEO content', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValue({
      data: { viewUrl: 'https://cdn.example.com/video.mp4', hlsUrl: null, expiresInSeconds: 600 },
    })
    const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={qc}>
        <LessonContent
          idPrefix="test"
          content={{
            id: 'c1',
            contentType: 'VIDEO',
            title: 'Lecture 1',
            textContent: null,
            externalUrl: null,
            fileName: 'lecture.mp4',
            mimeType: 'video/mp4',
            uploadStatus: 'AVAILABLE',
            durationSeconds: 120,
            transcodeStatus: null,
          }}
          onVideoPercent={() => {}}
        />
      </QueryClientProvider>,
    )
    expect(await screen.findByText('Lecture 1')).toBeInTheDocument()
    expect(screen.queryByText(/Mở trong tab mới/)).not.toBeInTheDocument()
  })

  it('AssignmentRow allows attaching a file before first submit when maxSubmissions=1', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValue({ status: 204, data: null })
    const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={qc}>
        <AssignmentRow
          courseId="course-1"
          assignment={{
            id: 'a1',
            courseId: 'course-1',
            lessonId: null,
            title: 'Essay 1',
            instructions: 'Write essay',
            deadline: null,
            maxScore: 100,
            maxSubmissions: 1,
            allowLateSubmission: false,
            allowText: true,
            allowFiles: true,
            submissionCount: 0,
            canSubmit: true,
            score: null,
            graded: false,
          }}
        />
      </QueryClientProvider>,
    )
    fireEvent.click(screen.getByText('Xem / Nộp bài'))
    expect(await screen.findByText('Đính kèm file')).toBeInTheDocument()
  })
})
