import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import QRCode from 'qrcode'
import { apiClient } from '../lib/apiClient'
import { CertificatePage } from '../pages/student/CertificatePage'
import { VerifyCertificatePage } from '../pages/VerifyCertificatePage'
import { CompletionPanel } from '../pages/student/learn/CompletionPanel'
import { CourseDetailPage } from '../pages/admin/CourseDetailPage'
import { AnalyticsTab } from '../pages/admin/course-detail/AnalyticsTab'
import { ReportsPage } from '../pages/admin/ReportsPage'
import type {
  CertificateResponse,
  CourseAnalyticsResponse,
  CourseCompletionResponse,
  CourseResponse,
  CourseSurveyMeResponse,
  MistakeCacheEntry,
  ReportOverview,
} from '../types/api'

function makeClient() {
  return new QueryClient({
    defaultOptions: {
      queries: { retry: false },
      mutations: { retry: false },
    },
  })
}

const SAMPLE_OB3_JSON: Record<string, unknown> = {
  '@context': [
    'https://www.w3.org/ns/credentials/v2',
    'https://purl.imsglobal.org/spec/ob/v3p0/context-3.0.3.json',
  ],
  type: ['VerifiableCredential', 'OpenBadgeCredential'],
  issuer: { id: 'https://oep.local/api/public/open-badges/issuer', name: 'OEP' },
  credentialSubject: {
    id: 'urn:oep:learner:sha256-anon',
    name: 'Nguyễn Văn A',
    achievement: { name: 'Lập trình Web Nâng Cao' },
  },
}

describe('Wave 4 Open Badges 3.0, CSAT/NPS Survey & Admin Course Analytics', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('CertificatePage renders QR, RS256 badge, finalPercent, JSON-LD viewer, and downloads open-badge JSON', async () => {
    const qrSpy = vi
      .spyOn(QRCode, 'toDataURL')
      .mockImplementation((async () => 'data:image/png;base64,MOCKQR') as never)
    const cert: CertificateResponse = {
      id: 'cert-1',
      certificateNumber: 'CERT-OB3-999',
      issuedAt: '2026-11-30T00:00:00Z',
      studentFullName: 'Nguyễn Văn A',
      studentEmail: null,
      courseTitle: 'Lập trình Web Nâng Cao',
      subjectName: 'CNTT',
      finalPercent: 92.5,
      revoked: false,
      signatureValid: true,
      badgeKid: 'oep-rsa-2026',
      openBadgeJson: SAMPLE_OB3_JSON,
    }

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/enrollments/enr-1/certificate') return { data: cert }
      return { data: {} }
    })

    const createObjectURL = vi.fn().mockReturnValue('blob:mock-ob3')
    const revokeObjectURL = vi.fn()
    Object.defineProperty(URL, 'createObjectURL', { value: createObjectURL, configurable: true })
    Object.defineProperty(URL, 'revokeObjectURL', { value: revokeObjectURL, configurable: true })
    const clickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})

    render(
      <QueryClientProvider client={makeClient()}>
        <MemoryRouter initialEntries={['/student/enrollments/enr-1/certificate']}>
          <Routes>
            <Route path="/student/enrollments/:enrollmentId/certificate" element={<CertificatePage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )

    expect(await screen.findByText('Chữ ký số RS256 hợp lệ')).toBeInTheDocument()
    expect(screen.getByText(/Điểm tổng kết: 92.5%/)).toBeInTheDocument()
    expect(screen.getByText('kid: oep-rsa-2026')).toBeInTheDocument()

    await waitFor(() =>
      expect(qrSpy).toHaveBeenCalledWith(
        `${window.location.origin}/verify-certificate?code=CERT-OB3-999`,
        expect.objectContaining({ width: 160 }),
      ),
    )
    expect(await screen.findByAltText('QR xác thực chứng chỉ CERT-OB3-999')).toHaveAttribute(
      'src',
      'data:image/png;base64,MOCKQR',
    )

    // Toggle JSON-LD viewer (<pre>)
    fireEvent.click(screen.getByRole('button', { name: /Xem JSON-LD/ }))
    const pre = await screen.findByText(/OpenBadgeCredential/)
    expect(pre.tagName).toBe('PRE')

    // Download JSON-LD
    fireEvent.click(screen.getByRole('button', { name: /Tải Open Badge 3.0 \(JSON-LD\)/ }))
    await waitFor(() => expect(createObjectURL).toHaveBeenCalledTimes(1))
    expect(clickSpy).toHaveBeenCalled()
    expect(revokeObjectURL).toHaveBeenCalledWith('blob:mock-ob3')
  })

  it('VerifyCertificatePage shows RS256 valid vs revoked status, fetches badge.json when missing, and NEVER renders studentEmail', async () => {
    vi.spyOn(QRCode, 'toDataURL').mockImplementation((async () => {
      throw new Error('no canvas in jsdom')
    }) as never)

    const validCert: CertificateResponse = {
      id: 'cert-v1',
      certificateNumber: 'CERT-VALID-1',
      issuedAt: '2026-11-30T00:00:00Z',
      studentFullName: 'Trần Thị B',
      studentEmail: 'leaked-email@secret.vn',
      courseTitle: 'Kiến trúc Microservices',
      subjectName: 'SE',
      finalPercent: 88,
      revoked: false,
      signatureValid: true,
      openBadgeJson: null,
      openBadgeUrl: '/api/certificates/verify/CERT-VALID-1/badge.json',
    }
    const revokedCert: CertificateResponse = {
      ...validCert,
      certificateNumber: 'CERT-REV-2',
      revoked: true,
      revocationReason: 'Phát hiện gian lận kỳ thi',
      signatureValid: false,
    }

    const getSpy = vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/certificates/verify/CERT-VALID-1') return { data: validCert }
      if (url === '/api/certificates/verify/CERT-VALID-1/badge.json') return { data: SAMPLE_OB3_JSON }
      if (url === '/api/certificates/verify/CERT-REV-2') return { data: revokedCert }
      return { data: {} }
    })

    const qc = makeClient()
    render(
      <QueryClientProvider client={qc}>
        <MemoryRouter initialEntries={['/verify-certificate?code=CERT-VALID-1']}>
          <Routes>
            <Route path="/verify-certificate" element={<VerifyCertificatePage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )

    expect(await screen.findByText('Chứng chỉ hợp lệ.')).toBeInTheDocument()
    expect(screen.getByText('Chữ ký số RS256 hợp lệ')).toBeInTheDocument()
    expect(screen.getByText(/Điểm tổng kết: 88%/)).toBeInTheDocument()
    expect(screen.getByText('Trần Thị B')).toBeInTheDocument()
    // Privacy check: studentEmail must NEVER appear
    expect(screen.queryByText(/leaked-email@secret\.vn/)).toBeNull()

    // View JSON-LD fetches badge.json endpoint
    fireEvent.click(screen.getByRole('button', { name: /Xem JSON-LD/ }))
    await waitFor(() => expect(getSpy).toHaveBeenCalledWith('/api/certificates/verify/CERT-VALID-1/badge.json'))
    expect(await screen.findByText(/VerifiableCredential/)).toBeInTheDocument()

    // Search a revoked certificate
    fireEvent.change(screen.getByPlaceholderText('VD: CERT-ABCD1234'), { target: { value: 'CERT-REV-2' } })
    fireEvent.click(screen.getByRole('button', { name: 'Kiểm tra' }))

    expect(await screen.findByText('Chứng chỉ đã thu hồi.')).toBeInTheDocument()
    expect(screen.getByText('Chứng chỉ đã thu hồi')).toBeInTheDocument()
    expect(screen.getByText(/Phát hiện gian lận kỳ thi/)).toBeInTheDocument()
    expect(screen.queryByText(/leaked-email@secret\.vn/)).toBeNull()
  })

  it('CompletionPanel lets eligible student submit CSAT + NPS survey, invalidates queries, and shows read-only receipt', async () => {
    let surveySubmitted = false
    const completionBefore: CourseCompletionResponse = {
      enrollmentStatus: 'ACTIVE',
      requiredLessons: 5,
      completedRequiredLessons: 5,
      quizzes: 2,
      attemptedQuizzes: 2,
      assignments: 1,
      submittedAssignments: 1,
      quizPercent: 90,
      assignmentPercent: 85,
      finalPercent: 88,
      passingPercent: 60,
      passed: true,
      pendingGrading: 0,
      waived: 0,
      phase: 'ONGOING',
      eligible: true,
      completed: false,
      surveySubmitted: false,
    }

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/courses/c-1/completion') {
        return {
          data: surveySubmitted
            ? { ...completionBefore, enrollmentStatus: 'COMPLETED', completed: true, surveySubmitted: true }
            : completionBefore,
        }
      }
      if (url === '/api/courses/c-1/survey/me') {
        const res: CourseSurveyMeResponse = surveySubmitted
          ? {
              submitted: true,
              eligible: true,
              survey: {
                id: 'srv-1',
                csatScore: 5,
                npsScore: 10,
                comment: 'Khóa học rất hữu ích!',
                submittedAt: '2026-11-30T01:00:00Z',
              },
            }
          : { submitted: false, eligible: true, survey: null }
        return { data: res }
      }
      return { data: {} }
    })

    const postSpy = vi.spyOn(apiClient, 'post').mockImplementation(async (url) => {
      if (url === '/api/courses/c-1/survey') {
        surveySubmitted = true
        return {
          data: {
            survey: {
              id: 'srv-1',
              csatScore: 5,
              npsScore: 10,
              comment: 'Khóa học rất hữu ích!',
              submittedAt: '2026-11-30T01:00:00Z',
            },
            completedNow: true,
            certificateNumber: 'CERT-NEW-001',
          },
        }
      }
      return { data: {} }
    })

    const qc = makeClient()
    const invalidateSpy = vi.spyOn(qc, 'invalidateQueries')

    render(
      <QueryClientProvider client={qc}>
        <MemoryRouter>
          <CompletionPanel courseId="c-1" />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    expect(await screen.findByText(/Khảo sát hoàn thành khóa học/)).toBeInTheDocument()

    // Select CSAT 5 stars & NPS 10 (Promoter)
    fireEvent.click(screen.getByRole('button', { name: 'Đánh giá 5 sao' }))
    fireEvent.click(screen.getByRole('button', { name: 'NPS 10' }))
    expect(screen.getByText('Promoter (9–10)')).toBeInTheDocument()

    // Also verify Detractor/Passive labels react when clicking 4 or 8
    fireEvent.click(screen.getByRole('button', { name: 'NPS 4' }))
    expect(screen.getByText('Detractor (0–6)')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'NPS 8' }))
    expect(screen.getByText('Passive (7–8)')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'NPS 10' }))

    fireEvent.change(screen.getByLabelText(/Góp ý thêm/), {
      target: { value: 'Khóa học rất hữu ích!' },
    })

    fireEvent.click(screen.getByRole('button', { name: /Gửi đánh giá & Hoàn tất khóa học/ }))

    await waitFor(() =>
      expect(postSpy).toHaveBeenCalledWith('/api/courses/c-1/survey', {
        csatScore: 5,
        npsScore: 10,
        comment: 'Khóa học rất hữu ích!',
      }),
    )

    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['student', 'completion', 'c-1'] })
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['student', 'survey', 'c-1'] })
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['student', 'certificates'] })

    expect(await screen.findByText('Bạn đã hoàn thành khóa học!')).toBeInTheDocument()
    expect(await screen.findByTestId('survey-receipt')).toBeInTheDocument()
    expect(screen.getByText('Đã ghi nhận')).toBeInTheDocument()
    expect(screen.getByText(/Khóa học rất hữu ích!/)).toBeInTheDocument()
  })

  it('AnalyticsTab renders all 5 analytics sections and MistakeCachePanel supports filter, edit, create, and delete', async () => {
    const analyticsData: CourseAnalyticsResponse = {
      courseId: 'c-analytics',
      lessonDropOff: [
        {
          lessonId: 'l1',
          moduleTitle: 'Chương 1',
          lessonTitle: 'Giới thiệu RAG',
          enrolledCount: 50,
          startedCount: 45,
          completedCount: 30,
          avgWatchedPercent: 78,
          completionRate: 60,
          dropOffRate: 40,
        },
      ],
      learningGain: {
        pairedStudentCount: 24,
        avgPrePercent: 52,
        avgPostPercent: 84,
        avgLearningGain: 32,
        normalizedGain: 0.67,
        distribution: [
          { bucket: '+0..20%', count: 6 },
          { bucket: '+21..40%', count: 14 },
        ],
      },
      loMasteryMap: [
        {
          learningOutcomeId: 'lo-1',
          code: 'LO1',
          title: 'Giải thích cơ chế Retrieval',
          bloomLevel: 'UNDERSTAND',
          questionCount: 4,
          answerCount: 80,
          correctRate: 85,
          masteryLevel: 'HIGH',
        },
        {
          learningOutcomeId: 'lo-2',
          code: 'LO2',
          title: 'Áp dụng Vector Search',
          bloomLevel: 'APPLY',
          questionCount: 3,
          answerCount: 60,
          correctRate: 48,
          masteryLevel: 'LOW',
        },
      ],
      csatNps: {
        responseCount: 20,
        avgCsat: 4.6,
        npsScore: 55,
        promoters: 13,
        passives: 5,
        detractors: 2,
        recentComments: [{ csatScore: 5, npsScore: 10, comment: 'Bài giảng rõ ràng', submittedAt: '2026-11-29T10:00:00Z' }],
      },
      aiFinOps: {
        totalTurns: 120,
        answeredTurns: 95,
        abstainedTurns: 15,
        fallbackTurns: 10,
        inputTokens: 45000,
        outputTokens: 12000,
        estimatedCostUsd: 0.0845,
        avgLatencyMs: 640,
        p95LatencyMs: 1450,
        mistakeCacheEntries: 8,
        mistakeCacheHits: 42,
        estimatedSavedTokens: 16800,
      },
    }

    let mistakeEntries: MistakeCacheEntry[] = [
      {
        id: 'mc-1',
        courseId: 'c-analytics',
        questionId: 'q-101',
        selectedOptionId: 'opt-wrong',
        questionText: 'Vector database nào dùng pgvector?',
        selectedOptionText: 'MongoDB',
        promptVersion: 'v1',
        explanation: 'MongoDB là document DB, không phải extension pgvector của PostgreSQL.',
        source: 'AI_GENERATED',
        hitCount: 18,
        model: 'llama-3.3-70b',
        createdAt: '2026-11-28T00:00:00Z',
        updatedAt: '2026-11-29T00:00:00Z',
      },
    ]

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/admin/courses/c-analytics/analytics') return { data: analyticsData }
      if (url === '/api/admin/courses/c-analytics/mistake-cache') return { data: mistakeEntries }
      return { data: {} }
    })

    const postSpy = vi.spyOn(apiClient, 'post').mockImplementation(async (url, body) => {
      if (url === '/api/admin/courses/c-analytics/mistake-cache') {
        const payload = body as { questionId: string; selectedOptionId: string; promptVersion?: string; explanation: string }
        const created: MistakeCacheEntry = {
          id: 'mc-2',
          courseId: 'c-analytics',
          questionId: payload.questionId,
          selectedOptionId: payload.selectedOptionId,
          questionText: 'HNSW là gì?',
          selectedOptionText: 'Thuật toán sắp xếp',
          promptVersion: payload.promptVersion ?? 'v1',
          explanation: payload.explanation,
          source: 'ADMIN_EDITED',
          hitCount: 0,
          createdAt: '2026-11-30T00:00:00Z',
          updatedAt: '2026-11-30T00:00:00Z',
        }
        mistakeEntries = [created, ...mistakeEntries]
        return { data: created }
      }
      return { data: {} }
    })

    const putSpy = vi.spyOn(apiClient, 'put').mockImplementation(async (url, body) => {
      const payload = body as { explanation: string }
      if (url === '/api/admin/courses/c-analytics/mistake-cache/mc-1') {
        mistakeEntries = mistakeEntries.map((m) =>
          m.id === 'mc-1' ? { ...m, explanation: payload.explanation, source: 'ADMIN_EDITED' } : m,
        )
        return { data: mistakeEntries[0] }
      }
      return { data: {} }
    })

    const deleteSpy = vi.spyOn(apiClient, 'delete').mockImplementation(async (url) => {
      if (url === '/api/admin/courses/c-analytics/mistake-cache/mc-1') {
        mistakeEntries = []
        return { data: {} }
      }
      return { data: {} }
    })

    render(
      <QueryClientProvider client={makeClient()}>
        <AnalyticsTab courseId="c-analytics" />
      </QueryClientProvider>,
    )

    // 1. Drop-off
    expect(await screen.findByText('1. Drop-off theo bài học')).toBeInTheDocument()
    expect(screen.getByText('Giới thiệu RAG')).toBeInTheDocument()
    expect(screen.getByText('40%')).toBeInTheDocument()

    // 2. Learning Gain
    expect(screen.getByText('2. Learning Gain (Post − Pre)')).toBeInTheDocument()
    expect(screen.getByText('52%')).toBeInTheDocument()
    expect(screen.getByText('84%')).toBeInTheDocument()
    expect(screen.getByText('+32%')).toBeInTheDocument()
    expect(screen.getByText('0.67')).toBeInTheDocument()

    // 3. LO Mastery
    expect(screen.getByText('3. LO Mastery Map')).toBeInTheDocument()
    expect(screen.getByText('LO1')).toBeInTheDocument()
    expect(screen.getByText('HIGH')).toBeInTheDocument()
    expect(screen.getByText('LOW')).toBeInTheDocument()

    // 4. CSAT & NPS
    expect(screen.getByText('4. CSAT & NPS')).toBeInTheDocument()
    expect(screen.getByText('4.6 / 5')).toBeInTheDocument()
    expect(screen.getByText('+55')).toBeInTheDocument()
    expect(screen.getByText(/Bài giảng rõ ràng/)).toBeInTheDocument()

    // 5. AI FinOps
    expect(screen.getByText('5. AI FinOps & Mistake Cache Summary')).toBeInTheDocument()
    expect(screen.getByText('$0.0845')).toBeInTheDocument()
    expect(screen.getByText('42 hits (8 mẫu)')).toBeInTheDocument()

    // 6. MistakeCachePanel: search filter, create, edit, then delete
    expect(await screen.findByText('Vector database nào dùng pgvector?')).toBeInTheDocument()
    const searchInput = screen.getByLabelText('Tìm kiếm mistake cache')
    fireEvent.change(searchInput, { target: { value: 'không tồn tại' } })
    expect(screen.getByText('Chưa có dữ liệu Mistake Cache phù hợp.')).toBeInTheDocument()
    fireEvent.change(searchInput, { target: { value: '' } })
    expect(screen.getByText('Vector database nào dùng pgvector?')).toBeInTheDocument()

    // Create new cache entry
    fireEvent.click(screen.getByRole('button', { name: /Thêm giải thích mẫu/ }))
    fireEvent.change(screen.getByLabelText('Question ID'), { target: { value: 'q-202' } })
    fireEvent.change(screen.getByLabelText('Selected Option ID'), { target: { value: 'opt-202' } })
    fireEvent.change(screen.getByLabelText(/Nội dung giải thích/), { target: { value: 'HNSW là chỉ mục đồ thị tìm kiếm vector gần đúng.' } })
    fireEvent.click(screen.getByRole('button', { name: 'Lưu cache' }))
    await waitFor(() =>
      expect(postSpy).toHaveBeenCalledWith('/api/admin/courses/c-analytics/mistake-cache', {
        questionId: 'q-202',
        selectedOptionId: 'opt-202',
        promptVersion: 'v1',
        explanation: 'HNSW là chỉ mục đồ thị tìm kiếm vector gần đúng.',
      }),
    )
    expect(await screen.findByText('HNSW là gì?')).toBeInTheDocument()

    // Edit mc-1
    fireEvent.click(screen.getAllByRole('button', { name: 'Sửa' })[1])
    const editTextarea = screen.getByLabelText('Chỉnh sửa giải thích')
    fireEvent.change(editTextarea, { target: { value: 'pgvector chạy trên PostgreSQL, hãy phân biệt với MongoDB.' } })
    fireEvent.click(screen.getByRole('button', { name: 'Lưu' }))

    await waitFor(() =>
      expect(putSpy).toHaveBeenCalledWith('/api/admin/courses/c-analytics/mistake-cache/mc-1', {
        explanation: 'pgvector chạy trên PostgreSQL, hãy phân biệt với MongoDB.',
      }),
    )

    // Delete cache entry mc-1
    fireEvent.click(screen.getAllByRole('button', { name: 'Xóa cache' })[1])
    await waitFor(() => expect(deleteSpy).toHaveBeenCalledWith('/api/admin/courses/c-analytics/mistake-cache/mc-1'))
    await waitFor(() => expect(screen.queryByText('Vector database nào dùng pgvector?')).toBeNull())
  })

  it('ReportsPage links to ?tab=analytics and CourseDetailPage renders AnalyticsTab on ?tab=analytics', async () => {
    const report: ReportOverview = {
      totalEnrollments: 10,
      activeEnrollments: 6,
      completedEnrollments: 4,
      dropouts: 0,
      overallCompletionRate: 40,
      overallDropoutRate: 0,
      courses: [
        {
          courseId: 'c-rpt-1',
          title: 'AI Thực Chiến',
          lifecycleStatus: 'PUBLISHED',
          active: 6,
          completed: 4,
          withdrawn: 0,
          removed: 0,
          waitlisted: 0,
          completionRate: 40,
          dropoutRate: 0,
        },
      ],
      instructors: [],
      months: [],
    }
    const course: CourseResponse = {
      id: 'c-rpt-1',
      subjectId: 's1',
      subjectName: 'AI',
      title: 'AI Thực Chiến',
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
    const emptyAnalytics: CourseAnalyticsResponse = {
      lessonDropOff: [],
      learningGain: { pairedStudentCount: 0, avgPrePercent: null, avgPostPercent: null, avgLearningGain: null, normalizedGain: null, distribution: [] },
      loMasteryMap: [],
      csatNps: { responseCount: 0, avgCsat: null, npsScore: null, promoters: 0, passives: 0, detractors: 0, recentComments: [] },
      aiFinOps: { totalTurns: 0, answeredTurns: 0, abstainedTurns: 0, fallbackTurns: 0, inputTokens: 0, outputTokens: 0, estimatedCostUsd: 0, mistakeCacheEntries: 0, mistakeCacheHits: 0, estimatedSavedTokens: 0 },
    }

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/admin/reports/overview') return { data: report }
      if (url === '/api/admin/courses/c-rpt-1') return { data: course }
      if (url === '/api/admin/courses/c-rpt-1/analytics') return { data: emptyAnalytics }
      if (url === '/api/admin/courses/c-rpt-1/mistake-cache') return { data: [] }
      return { data: [] }
    })

    render(
      <QueryClientProvider client={makeClient()}>
        <MemoryRouter initialEntries={['/admin/reports']}>
          <Routes>
            <Route path="/admin/reports" element={<ReportsPage />} />
            <Route path="/admin/courses/:courseId" element={<CourseDetailPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )

    const analyticsLink = await screen.findByRole('link', { name: 'Phân tích' })
    expect(analyticsLink).toHaveAttribute('href', '/admin/courses/c-rpt-1?tab=analytics')
    fireEvent.click(analyticsLink)

    expect(await screen.findByRole('tab', { name: 'Phân tích' })).toHaveAttribute('aria-selected', 'true')
    expect(await screen.findByText('1. Drop-off theo bài học')).toBeInTheDocument()
  })
})
