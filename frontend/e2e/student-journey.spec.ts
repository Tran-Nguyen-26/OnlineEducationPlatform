import { test, expect } from '@playwright/test'
import { saveEvidenceScreenshot, setupMockBackend } from './helpers/mock-backend'

/**
 * End-to-End Student Core Journey
 * Mapped to Test_Case_Specification.xlsx:
 *   TC-AUTH-01 (Register Student) -> TC-AUTH-04 (Login) -> TC-COURSE-03 (Browse Catalog)
 *   -> TC-ENROLL-01 (My Enrollments) -> Quiz Taking & Grading -> Logout
 */
test.describe('Student End-to-End Core Journey', () => {
  test('Choose Role -> Register Student -> Login -> Browse Courses & Enrollments -> Complete Quiz -> Logout', async ({
    page,
  }) => {
    await setupMockBackend(page)

    // 1. Choose Role -> Student Registration
    await page.goto('/choose-role')
    await expect(page.getByRole('heading', { name: /Bạn muốn đăng ký với vai trò/i })).toBeVisible()
    await page.locator('#cr-btn-student').click()
    await expect(page).toHaveURL(/\/register$/)

    // 2. Fill Student Registration Form (TC-AUTH-01)
    const studentEmail = `hocvien.${Date.now()}@vnu.edu.vn`
    await page.locator('#regEmail').fill(studentEmail)
    await page.locator('#regPassword').fill('StudentPass@2026')
    await page.locator('#regConfirmPassword').fill('StudentPass@2026')
    await page.locator('#regFullName').fill('Nguyễn Minh Quân')
    await page.locator('#regPhone').fill('0909123456')
    await page.locator('#regSchool').fill('Đại học Quốc gia Hà Nội')
    await page.getByRole('button', { name: 'Tạo Tài Khoản' }).click()

    // 3. Verify redirect to Login with pre-filled email & success alert, then Login (TC-AUTH-04)
    await expect(page).toHaveURL(/\/login$/)
    await expect(page.locator('.lp-alert--success')).toContainText(
      'Đăng ký tài khoản học viên thành công'
    )
    await expect(page.locator('#lp-email')).toHaveValue(studentEmail)
    await page.locator('#lp-password').fill('StudentPass@2026')
    await page.locator('#lp-submit').click()

    // 4. Dashboard overview
    await expect(page).toHaveURL(/\/dashboard$/)
    await expect(page.getByRole('heading', { name: 'Tổng quan' })).toBeVisible()

    // 5. Browse Courses Catalog & Detail
    await page.getByRole('link', { name: /Khóa học/i }).click()
    await expect(page).toHaveURL(/\/courses$/)
    await expect(page.getByText('Lập trình React từ cơ bản đến nâng cao')).toBeVisible()
    await page.locator('a[href="/courses/1"]').click()
    await expect(page).toHaveURL(/\/courses\/1$/)

    // 6. Check My Enrollments
    await page.getByRole('link', { name: /Đăng ký học/i }).click()
    await expect(page).toHaveURL(/\/enrollment$/)
    await expect(page.getByRole('heading', { name: 'Khóa học của tôi' })).toBeVisible()

    // 7. Navigate to Assessment -> Take & Submit Quiz
    await page.getByRole('link', { name: /Kiểm tra/i }).click()
    await expect(page).toHaveURL(/\/assessment$/)
    await expect(page.getByText('Xin chào, Nguyễn Minh Quân!')).toBeVisible()

    await page.getByRole('button', { name: /Làm bài ngay/i }).click()
    await expect(page.getByText('Câu hỏi 1 / 2')).toBeVisible()

    // Answer Question 1 (RS256)
    await page.getByRole('button', { name: /RS256/i }).click()
    await page.getByRole('button', { name: /Câu tiếp/i }).click()

    // Answer Question 2 (Đúng) & Submit
    await expect(page.getByText('Câu hỏi 2 / 2')).toBeVisible()
    await page.getByRole('button', { name: /A\s*Đúng/i }).click()
    await page.getByRole('button', { name: 'Nộp bài thi' }).click()
    await page.getByRole('button', { name: 'Đồng ý nộp bài' }).click()

    // Verify Result Screen (10.0 / 10)
    await expect(page.getByRole('heading', { name: 'Bài thi đã được ghi nhận!' })).toBeVisible()
    await expect(page.getByText('Đúng 2 trên 2 câu hỏi')).toBeVisible()
    await saveEvidenceScreenshot(page, 'happy-student-quiz-completed.png')

    await page.getByRole('button', { name: 'Hoàn tất & Thoát' }).click()
    await expect(page.getByText('10.0')).toBeVisible()

    // 8. Logout
    await page.getByRole('button', { name: /Đăng xuất/i }).click()
    await expect(page).toHaveURL(/\/login$/)
  })
})
