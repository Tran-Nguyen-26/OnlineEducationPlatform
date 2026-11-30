import { test, expect } from '@playwright/test'
import { saveEvidenceScreenshot, saveEvidenceVideo, setupMockBackend } from './helpers/mock-backend'

/**
 * End-to-End Admin Core Journey & UI Security Defect Verification
 * Mapped to Test_Case_Specification.xlsx:
 *   TC-ADMIN-01, TC-ADMIN-02 (User Management & Lock/Unlock)
 *   TC-ADMIN-05, TC-ADMIN-07 (Approve & Reject Instructor Applications)
 *   TC-QUIZ-07 (Admin Quizzes Overview) -> Logout
 */
test.describe('Admin End-to-End Core Journey & Defect Evidence', () => {
  test('Admin Login -> Lock & Unlock User -> Approve & Reject Instructor Applications -> View All Quizzes -> Logout', async ({
    page,
  }) => {
    await setupMockBackend(page)

    // 1. Login as ADMIN -> redirects to /admin/users
    await page.goto('/login')
    await page.locator('#lp-email').fill('admin@vnu.edu.vn')
    await page.locator('#lp-password').fill('Admin@123')
    await page.locator('#lp-submit').click()

    await expect(page).toHaveURL(/\/admin\/users$/)
    await expect(page.getByRole('heading', { name: 'Quản lý người dùng' })).toBeVisible()

    // 2. Lock Student Account (TC-ADMIN-02)
    const studentRow = page.locator('tr', { hasText: 'student@vnu.edu.vn' })
    await expect(studentRow).toContainText('Đang hoạt động')
    await studentRow.getByRole('button', { name: 'Khóa' }).click()

    await page.locator('#reason').fill('Vi phạm quy chế thi trực tuyến')
    await page.getByRole('button', { name: 'Xác nhận khóa' }).click()

    await expect(studentRow).toContainText('Đã khóa')
    await saveEvidenceScreenshot(page, 'happy-admin-user-locked.png')

    // Unlock Student Account back to ACTIVE
    await studentRow.getByRole('button', { name: 'Mở khóa' }).click()
    await page.getByRole('button', { name: 'Xác nhận mở khóa' }).click()
    await expect(studentRow).toContainText('Đang hoạt động')

    // 3. Navigate to Instructor Applications (/admin/instructor-applications)
    await page.getByRole('link', { name: /Duyệt đơn giảng viên/i }).click()
    await expect(page).toHaveURL(/\/admin\/instructor-applications$/)
    await expect(page.getByRole('heading', { name: 'Duyệt đơn đăng ký giảng viên' })).toBeVisible()

    // Approve first application (TC-ADMIN-05)
    const aiCandidateRow = page.locator('tr', { hasText: 'ungvien.ai@vnu.edu.vn' })
    await aiCandidateRow.getByRole('button', { name: 'Duyệt' }).click()
    await page.getByRole('button', { name: 'Xác nhận phê duyệt' }).click()
    await expect(aiCandidateRow).toContainText('Đã phê duyệt')

    // Reject second application using suggested template reason (TC-ADMIN-07)
    const webCandidateRow = page.locator('tr', { hasText: 'ungvien.web@vnu.edu.vn' })
    await webCandidateRow.getByRole('button', { name: 'Từ chối' }).click()
    await page.getByRole('button', { name: /yêu cầu tối thiểu từ 3 năm kinh nghiệm/i }).click()
    await page.getByRole('button', { name: 'Xác nhận từ chối' }).click()
    await expect(webCandidateRow).toContainText('Đã từ chối')
    await saveEvidenceScreenshot(page, 'happy-admin-instructor-applications-reviewed.png')

    // 4. Navigate to Admin Quizzes (/admin/quizzes) (TC-QUIZ-07)
    await page.getByRole('link', { name: /Quản lý bài thi \(Quiz\)/i }).click()
    await expect(page).toHaveURL(/\/admin\/quizzes$/)
    await expect(
      page.getByRole('heading', { name: 'Quản trị Đề thi & Bài kiểm tra' })
    ).toBeVisible()
    await expect(page.getByText('Kiểm tra Chương 1: REST API & JWT Security')).toBeVisible()

    // 5. Logout from Admin Portal
    await page.getByRole('button', { name: 'Đăng xuất' }).first().click()
    await expect(page).toHaveURL(/\/login$/)
  })

  test('[Defect Evidence BUG-010 & BUG-012] Captures unauthenticated /admin access and residual refresh_token on Logout', async ({
    page,
  }) => {
    test.info().annotations.push(
      {
        type: 'bug',
        description:
          'BUG-010: Unauthenticated browser session renders Admin Portal layout directly without route guard redirect.',
      },
      {
        type: 'bug',
        description:
          'BUG-012: Clicking Logout leaves refresh_token in localStorage and never calls POST /api/auth/logout.',
      }
    )

    const tracker = await setupMockBackend(page)

    // Reproduce BUG-010: Visit /admin/users with empty localStorage (unauthenticated)
    await page.goto('/login')
    await page.evaluate(() => localStorage.clear())
    await page.goto('/admin/users')

    // Admin sidebar & heading render even though user is not logged in
    await expect(page.getByRole('heading', { name: 'Quản lý người dùng' })).toBeVisible()
    await saveEvidenceScreenshot(page, 'BUG-010-unauthenticated-admin-access.png')

    // Reproduce BUG-012: Login as Admin, then click Logout -> check residual refresh_token & missing /api/auth/logout call
    await page.goto('/login')
    await page.locator('#lp-email').fill('admin@vnu.edu.vn')
    await page.locator('#lp-password').fill('Admin@123')
    await page.locator('#lp-submit').click()
    await expect(page).toHaveURL(/\/admin\/users$/)

    await page.getByRole('button', { name: 'Đăng xuất' }).first().click()
    await expect(page).toHaveURL(/\/login$/)

    const storageAfterLogout = await page.evaluate(() => ({
      accessToken: localStorage.getItem('access_token'),
      refreshToken: localStorage.getItem('refresh_token'),
    }))

    expect(storageAfterLogout.accessToken).toBeNull()
    // Confirms BUG-012: refresh_token was NOT cleared and server logout endpoint was NOT called
    expect(storageAfterLogout.refreshToken).not.toBeNull()
    expect(tracker.logoutCalled).toBe(false)

    await saveEvidenceScreenshot(page, 'BUG-012-logout-refresh-token-leak.png')
    await saveEvidenceVideo(page, 'BUG-010-and-BUG-012-admin-security.webm')
  })
})
