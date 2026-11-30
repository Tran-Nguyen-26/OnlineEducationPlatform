import fs from 'node:fs'
import path from 'node:path'
import type { Page, Route } from '@playwright/test'

export const EVIDENCE_SCREENSHOTS_DIR = path.resolve(
  import.meta.dirname,
  '../../../docs/testing/evidence/screenshots'
)

export const EVIDENCE_VIDEOS_DIR = path.resolve(
  import.meta.dirname,
  '../../../docs/testing/evidence/videos'
)

export async function saveEvidenceScreenshot(page: Page, fileName: string): Promise<string> {
  fs.mkdirSync(EVIDENCE_SCREENSHOTS_DIR, { recursive: true })
  const targetPath = path.join(EVIDENCE_SCREENSHOTS_DIR, fileName)
  await page.screenshot({ path: targetPath, fullPage: true })
  return targetPath
}

export async function saveEvidenceVideo(page: Page, fileName: string): Promise<void> {
  const video = page.video()
  if (!video) return
  fs.mkdirSync(EVIDENCE_VIDEOS_DIR, { recursive: true })
  const targetPath = path.join(EVIDENCE_VIDEOS_DIR, fileName)
  await page.close()
  await video.saveAs(targetPath)
}

export interface MockApiTracker {
  logoutCalled: boolean
  lastRequestedUrls: string[]
  lastOtpCode: string
}

/**
 * Installs a stateful, realistic contract mock for `/api/**` endpoints per Playwright page
 * so every E2E test runs deterministically and independently without mutating real databases.
 * Can be bypassed when running against a live Staging/Docker backend via `E2E_LIVE_BACKEND=true`.
 */
export async function setupMockBackend(page: Page): Promise<MockApiTracker> {
  const tracker: MockApiTracker = {
    logoutCalled: false,
    lastRequestedUrls: [],
    lastOtpCode: '654321',
  }

  if (process.env.E2E_LIVE_BACKEND === 'true') {
    return tracker
  }

  const users = [
    {
      id: '00000000-0000-0000-0000-000000000001',
      email: 'admin@vnu.edu.vn',
      password: 'Admin@123',
      fullName: 'Quản trị viên Hệ thống',
      role: 'ADMIN',
      accountStatus: 'ACTIVE',
      phone: '0901234567',
      organization: 'VNU-UET',
      createdAt: '2026-10-01T08:00:00Z',
    },
    {
      id: '00000000-0000-0000-0000-000000000002',
      email: 'instructor@vnu.edu.vn',
      password: 'Password@123',
      fullName: 'TS. Nguyễn Minh Khoa',
      role: 'INSTRUCTOR',
      accountStatus: 'ACTIVE',
      phone: '0912345678',
      organization: 'ĐH Công Nghệ - ĐHQGHN',
      createdAt: '2026-10-05T08:00:00Z',
    },
    {
      id: '00000000-0000-0000-0000-000000000003',
      email: 'student@vnu.edu.vn',
      password: 'Password@123',
      fullName: 'Trần Hoàng Nam',
      role: 'STUDENT',
      accountStatus: 'ACTIVE',
      phone: '0987654321',
      organization: 'ĐH Quốc Gia Hà Nội',
      createdAt: '2026-10-10T08:00:00Z',
    },
  ]

  const applications = [
    {
      id: '10000000-0000-0000-0000-000000000001',
      email: 'ungvien.ai@vnu.edu.vn',
      fullName: 'ThS. Lê Thu Hà',
      phone: '0933445566',
      organization: 'ĐH Bách Khoa Hà Nội',
      jobTitle: 'Giảng viên AI',
      expertise: 'Trí tuệ nhân tạo & Học máy',
      yearsOfExperience: 6,
      professionalBio: '6 năm giảng dạy Machine Learning và Deep Learning.',
      motivation: 'Chia sẻ học liệu chuẩn quốc tế.',
      status: 'PENDING',
      submittedAt: '2026-11-20T09:30:00Z',
      reviewedBy: null as string | null,
      reviewedAt: null as string | null,
      rejectionReason: null as string | null,
    },
    {
      id: '10000000-0000-0000-0000-000000000002',
      email: 'ungvien.web@vnu.edu.vn',
      fullName: 'KS. Phạm Quốc Bảo',
      phone: '0944556677',
      organization: 'FPT Software',
      jobTitle: 'Kỹ sư Frontend',
      expertise: 'Lập trình Web',
      yearsOfExperience: 1,
      professionalBio: '1 năm phát triển giao diện React.',
      motivation: 'Thử sức giảng dạy.',
      status: 'PENDING',
      submittedAt: '2026-11-21T14:15:00Z',
      reviewedBy: null as string | null,
      reviewedAt: null as string | null,
      rejectionReason: null as string | null,
    },
  ]

  const courses = [
    {
      id: '20000000-0000-0000-0000-000000000001',
      title: 'Kiến trúc Phần mềm & Microservices',
      description: 'Thiết kế hệ thống phân tán với Spring Boot, RabbitMQ và AWS.',
      visibility: 'PUBLIC',
      lifecycle_status: 'PUBLISHED',
    },
    {
      id: '20000000-0000-0000-0000-000000000002',
      title: 'Kiểm thử Tự động Full-Stack',
      description: 'JUnit 5, JaCoCo, Vitest và Playwright E2E thực chiến.',
      visibility: 'PUBLIC',
      lifecycle_status: 'PUBLISHED',
    },
  ]

  const banksByCourse: Record<
    string,
    Array<{ id: string; course_id: string; name: string; created_at: string }>
  > = {
    '20000000-0000-0000-0000-000000000001': [
      {
        id: '30000000-0000-0000-0000-000000000001',
        course_id: '20000000-0000-0000-0000-000000000001',
        name: 'Ngân hàng Kiến trúc Microservices',
        created_at: '2026-11-15T08:00:00Z',
      },
    ],
    '20000000-0000-0000-0000-000000000002': [],
  }

  const quizzesByCourse: Record<string, Array<any>> = {
    '20000000-0000-0000-0000-000000000001': [
      {
        id: '40000000-0000-0000-0000-000000000001',
        course_id: '20000000-0000-0000-0000-000000000001',
        course_title: 'Kiến trúc Phần mềm & Microservices',
        title: 'Kiểm tra Chương 1: REST API & JWT Security',
        description: 'Đánh giá kiến thức xác thực RS256 JWT và thiết kế RESTful API.',
        question_source: 'FIXED',
        time_limit_seconds: 900,
        max_attempts: 3,
        grading_policy: 'HIGHEST',
        show_score: true,
        show_correct_answers: true,
        is_locked: false,
        total_attempts: 12,
        created_at: '2026-11-18T08:00:00Z',
        updated_at: '2026-11-18T08:00:00Z',
      },
    ],
    '20000000-0000-0000-0000-000000000002': [],
  }

  const questionsByQuiz: Record<string, Array<any>> = {
    '40000000-0000-0000-0000-000000000001': [
      {
        id: '50000000-0000-0000-0000-000000000001',
        question_type: 'SINGLE_CHOICE',
        question_text: 'Thuật toán chữ ký số nào được OEP sử dụng để ký Access Token JWT?',
        points: 5,
        position: 0,
        options: [
          {
            id: 'opt-1',
            option_text: 'RS256 (RSA Signature with SHA-256)',
            is_correct: true,
            position: 0,
          },
          { id: 'opt-2', option_text: 'MD5 Plaintext', is_correct: false, position: 1 },
        ],
        created_at: '2026-11-18T08:00:00Z',
        updated_at: '2026-11-18T08:00:00Z',
      },
      {
        id: '50000000-0000-0000-0000-000000000002',
        question_type: 'TRUE_FALSE',
        question_text:
          'Transactional Outbox Pattern đảm bảo tính nguyên tử giữa cập nhật DB và ghi nhận sự kiện.',
        points: 5,
        position: 1,
        options: [
          { id: 'opt-3', option_text: 'Đúng', is_correct: true, position: 0 },
          { id: 'opt-4', option_text: 'Sai', is_correct: false, position: 1 },
        ],
        created_at: '2026-11-18T08:00:00Z',
        updated_at: '2026-11-18T08:00:00Z',
      },
    ],
  }

  const respondJson = (route: Route, status: number, body: unknown) =>
    route.fulfill({
      status,
      contentType: 'application/json',
      body: JSON.stringify(body),
    })

  await page.route(
    (url) => url.pathname.startsWith('/api/'),
    async (route) => {
      const req = route.request()
      const method = req.method()
      const url = new URL(req.url())
      const pathname = url.pathname
      tracker.lastRequestedUrls.push(`${method} ${pathname}`)

      const parseBody = () => {
        try {
          return req.postDataJSON() || {}
        } catch {
          return {}
        }
      }

      // ── M1: Auth Endpoints ──
      if (method === 'POST' && pathname === '/api/auth/register') {
        const body = parseBody()
        const email = String(body.email || '')
          .trim()
          .toLowerCase()
        if (users.some((u) => u.email.toLowerCase() === email)) {
          return respondJson(route, 409, {
            status: 409,
            error: 'EMAIL_TAKEN',
            message: 'Email already registered',
          })
        }
        const newUser = {
          id: `student-${Date.now()}`,
          email,
          password: String(body.password || ''),
          fullName: String(body.fullName || '').trim(),
          role: 'STUDENT',
          accountStatus: 'ACTIVE',
          phone: body.phone || null,
          organization: body.organization || null,
          createdAt: new Date().toISOString(),
        }
        users.push(newUser)
        return respondJson(route, 201, {
          accessToken: `mock-jwt-${newUser.id}`,
          refreshToken: `mock-refresh-${newUser.id}`,
          tokenType: 'Bearer',
          expiresIn: 3600,
          user: {
            id: newUser.id,
            email: newUser.email,
            fullName: newUser.fullName,
            role: 'STUDENT',
            mustChangePassword: false,
          },
        })
      }

      if (method === 'POST' && pathname === '/api/auth/register-instructor') {
        const body = parseBody()
        const phone = body.phone ? String(body.phone) : ''
        // Mirror backend @Pattern(regexp = "^$|^(0|\\+84)[0-9]{9,10}$")
        if (phone && !/^(0|\+84)[0-9]{9,10}$/.test(phone)) {
          return respondJson(route, 400, {
            status: 400,
            error: 'VALIDATION_FAILED',
            message: 'Validation failed',
            details: { phone: 'Số điện thoại không hợp lệ' },
          })
        }
        const email = String(body.email || '')
          .trim()
          .toLowerCase()
        if (users.some((u) => u.email.toLowerCase() === email)) {
          return respondJson(route, 409, {
            status: 409,
            error: 'EMAIL_TAKEN',
            message: 'Email đã tồn tại',
          })
        }
        const created = {
          id: `app-${Date.now()}`,
          email,
          fullName: String(body.fullName || '').trim(),
          phone: phone || null,
          organization: body.organization || null,
          jobTitle: body.jobTitle || null,
          expertise: body.expertise || null,
          yearsOfExperience: body.yearsOfExperience ?? null,
          professionalBio: body.professionalBio || null,
          motivation: body.motivation || null,
          status: 'PENDING',
          submittedAt: new Date().toISOString(),
          reviewedBy: null,
          reviewedAt: null,
          rejectionReason: null,
        }
        applications.unshift(created)
        return respondJson(route, 201, {
          success: true,
          message: 'Đơn đăng ký tài khoản giảng viên đã được tiếp nhận thành công.',
          data: created,
        })
      }

      if (method === 'POST' && pathname === '/api/auth/login') {
        const body = parseBody()
        const email = String(body.email || '')
          .trim()
          .toLowerCase()
        const found = users.find((u) => u.email.toLowerCase() === email)
        if (!found || found.password !== body.password) {
          return respondJson(route, 401, {
            status: 401,
            error: 'BAD_CREDENTIALS',
            message: 'Invalid email or password',
          })
        }
        if (found.accountStatus === 'DISABLED') {
          return respondJson(route, 403, {
            status: 403,
            error: 'ACCOUNT_DISABLED',
            message: 'Account is disabled',
          })
        }
        return respondJson(route, 200, {
          accessToken: `mock-jwt-${found.role.toLowerCase()}-${found.id}`,
          refreshToken: `mock-refresh-${found.role.toLowerCase()}-${found.id}`,
          tokenType: 'Bearer',
          expiresIn: 3600,
          user: {
            id: found.id,
            email: found.email,
            fullName: found.fullName,
            role: found.role,
            mustChangePassword: false,
          },
        })
      }

      if (method === 'POST' && pathname === '/api/auth/logout') {
        tracker.logoutCalled = true
        return respondJson(route, 200, { message: 'Logged out successfully' })
      }

      if (method === 'POST' && pathname === '/api/auth/forgot-password') {
        const body = parseBody()
        const email = String(body.email || '')
          .trim()
          .toLowerCase()
        return respondJson(route, 200, {
          message: 'Mã xác thực đã được gửi tới email của bạn.',
          emailMasked: email.replace(/^(..).*(@.*)$/, '$1***$2'),
          cooldownSeconds: 60,
          expiresInSeconds: 300,
        })
      }

      if (method === 'POST' && pathname === '/api/auth/forgot-password/verify-otp') {
        const body = parseBody()
        if (body.otpCode !== tracker.lastOtpCode) {
          return respondJson(route, 400, {
            status: 400,
            error: 'INVALID_OTP',
            message: 'Mã xác thực không đúng. Bạn còn 4 lần thử.',
          })
        }
        return respondJson(route, 200, {
          resetToken: 'mock-reset-token-123',
          expiresInSeconds: 600,
          message: 'Xác thực OTP thành công.',
        })
      }

      if (method === 'POST' && pathname === '/api/auth/reset-password') {
        const body = parseBody()
        const student = users.find((u) => u.email === 'student@vnu.edu.vn')
        if (student && body.newPassword) {
          student.password = String(body.newPassword)
        }
        return respondJson(route, 200, {
          message: 'Mật khẩu đã được đặt lại thành công.',
        })
      }

      // ── M1: Admin Users ──
      if (method === 'GET' && pathname === '/api/admin/users/stats') {
        const activeUsers = users.filter((u) => u.accountStatus === 'ACTIVE').length
        const lockedUsers = users.filter((u) => u.accountStatus !== 'ACTIVE').length
        return respondJson(route, 200, { totalUsers: users.length, activeUsers, lockedUsers })
      }

      if (method === 'GET' && pathname === '/api/admin/users') {
        const search = (url.searchParams.get('search') || '').toLowerCase()
        const role = url.searchParams.get('role')
        const status = url.searchParams.get('status')
        const filtered = users.filter((u) => {
          if (role && u.role !== role) return false
          if (status && u.accountStatus !== status) return false
          if (
            search &&
            !u.fullName.toLowerCase().includes(search) &&
            !u.email.toLowerCase().includes(search)
          ) {
            return false
          }
          return true
        })
        return respondJson(route, 200, {
          content: filtered,
          totalElements: filtered.length,
          totalPages: 1,
          size: 8,
          number: 0,
        })
      }

      const userStatusMatch = pathname.match(/^\/api\/admin\/users\/([^/]+)\/status$/)
      if (method === 'PATCH' && userStatusMatch) {
        const id = userStatusMatch[1]
        const body = parseBody()
        const target = users.find((u) => u.id === id)
        if (!target) return respondJson(route, 404, { message: 'Not found' })
        target.accountStatus = body.status
        return respondJson(route, 200, {
          success: true,
          message: 'Cập nhật trạng thái thành công.',
          data: target,
        })
      }

      // ── M1: Admin Instructor Applications ──
      if (method === 'GET' && pathname === '/api/admin/instructor-applications/stats') {
        return respondJson(route, 200, {
          total: applications.length,
          pending: applications.filter((a) => a.status === 'PENDING').length,
          approved: applications.filter((a) => a.status === 'APPROVED').length,
          rejected: applications.filter((a) => a.status === 'REJECTED').length,
        })
      }

      if (method === 'GET' && pathname === '/api/admin/instructor-applications') {
        const status = url.searchParams.get('status')
        const search = (url.searchParams.get('search') || '').toLowerCase()
        const filtered = applications.filter((a) => {
          if (status && a.status !== status) return false
          if (
            search &&
            !a.fullName.toLowerCase().includes(search) &&
            !a.email.toLowerCase().includes(search)
          ) {
            return false
          }
          return true
        })
        return respondJson(route, 200, {
          content: filtered,
          totalElements: filtered.length,
          totalPages: 1,
          size: 8,
          number: 0,
        })
      }

      const approveMatch = pathname.match(
        /^\/api\/admin\/instructor-applications\/([^/]+)\/approve$/
      )
      if (method === 'POST' && approveMatch) {
        const app = applications.find((a) => a.id === approveMatch[1])
        if (!app) return respondJson(route, 404, { message: 'Not found' })
        app.status = 'APPROVED'
        app.reviewedAt = new Date().toISOString()
        return respondJson(route, 200, {
          success: true,
          message: `Đã phê duyệt đơn đăng ký của ${app.fullName}.`,
          data: app,
        })
      }

      const rejectMatch = pathname.match(/^\/api\/admin\/instructor-applications\/([^/]+)\/reject$/)
      if (method === 'POST' && rejectMatch) {
        const app = applications.find((a) => a.id === rejectMatch[1])
        const body = parseBody()
        if (!app) return respondJson(route, 404, { message: 'Not found' })
        app.status = 'REJECTED'
        app.rejectionReason = body.rejectionReason
        app.reviewedAt = new Date().toISOString()
        return respondJson(route, 200, {
          success: true,
          message: `Đã từ chối hồ sơ của ${app.fullName}.`,
          data: app,
        })
      }

      // ── M2 & M4: Courses & Quizzes ──
      if (
        method === 'GET' &&
        (pathname === '/api/v1/my/courses' || pathname === '/api/v1/courses')
      ) {
        return respondJson(route, 200, {
          items: courses,
          pagination: { page: 1, page_size: 100, total: courses.length, has_next: false },
        })
      }

      if (method === 'GET' && pathname === '/api/v1/admin/quizzes') {
        const courseFilter = url.searchParams.get('course_id')
        const allQuizzes = Object.values(quizzesByCourse).flat()
        const items = courseFilter
          ? allQuizzes.filter((q) => q.course_id === courseFilter)
          : allQuizzes
        return respondJson(route, 200, {
          items,
          pagination: { page: 1, page_size: 20, total: items.length, has_next: false },
        })
      }

      // Detect malformed empty courseId bug (e.g. /api/v1/courses//quizzes)
      if (pathname.startsWith('/api/v1/courses//')) {
        return respondJson(route, 404, {
          status: 404,
          error: 'NOT_FOUND',
          message: 'Malformed endpoint path: missing courseId in /api/v1/courses/{courseId}/...',
        })
      }

      const banksMatch = pathname.match(/^\/api\/v1\/courses\/([^/]+)\/question-banks$/)
      if (banksMatch) {
        const courseId = banksMatch[1]
        if (method === 'GET') {
          const items = banksByCourse[courseId] || []
          return respondJson(route, 200, {
            items,
            pagination: { page: 1, page_size: 50, total: items.length, has_next: false },
          })
        }
        if (method === 'POST') {
          const body = parseBody()
          const created = {
            id: `bank-${Date.now()}`,
            course_id: courseId,
            name: body.name,
            created_at: new Date().toISOString(),
          }
          banksByCourse[courseId] = [...(banksByCourse[courseId] || []), created]
          return respondJson(route, 201, created)
        }
      }

      const quizzesMatch = pathname.match(/^\/api\/v1\/courses\/([^/]+)\/quizzes$/)
      if (quizzesMatch) {
        const courseId = quizzesMatch[1]
        if (method === 'GET') {
          const items = quizzesByCourse[courseId] || []
          return respondJson(route, 200, {
            items,
            pagination: { page: 1, page_size: 20, total: items.length, has_next: false },
          })
        }
        if (method === 'POST') {
          const body = parseBody()
          const courseObj = courses.find((c) => c.id === courseId)
          const created = {
            id: `quiz-${Date.now()}`,
            course_id: courseId,
            course_title: courseObj?.title || 'Course',
            title: body.title,
            description: body.description || '',
            question_source: body.question_source || 'FIXED',
            time_limit_seconds: body.time_limit_seconds || 1800,
            max_attempts: body.max_attempts || 1,
            grading_policy: body.grading_policy || 'HIGHEST',
            show_score: body.show_score !== false,
            show_correct_answers: Boolean(body.show_correct_answers),
            is_locked: false,
            total_attempts: 0,
            created_at: new Date().toISOString(),
            updated_at: new Date().toISOString(),
          }
          quizzesByCourse[courseId] = [...(quizzesByCourse[courseId] || []), created]
          questionsByQuiz[created.id] = []
          return respondJson(route, 201, created)
        }
      }

      const questionsMatch = pathname.match(
        /^\/api\/v1\/courses\/([^/]+)\/quizzes\/([^/]+)\/questions$/
      )
      if (questionsMatch) {
        const quizId = questionsMatch[2]
        if (method === 'GET') {
          const items = questionsByQuiz[quizId] || []
          return respondJson(route, 200, {
            items,
            pagination: { page: 1, page_size: 50, total: items.length, has_next: false },
          })
        }
        if (method === 'POST') {
          const body = parseBody()
          const existing = questionsByQuiz[quizId] || []
          const created = {
            id: `question-${Date.now()}`,
            question_type: body.question_type,
            question_text: body.question_text,
            points: body.points || 1,
            position: existing.length,
            options: (body.options || []).map((o: any, idx: number) => ({
              id: `opt-${Date.now()}-${idx}`,
              option_text: o.option_text,
              is_correct: Boolean(o.is_correct),
              position: idx,
            })),
            created_at: new Date().toISOString(),
            updated_at: new Date().toISOString(),
          }
          questionsByQuiz[quizId] = [...existing, created]
          return respondJson(route, 201, created)
        }
      }

      return respondJson(route, 404, {
        status: 404,
        message: `Unhandled mock route: ${method} ${pathname}`,
      })
    }
  )

  return tracker
}
