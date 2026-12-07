import type { Page, Route } from '@playwright/test'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
export const EVIDENCE_DIR = path.resolve(__dirname, '../../../docs/testing/evidence')
export const SCREENSHOTS_DIR = path.join(EVIDENCE_DIR, 'screenshots')
export const VIDEOS_DIR = path.join(EVIDENCE_DIR, 'videos')

export function ensureEvidenceDirs() {
  fs.mkdirSync(SCREENSHOTS_DIR, { recursive: true })
  fs.mkdirSync(VIDEOS_DIR, { recursive: true })
}

export interface MockAccount {
  id: string
  email: string
  fullName: string
  role: 'STUDENT' | 'INSTRUCTOR' | 'ADMIN'
  accountStatus: 'ACTIVE' | 'PENDING_VERIFICATION' | 'DISABLED' | 'DORMANT'
  isRootAdmin: boolean
  mustChangePassword: boolean
  phone: string | null
  organization: string | null
  bio: string | null
}

export interface MockWavesState {
  accounts: Record<string, MockAccount>
  tokenToEmail: Record<string, string>
  examPanic: { enabled: boolean; reason: string | null; since: string | null }
  enrolledNewCourse: boolean
  aiMessages: Array<{
    id: string
    role: 'USER' | 'ASSISTANT'
    content: string
    answer_status: string
    citations: Array<{
      chunk_id: string
      lesson_id: string
      lesson_title: string
      content_id: string
      content_title: string
      content_type: string
      location: string
      excerpt: string
    }>
    created_at: string
  }>
  aiQuotaRemaining: number
  pendingEssays: Array<{
    answerId: string
    attemptId: string
    courseId: string
    courseTitle: string
    quizId: string
    quizTitle: string
    studentId: string
    studentName: string
    studentEmail?: string
    questionId: string
    questionText: string
    textAnswer: string
    maxPoints: number
    submittedAt: string
  }>
  appeals: Array<{
    id: string
    courseId: string
    courseTitle: string
    studentId: string
    studentName: string
    targetType: 'QUIZ_ATTEMPT' | 'ASSIGNMENT_SUBMISSION'
    targetId: string
    targetTitle: string
    reason: string
    status: 'OPEN' | 'ACCEPTED' | 'REJECTED'
    response: string | null
    canResolve: boolean
    deltaPercent: number | null
    highDeltaAlert: boolean
    createdAt: string
  }>
  lastGradedEssayPayload: { answerId: string; score: number; feedback: string | null } | null
  contentFlags: Array<{ id: string; targetType: string; category: string; description: string }>
}

export async function installWavesMockBackend(page: Page): Promise<MockWavesState> {
  ensureEvidenceDirs()

  const nowIso = '2026-12-07T06:30:00.000Z'
  const state: MockWavesState = {
    accounts: {
      'alice@oep.vn': {
        id: 'u-alice-001',
        email: 'alice@oep.vn',
        fullName: 'Alice Nguyễn',
        role: 'STUDENT',
        accountStatus: 'ACTIVE',
        isRootAdmin: false,
        mustChangePassword: false,
        phone: '0901112222',
        organization: 'Đại học Bách Khoa',
        bio: 'Hồ sơ PII riêng tư của Alice',
      },
      'bob@oep.vn': {
        id: 'u-bob-002',
        email: 'bob@oep.vn',
        fullName: 'Bob Trần',
        role: 'STUDENT',
        accountStatus: 'ACTIVE',
        isRootAdmin: false,
        mustChangePassword: false,
        phone: '0989998888',
        organization: 'Đại học Quốc Gia',
        bio: 'Hồ sơ của Bob',
      },
      'teacher@oep.vn': {
        id: 'u-teacher-001',
        email: 'teacher@oep.vn',
        fullName: 'TS. Lê Giảng Viên',
        role: 'INSTRUCTOR',
        accountStatus: 'ACTIVE',
        isRootAdmin: false,
        mustChangePassword: false,
        phone: '0912345678',
        organization: 'Khoa CNTT',
        bio: 'Giảng viên phụ trách AI & Giải tích',
      },
      'rootadmin@oep.vn': {
        id: 'u-admin-001',
        email: 'rootadmin@oep.vn',
        fullName: 'Quản Trị Gốc OEP',
        role: 'ADMIN',
        accountStatus: 'ACTIVE',
        isRootAdmin: true,
        mustChangePassword: false,
        phone: '0900000001',
        organization: 'Ban Quản Trị OEP',
        bio: 'Root Administrator',
      },
    },
    tokenToEmail: {},
    examPanic: { enabled: false, reason: null, since: null },
    enrolledNewCourse: false,
    aiMessages: [],
    aiQuotaRemaining: 18,
    pendingEssays: [
      {
        answerId: 'ans-essay-1',
        attemptId: 'att-essay-1',
        courseId: 'course-1',
        courseTitle: 'Giải tích & Tối ưu hóa AI',
        quizId: 'quiz-1',
        quizTitle: 'Kiểm tra Chương 1: Đạo hàm',
        studentId: 'u-alice-001',
        studentName: 'Học viên ẩn danh #A19F',
        questionId: 'q-essay-1',
        questionText: 'Trình bày ý nghĩa hình học của vector Gradient trong thuật toán Gradient Descent.',
        textAnswer: 'Vector Gradient chỉ hướng tăng nhanh nhất của hàm mục tiêu; bước cập nhật đi ngược hướng Gradient để cực tiểu hóa hàm mất mát.',
        maxPoints: 10,
        submittedAt: nowIso,
      },
    ],
    appeals: [
      {
        id: 'appeal-1',
        courseId: 'course-1',
        courseTitle: 'Giải tích & Tối ưu hóa AI',
        studentId: 'u-bob-002',
        studentName: 'Học viên ẩn danh #B42C',
        targetType: 'ASSIGNMENT_SUBMISSION',
        targetId: 'sub-1',
        targetTitle: 'Bài luận Tuần 2: Chuỗi Taylor',
        reason: 'Em đã chứng minh đầy đủ phần dư Lagrange ở mục 3, kính mong thầy cô chấm phúc khảo độc lập.',
        status: 'OPEN',
        response: null,
        canResolve: true,
        deltaPercent: 18.5,
        highDeltaAlert: true,
        createdAt: nowIso,
      },
    ],
    lastGradedEssayPayload: null,
    contentFlags: [],
  }

  function json(route: Route, body: unknown, status = 200) {
    return route.fulfill({
      status,
      contentType: 'application/json; charset=utf-8',
      body: JSON.stringify(body),
    })
  }

  function currentUserFromAuth(route: Route): MockAccount {
    const auth = route.request().headers()['authorization'] ?? ''
    const token = auth.replace(/^Bearer\s+/i, '').trim()
    const email = state.tokenToEmail[token] ?? 'alice@oep.vn'
    return state.accounts[email] ?? state.accounts['alice@oep.vn']
  }

  await page.route(
    (url) => url.pathname.startsWith('/api/'),
    async (route) => {
      const req = route.request()
      const method = req.method().toUpperCase()
      const url = new URL(req.url())
      const p = url.pathname

      // --- Public & Certificate Verification ---
      if (method === 'GET' && p === '/api/public/overview') {
        return json(route, {
          stats: { courses: 12, lessons: 148, students: 1250, instructors: 18 },
          courses: [
            {
              id: 'course-1',
              title: 'Giải tích & Tối ưu hóa AI',
              description: 'Nền tảng toán học cho học sâu và RAG.',
              subjectName: 'Khoa học máy tính',
              feeAmount: 0,
              learningMode: 'SEQUENTIAL',
              lessonCount: 12,
            },
          ],
        })
      }

      if (method === 'GET' && p === '/api/certificates/verify/OEP-2026-0001') {
        return json(route, {
          id: 'cert-001',
          certificateNumber: 'OEP-2026-0001',
          studentFullName: 'Alice Nguyễn',
          courseTitle: 'Kiến trúc Microservices & Cloud Native',
          subjectName: 'Kỹ thuật phần mềm',
          issuedAt: nowIso,
          revoked: false,
          signatureValid: true,
          finalPercent: 94.5,
          badgeKid: 'oep-ob3-rs256-2026',
          openBadgeUrl: '/api/certificates/verify/OEP-2026-0001/badge.json',
          openBadgeJson: {
            '@context': ['https://www.w3.org/ns/credentials/v2', 'https://purl.imsglobal.org/spec/ob/v3p0/context-3.0.3.json'],
            type: ['VerifiableCredential', 'OpenBadgeCredential'],
            name: 'Kiến trúc Microservices & Cloud Native',
            issuer: { id: 'https://oep.edu.vn/api/public/open-badges/issuer', name: 'Online Education Platform' },
            credentialSubject: { id: 'urn:uuid:u-alice-001', achievement: { name: 'Microservices Mastery' } },
          },
        })
      }

      // --- Auth & OTP ---
      if (method === 'POST' && p === '/api/auth/register') {
        const body = req.postDataJSON() as { email: string; fullName: string }
        const email = body.email.trim().toLowerCase()
        state.accounts[email] = {
          id: 'u-reg-999',
          email,
          fullName: body.fullName,
          role: 'STUDENT',
          accountStatus: 'PENDING_VERIFICATION',
          isRootAdmin: false,
          mustChangePassword: false,
          phone: null,
          organization: null,
          bio: null,
        }
        return json(route, {
          userId: 'u-reg-999',
          email,
          accountStatus: 'PENDING_VERIFICATION',
          verificationRequired: true,
        }, 201)
      }

      if (method === 'POST' && p === '/api/auth/verify-email') {
        const body = req.postDataJSON() as { email?: string; otp?: string }
        const email = (body.email ?? 'newstudent@oep.vn').trim().toLowerCase()
        if (body.otp && body.otp !== '123456') {
          return json(route, { code: 'INVALID_OTP', message: 'Mã OTP không chính xác.' }, 400)
        }
        if (state.accounts[email]) {
          state.accounts[email].accountStatus = 'ACTIVE'
        }
        const tok = `tok-${email}-${Date.now()}`
        state.tokenToEmail[tok] = email
        return json(route, {
          accessToken: tok,
          refreshToken: `ref-${email}`,
          expiresInSeconds: 900,
          role: 'STUDENT',
          mustChangePassword: false,
        })
      }

      if (method === 'POST' && p === '/api/auth/login') {
        const body = req.postDataJSON() as { email: string }
        const email = body.email.trim().toLowerCase()
        const acc = state.accounts[email]
        if (!acc) {
          return json(route, { code: 'INVALID_CREDENTIALS', message: 'Email hoặc mật khẩu không đúng.' }, 401)
        }
        if (acc.accountStatus === 'DISABLED') {
          return json(route, { code: 'ACCOUNT_DISABLED', message: 'Tài khoản đã bị tạm ngưng.' }, 403)
        }
        const tok = `tok-${email}-${Date.now()}`
        state.tokenToEmail[tok] = email
        return json(route, {
          accessToken: tok,
          refreshToken: `ref-${email}`,
          expiresInSeconds: 900,
          role: acc.role,
          mustChangePassword: acc.mustChangePassword,
        })
      }

      if (method === 'POST' && p === '/api/auth/logout') {
        return json(route, { ok: true })
      }

      if (method === 'GET' && p === '/api/auth/me') {
        const acc = currentUserFromAuth(route)
        return json(route, {
          id: acc.id,
          email: acc.email,
          fullName: acc.fullName,
          role: acc.role,
          accountStatus: acc.accountStatus,
          isRootAdmin: acc.isRootAdmin,
          mustChangePassword: acc.mustChangePassword,
        })
      }

      if (method === 'GET' && p === '/api/users/me/profile') {
        const acc = currentUserFromAuth(route)
        return json(route, {
          id: acc.id,
          email: acc.email,
          fullName: acc.fullName,
          phone: acc.phone,
          dateOfBirth: '2002-08-15',
          organization: acc.organization,
          bio: acc.bio,
          avatarUrl: null,
        })
      }

      if (method === 'GET' && p === '/api/users/me/devices') {
        return json(route, [
          { tokenId: 'dev-1', deviceId: 'chrome-win', deviceInfo: 'Chrome · Windows', ipAddress: '127.0.0.1', lastUsedAt: nowIso, current: true },
        ])
      }

      if (method === 'GET' && p === '/api/users/me/privacy-requests') {
        return json(route, [])
      }

      if (method === 'GET' && p === '/api/users/me/notification-preferences') {
        return json(route, [
          { eventType: 'COURSE_UPDATES', inAppEnabled: true, emailEnabled: true },
          { eventType: 'GRADING', inAppEnabled: true, emailEnabled: true },
        ])
      }

      if (method === 'GET' && p === '/api/notifications') {
        return json(route, [
          { id: 'n-1', eventType: 'COURSE_ANNOUNCEMENT', title: 'Chào mừng học kỳ mới', message: 'Lớp học Waves 1-5 đã mở.', read: false, createdAt: nowIso },
        ])
      }

      // --- Student Dashboard, Progress, Catalogue & Grades ---
      if (method === 'GET' && p === '/api/enrollments/progress') {
        return json(route, [
          {
            enrollmentId: 'enr-active-1',
            courseId: 'course-1',
            courseTitle: 'Giải tích & Tối ưu hóa AI',
            subjectName: 'Khoa học máy tính',
            status: 'ACTIVE',
            paymentStatus: 'NOT_APPLICABLE',
            feeAmount: null,
            totalPaid: null,
            completedLessons: 1,
            totalLessons: 2,
            percent: 50,
          },
          {
            enrollmentId: 'enr-completed-1',
            courseId: 'course-completed',
            courseTitle: 'Kiến trúc Microservices & Cloud Native',
            subjectName: 'Kỹ thuật phần mềm',
            status: 'COMPLETED',
            paymentStatus: 'PAID',
            feeAmount: 1500000,
            totalPaid: 1500000,
            completedLessons: 10,
            totalLessons: 10,
            percent: 100,
          },
          {
            enrollmentId: 'enr-archived-1',
            courseId: 'course-archived',
            courseTitle: 'Nhập môn Cơ sở dữ liệu Phân tán',
            subjectName: 'Hệ thống thông tin',
            status: 'ARCHIVED_STATIC',
            paymentStatus: 'NOT_APPLICABLE',
            feeAmount: null,
            totalPaid: null,
            completedLessons: 6,
            totalLessons: 8,
            percent: 75,
          },
        ])
      }

      if (method === 'GET' && p === '/api/enrollments') {
        return json(route, [
          {
            id: 'enr-active-1',
            courseId: 'course-1',
            courseTitle: 'Giải tích & Tối ưu hóa AI',
            status: 'ACTIVE',
            paymentStatus: 'NOT_APPLICABLE',
            enrolledAt: nowIso,
          },
        ])
      }

      if (method === 'GET' && p === '/api/courses') {
        return json(route, [
          {
            id: 'course-1',
            title: 'Giải tích & Tối ưu hóa AI',
            description: 'Nền tảng đạo hàm, chuỗi Taylor và tối ưu hóa Gradient.',
            subjectName: 'Khoa học máy tính',
            learningMode: 'SEQUENTIAL',
            phase: 'ONGOING',
            feeAmount: 0,
            capacity: 50,
            enrolled: true,
            waitlisted: false,
            completed: false,
            archivedStatic: false,
            instructors: ['TS. Lê Giảng Viên'],
            prerequisites: [],
          },
          {
            id: 'course-2',
            title: 'Kỹ thuật RAG & Hệ thống Đa Tác tử',
            description: 'Xây dựng hệ thống AI Tutor chuẩn học thuật với pgvector và Socratic Guardrails.',
            subjectName: 'Trí tuệ nhân tạo',
            learningMode: 'SEQUENTIAL',
            phase: 'ONGOING',
            feeAmount: 0,
            capacity: 40,
            enrolled: state.enrolledNewCourse,
            waitlisted: false,
            completed: false,
            archivedStatic: false,
            instructors: ['TS. Lê Giảng Viên'],
            prerequisites: [],
          },
        ])
      }

      if (method === 'POST' && p === '/api/enrollments') {
        const body = req.postDataJSON() as { courseId: string; inviteCode: string }
        if (body.inviteCode !== 'OEP2026') {
          return json(route, { code: 'INVALID_INVITE_CODE', message: 'Mã kích hoạt không hợp lệ hoặc đã hết hạn.' }, 400)
        }
        state.enrolledNewCourse = true
        return json(route, {
          id: 'enr-new-2',
          courseId: body.courseId,
          courseTitle: 'Kỹ thuật RAG & Hệ thống Đa Tác tử',
          status: 'ACTIVE',
          paymentStatus: 'NOT_APPLICABLE',
          enrolledAt: nowIso,
        }, 201)
      }

      if (method === 'GET' && /^\/api\/courses\/[^/]+\/outline$/.test(p)) {
        const cid = p.split('/')[3]
        const isRag = cid === 'course-2'
        return json(route, {
          courseId: cid,
          courseTitle: isRag ? 'Kỹ thuật RAG & Hệ thống Đa Tác tử' : 'Giải tích & Tối ưu hóa AI',
          enrollmentId: isRag ? 'enr-new-2' : 'enr-active-1',
          enrollmentStatus: 'ACTIVE',
          learningMode: 'SEQUENTIAL',
          phase: 'ACTIVE',
          readOnly: false,
          archivedStatic: false,
          modules: [
            {
              id: 'mod-1',
              title: 'Chương 1: Kiến thức cốt lõi',
              position: 0,
              lessons: [
                {
                  id: 'les-1',
                  title: isRag ? 'Bài 1: Kiến trúc Hybrid Retrieval & pgvector' : 'Bài 1: Quy tắc đạo hàm hàm hợp (Chain Rule)',
                  position: 0,
                  unlocked: true,
                  fastTracked: false,
                  progressStatus: 'IN_PROGRESS',
                  contents: [
                    {
                      id: 'cnt-1',
                      title: 'Tài liệu bài giảng chính',
                      contentType: 'TEXT',
                      position: 0,
                      textContent: '## Quy tắc đạo hàm hàm hợp\n\nCho hàm hợp $y = f(g(x))$, đạo hàm được tính theo công thức: $y\' = f\'(g(x)) \\cdot g\'(x)$. Đây là nền tảng của thuật toán Lan truyền ngược (Backpropagation).',
                      uploadStatus: 'AVAILABLE',
                    },
                  ],
                },
              ],
            },
          ],
        })
      }

      if (method === 'GET' && /^\/api\/lessons\/[^/]+\/note$/.test(p)) {
        return json(route, { content: 'Ghi chú cá nhân bài 1.' })
      }

      if (method === 'GET' && p === '/api/quizzes') {
        const cid = url.searchParams.get('courseId')
        if (cid === 'course-completed') {
          return json(route, [
            {
              id: 'quiz-comp-1',
              courseId: 'course-completed',
              title: 'Thi cuối kỳ Microservices',
              quizType: 'POST_TEST',
              maxAttempts: 2,
              attemptsUsed: 1,
              bestScore: 9.5,
              maxScore: 10,
              canAttempt: false,
              hasInProgress: false,
              locked: false,
              weightPercent: 60,
            },
          ])
        }
        return json(route, [
          {
            id: 'quiz-1',
            courseId: cid ?? 'course-1',
            title: 'Bài kiểm tra nhanh: Đạo hàm hàm hợp',
            description: 'Đánh giá mức độ nắm vững Chain Rule.',
            quizType: 'MINI_QUIZ',
            timeLimitSeconds: 600,
            maxAttempts: null,
            attemptsUsed: 0,
            bestScore: null,
            canAttempt: true,
            hasInProgress: false,
            locked: false,
            weightPercent: 0,
          },
        ])
      }

      if (method === 'POST' && p === '/api/quizzes/quiz-1/attempts') {
        return json(route, {
          attemptId: 'att-live-1',
          quizId: 'quiz-1',
          quizTitle: 'Bài kiểm tra nhanh: Đạo hàm hàm hợp',
          quizType: 'MINI_QUIZ',
          attemptNumber: 1,
          startedAt: nowIso,
          timeLimitSeconds: 600,
          questions: [
            {
              questionId: 'q-1',
              questionType: 'SINGLE_CHOICE',
              questionText: 'Đạo hàm của hàm hợp f(g(x)) theo biến x là biểu thức nào?',
              points: 10,
              options: [
                { id: 'opt-a', optionText: "f'(g(x)) · g'(x)" },
                { id: 'opt-b', optionText: "f'(x) + g'(x)" },
              ],
            },
          ],
        }, 201)
      }

      if (method === 'PUT' && /^\/api\/attempts\/[^/]+\/draft$/.test(p)) {
        return json(route, { syncedCount: 1 })
      }

      if (method === 'POST' && p === '/api/attempts/att-live-1/submit') {
        return json(route, {
          attemptId: 'att-live-1',
          status: 'GRADED',
          score: 10,
          autoScore: 10,
          finalScore: 10,
          maxScore: 10,
          pendingManual: 0,
          socraticHints: [],
          questionResults: [
            {
              questionId: 'q-1',
              awardedScore: 10,
              correct: true,
            },
          ],
        })
      }

      if (method === 'GET' && p === '/api/assignments') {
        return json(route, [])
      }

      if (method === 'GET' && p === '/api/appeals/mine') {
        return json(route, [])
      }

      if (method === 'GET' && p === '/api/users/me/calendar') {
        return json(route, [])
      }

      // --- Wave 4 AI Tutor Endpoints ---
      if (method === 'GET' && /^\/api\/courses\/[^/]+\/ai\/status$/.test(p)) {
        return json(route, {
          course_id: 'course-1',
          status: 'READY',
          ready_sources: 4,
          indexing_sources: 0,
          failed_sources: 0,
        })
      }

      if (method === 'GET' && /^\/api\/courses\/[^/]+\/ai\/quota$/.test(p)) {
        return json(route, {
          limit: 20,
          used: 20 - state.aiQuotaRemaining,
          remaining: state.aiQuotaRemaining,
        })
      }

      if (method === 'GET' && /^\/api\/courses\/[^/]+\/ai\/conversations$/.test(p)) {
        return json(route, {
          items: state.aiMessages.length
            ? [{ id: 'conv-1', title: 'Đạo hàm hàm hợp', updated_at: nowIso, created_at: nowIso }]
            : [],
          page: 1,
          page_size: 20,
          total: state.aiMessages.length ? 1 : 0,
        })
      }

      if (method === 'POST' && /^\/api\/courses\/[^/]+\/ai\/conversations$/.test(p)) {
        return json(route, { id: 'conv-1', title: 'Đạo hàm hàm hợp', created_at: nowIso, updated_at: nowIso }, 201)
      }

      if (method === 'GET' && /^\/api\/courses\/[^/]+\/ai\/conversations\/conv-1\/messages$/.test(p)) {
        return json(route, { items: state.aiMessages })
      }

      if (method === 'POST' && /^\/api\/courses\/[^/]+\/ai\/conversations\/conv-1\/messages\/stream$/.test(p)) {
        // Trigger clean JSON fallback transport (tested production path when SSE returns 404)
        return json(route, { message: 'Use JSON endpoint' }, 404)
      }

      if (method === 'POST' && /^\/api\/courses\/[^/]+\/ai\/conversations\/conv-1\/messages$/.test(p)) {
        const body = req.postDataJSON() as { message: string }
        state.aiQuotaRemaining = Math.max(0, state.aiQuotaRemaining - 1)
        const userMsg = {
          id: `m-u-${Date.now()}`,
          role: 'USER' as const,
          content: body.message,
          answer_status: 'USER',
          citations: [],
          created_at: nowIso,
        }
        const assistantMsg = {
          id: `m-a-${Date.now()}`,
          role: 'ASSISTANT' as const,
          content:
            'Theo tài liệu Bài 1, đạo hàm hàm hợp $f(g(x))$ bằng tích đạo hàm hàm ngoài tại $g(x)$ với đạo hàm hàm trong $g\'(x)$ [1]. Bạn hãy thử áp dụng công thức này cho hàm $h(x) = (3x + 1)^2$ xem kết quả bằng bao nhiêu nhé?',
          answer_status: 'ANSWERED',
          citations: [
            {
              chunk_id: 'chk-1',
              lesson_id: 'les-1',
              lesson_title: 'Bài 1: Quy tắc đạo hàm hàm hợp (Chain Rule)',
              source_title: 'Bài 1: Quy tắc đạo hàm hàm hợp (Chain Rule)',
              content_id: 'cnt-1',
              content_title: 'Tài liệu bài giảng chính',
              content_type: 'TEXT',
              heading: 'Mục 1.1',
              location: 'Mục 1.1',
              excerpt: "y' = f'(g(x)) · g'(x) là nền tảng của Lan truyền ngược.",
            },
          ],
          created_at: nowIso,
        }
        state.aiMessages.push(userMsg, assistantMsg)
        return json(route, assistantMsg, 201)
      }

      // --- Instructor / Teacher Endpoints ---
      if (method === 'GET' && p === '/api/instructors/me/dashboard') {
        return json(route, {
          assignedCourses: 2,
          totalStudents: 64,
          courses: [
            { courseId: 'course-1', title: 'Giải tích & Tối ưu hóa AI', subjectName: 'Khoa học máy tính', activeStudents: 38, phase: 'ACTIVE' },
          ],
        })
      }

      if (method === 'GET' && p === '/api/instructors/me/courses') {
        return json(route, [
          {
            id: 'course-1',
            title: 'Giải tích & Tối ưu hóa AI',
            subjectName: 'Khoa học máy tính',
            lifecycleStatus: 'PUBLISHED',
            phase: 'ACTIVE',
            learningMode: 'SEQUENTIAL',
            activeEnrollments: 38,
          },
        ])
      }

      if (method === 'GET' && p === '/api/gradebook/pending-grading') {
        return json(route, [])
      }

      if (method === 'GET' && p === '/api/attempts/pending-essays') {
        return json(route, state.pendingEssays)
      }

      if (method === 'POST' && /^\/api\/attempts\/answers\/[^/]+\/grade$/.test(p)) {
        const answerId = p.split('/')[4]
        const body = req.postDataJSON() as { score: number; feedback: string | null }
        state.lastGradedEssayPayload = { answerId, score: body.score, feedback: body.feedback }
        state.pendingEssays = state.pendingEssays.filter((e) => e.answerId !== answerId)
        return json(route, { answerId, awardedScore: body.score, feedback: body.feedback })
      }

      if (method === 'GET' && p === '/api/appeals') {
        return json(route, state.appeals)
      }

      if (method === 'POST' && /^\/api\/appeals\/[^/]+\/resolve$/.test(p)) {
        const appealId = p.split('/')[3]
        const body = req.postDataJSON() as { accepted: boolean; response: string; newScore: number | null }
        state.appeals = state.appeals.map((a) =>
          a.id === appealId
            ? { ...a, status: body.accepted ? 'ACCEPTED' : 'REJECTED', response: body.response }
            : a,
        )
        return json(route, state.appeals.find((a) => a.id === appealId))
      }

      if (method === 'GET' && p === '/api/courses/course-1/content') {
        return json(route, {
          courseId: 'course-1',
          title: 'Giải tích & Tối ưu hóa AI',
          subjectName: 'Khoa học máy tính',
          learningMode: 'SEQUENTIAL',
          modules: [
            {
              id: 'mod-1',
              title: 'Chương 1: Đạo hàm & Tối ưu hóa',
              position: 0,
              lessons: [
                {
                  id: 'les-1',
                  title: 'Bài 1: Quy tắc đạo hàm hàm hợp',
                  position: 0,
                  contents: [
                    {
                      id: 'cnt-1',
                      title: 'Tài liệu lý thuyết Đạo hàm',
                      contentType: 'TEXT',
                      position: 0,
                      textContent: 'Nội dung học liệu chỉ đọc dành cho giảng viên kiểm duyệt.',
                      uploadStatus: 'AVAILABLE',
                    },
                  ],
                },
              ],
            },
          ],
        })
      }

      if (method === 'GET' && /^\/api\/courses\/[^/]+\/messages$/.test(p)) {
        return json(route, [])
      }

      if (method === 'GET' && p === '/api/instructors/courses/course-1/content-flags') {
        return json(route, state.contentFlags)
      }

      if (method === 'POST' && p === '/api/instructors/courses/course-1/content-flags') {
        const body = req.postDataJSON() as { targetType: string; category: string; description: string }
        const created = {
          id: `flag-${state.contentFlags.length + 1}`,
          courseId: 'course-1',
          targetType: body.targetType,
          category: body.category,
          description: body.description,
          status: 'OPEN',
          createdAt: nowIso,
        }
        state.contentFlags.push(created)
        return json(route, created, 201)
      }

      // --- Admin Governance & Ops Endpoints ---
      if (method === 'GET' && p === '/api/admin/stats') {
        return json(route, {
          totalUsers: Object.keys(state.accounts).length,
          totalStudents: 2,
          totalInstructors: 1,
          totalCourses: 3,
          publishedCourses: 2,
          activeEnrollments: 42,
        })
      }

      if (method === 'GET' && p === '/api/admin/users/search') {
        const items = Object.values(state.accounts).map((a) => ({
          id: a.id,
          email: a.email,
          fullName: a.fullName,
          role: a.role,
          accountStatus: a.accountStatus,
          isRootAdmin: a.isRootAdmin,
          createdAt: nowIso,
        }))
        return json(route, {
          items,
          page: 0,
          size: 15,
          total: items.length,
          totalElements: items.length,
          totalPages: 1,
        })
      }

      if (method === 'POST' && p === '/api/admin/students') {
        const body = req.postDataJSON() as { email: string; fullName: string }
        const email = body.email.trim().toLowerCase()
        state.accounts[email] = {
          id: `u-provisioned-${Date.now()}`,
          email,
          fullName: body.fullName,
          role: 'STUDENT',
          accountStatus: 'ACTIVE',
          isRootAdmin: false,
          mustChangePassword: true,
          phone: null,
          organization: null,
          bio: null,
        }
        return json(route, {
          id: state.accounts[email].id,
          email,
          fullName: body.fullName,
          temporaryPassword: 'Temp@Password2026!',
        }, 201)
      }

      if (method === 'PATCH' && /^\/api\/admin\/users\/[^/]+\/status$/.test(p)) {
        const targetId = p.split('/')[4]
        const body = req.postDataJSON() as { status: MockAccount['accountStatus'] }
        for (const acc of Object.values(state.accounts)) {
          if (acc.id === targetId) {
            acc.accountStatus = body.status
          }
        }
        return json(route, { ok: true })
      }

      if (method === 'GET' && p === '/api/admin/ops/status') {
        return json(route, {
          outbox: { pending: 0, processed: 428, failed: 2, oldestPendingAgeSeconds: 0 },
          notificationQueue: { name: 'oep.worker.notification.v2', messages: 0, consumers: 2 },
          deadLetterQueue: { name: 'oep.worker.notification.dlq', messages: 1, consumers: 0 },
          examSubmissionQueue: { name: 'oep.worker.exam-submission', messages: 0, consumers: 4 },
          examPanicMode: state.examPanic.enabled,
          examPanicReason: state.examPanic.reason,
          examPanicSince: state.examPanic.since,
        })
      }

      if (method === 'GET' && p === '/api/admin/ops/exam-panic') {
        return json(route, {
          enabled: state.examPanic.enabled,
          examPanicMode: state.examPanic.enabled,
          reason: state.examPanic.reason,
          since: state.examPanic.since,
        })
      }

      if (method === 'PUT' && p === '/api/admin/ops/exam-panic') {
        const body = req.postDataJSON() as { enabled: boolean; reason: string }
        state.examPanic = {
          enabled: body.enabled,
          reason: body.enabled ? body.reason : null,
          since: body.enabled ? nowIso : null,
        }
        return json(route, {
          enabled: state.examPanic.enabled,
          examPanicMode: state.examPanic.enabled,
          reason: state.examPanic.reason,
          since: state.examPanic.since,
        })
      }

      if (method === 'POST' && p === '/api/admin/ops/outbox/retry-failed') {
        return json(route, { retried: 2 })
      }

      if (method === 'POST' && p === '/api/admin/ops/dlq/replay') {
        return json(route, { replayed: 1 })
      }

      // Default graceful empty JSON fallback
      return json(route, {})
    },
  )

  return state
}
