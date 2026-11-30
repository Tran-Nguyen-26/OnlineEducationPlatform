import { test, expect } from '@playwright/test'
import { saveEvidenceScreenshot, saveEvidenceVideo, setupMockBackend } from './helpers/mock-backend'

/**
 * End-to-End Instructor Core Journey & UI Integration Defect Evidence
 * Mapped to Test_Case_Specification.xlsx:
 *   TC-ADMIN-05 (Submit Instructor Application) -> TC-AUTH-04 (Instructor Login)
 *   -> TC-QUIZ-01 (Create Question Bank, Create Quiz, Add Question, Preview) -> Logout
 */
test.describe('Instructor End-to-End Core Journey & Defect Evidence', () => {
  test('Choose Role -> Submit Instructor Application -> Login as Approved Instructor -> Create Bank, Quiz & Question -> Preview -> Logout', async ({
    page,
  }) => {
    await setupMockBackend(page)

    // 1. Choose Role -> Instructor Registration (/register-instructor)
    await page.goto('/choose-role')
    await page.locator('#cr-btn-teacher').click()
    await expect(page).toHaveURL(/\/register-instructor$/)

    // 2. Submit Instructor Application (TC-ADMIN-05)
    const applicantEmail = `gv.automation.${Date.now()}@vnu.edu.vn`
    await page.locator('#ri-fullname').fill('TS. Lê Minh Tuấn')
    await page.locator('#ri-phone').fill('0912345678')
    await page.locator('#ri-email').fill(applicantEmail)
    await page.locator('#ri-org').fill('ĐH Công Nghệ - ĐHQGHN')
    await page.locator('#ri-jobtitle').fill('Giảng viên Kỹ thuật Phần mềm')
    await page.locator('#ri-expertise').fill('Kiểm thử Tự động & DevOps')
    await page.locator('#ri-years').fill('7')
    await page
      .locator('#ri-bio')
      .fill('7 năm kinh nghiệm phát triển và kiểm thử hệ thống phân tán.')
    await page.locator('#ri-motivation').fill('Xây dựng kho học liệu chất lượng cao trên OEP.')
    await page.locator('#ri-submit').click()

    // Redirects to /login with pending-review notice
    await expect(page).toHaveURL(/\/login$/)
    await expect(page.locator('.lp-alert--success')).toContainText(
      'Đơn đăng ký Giảng viên đã được tiếp nhận thành công'
    )

    // 3. Login with approved Instructor account -> /dashboard -> /assessment
    await page.locator('#lp-email').fill('instructor@vnu.edu.vn')
    await page.locator('#lp-password').fill('Password@123')
    await page.locator('#lp-submit').click()

    await expect(page).toHaveURL(/\/dashboard$/)
    await page.getByRole('link', { name: /Kiểm tra/i }).click()
    await expect(page).toHaveURL(/\/assessment$/)
    await expect(page.getByText('Quản lý đề thi (Giảng viên)')).toBeVisible()

    // 4. Select managed course explicitly ("Kiểm thử Tự động Full-Stack")
    const courseSelect = page.locator('select').first()
    await courseSelect.selectOption('20000000-0000-0000-0000-000000000002')

    // 5. Create Question Bank (TC-QUIZ-01)
    await page.getByRole('button', { name: /Ngân hàng câu hỏi/i }).click()
    await page.getByRole('button', { name: 'Thêm ngân hàng' }).click()
    await page
      .getByPlaceholder(/Ví dụ: Ngân hàng OOP Java/i)
      .fill('Ngân hàng Kiểm thử Playwright E2E')
    await page.getByRole('button', { name: 'Lưu ngân hàng' }).click()
    await expect(page.getByText('Ngân hàng Kiểm thử Playwright E2E')).toBeVisible()

    // 6. Create Quiz (TC-QUIZ-01)
    await page.getByRole('button', { name: /^Đề thi \(\d+\)$/ }).click()
    await page.getByRole('button', { name: 'Tạo bài thi mới' }).click()
    await page
      .getByPlaceholder(/Ví dụ: Kiểm tra giữa kỳ/i)
      .fill('Đề thi Giữa kỳ Automation Testing')
    await page
      .getByPlaceholder(/Hướng dẫn hoặc lưu ý/i)
      .fill('Bài kiểm tra tự động hóa giao diện người dùng')
    await page.getByRole('button', { name: 'Tạo bài thi', exact: true }).click()
    await expect(page.getByText('Đề thi Giữa kỳ Automation Testing')).toBeVisible()

    // 7. Add a TRUE_FALSE Question to the newly created Quiz
    // Note: Use 1.1 points to satisfy current HTML5 min=0.1 step=0.5 constraint (documented in BUG-013)
    await page.getByRole('button', { name: 'Soạn câu hỏi' }).click()
    await page.getByRole('button', { name: 'Thêm câu hỏi mới' }).click()
    await page.locator('form select').first().selectOption('TRUE_FALSE')
    await page.locator('form input[type="number"]').fill('1.1')
    await page
      .getByPlaceholder('Nhập nội dung câu hỏi tại đây...')
      .fill('Playwright hỗ trợ tự động chụp ảnh màn hình và quay video khi chạy E2E test.')
    await page.getByRole('button', { name: 'Lưu câu hỏi' }).click()

    await expect(page.getByText(/Tổng số câu:\s*1/)).toBeVisible()
    await expect(
      page.getByText('Playwright hỗ trợ tự động chụp ảnh màn hình và quay video khi chạy E2E test.')
    ).toBeVisible()
    await saveEvidenceScreenshot(page, 'happy-instructor-quiz-question-created.png')

    // Close question editor modal & preview quiz
    await page.locator('header button').last().click()
    await page.getByRole('button', { name: 'Làm thử' }).click()
    await expect(page.getByText('Exam Mode')).toBeVisible()
    await page.getByTitle('Thoát').click()

    // 8. Logout
    await page.getByRole('button', { name: /Đăng xuất/i }).click()
    await expect(page).toHaveURL(/\/login$/)
  })

  test('[Defect Evidence BUG-009, BUG-011 & BUG-013] Captures phone placeholder rejection, empty courseId API call, and invalid HTML5 step=0.5 min=0.1 on Question Editor', async ({
    page,
  }) => {
    test.info().annotations.push(
      {
        type: 'bug',
        description:
          'BUG-009: RegisterInstructorPage phone placeholder "0912 345 678" contains spaces rejected by backend @Pattern.',
      },
      {
        type: 'bug',
        description:
          'BUG-011: InstructorQuizManager displays first course in <select> while selectedCourseId state is empty string, sending POST /api/v1/courses//quizzes.',
      },
      {
        type: 'bug',
        description:
          'BUG-013: QuizQuestionEditor points input uses min="0.1" step="0.5" with default value=1, blocking integer point values via HTML5 stepMismatch.',
      }
    )

    const tracker = await setupMockBackend(page)

    // Part A — Reproduce BUG-009 on /register-instructor using suggested placeholder format "0912 345 678"
    await page.goto('/register-instructor')
    await page.locator('#ri-fullname').fill('ThS. Vũ Hải Yến')
    await page.locator('#ri-phone').fill('0912 345 678')
    await page.locator('#ri-email').fill('haiyen@vnu.edu.vn')
    await page.locator('#ri-submit').click()

    await expect(page.locator('.ri-alert-error')).toContainText('Số điện thoại không hợp lệ')
    await saveEvidenceScreenshot(page, 'BUG-009-instructor-phone-placeholder-error.png')

    // Part B — Reproduce BUG-011 on /assessment without touching <select> first
    await page.goto('/login')
    await page.locator('#lp-email').fill('instructor@vnu.edu.vn')
    await page.locator('#lp-password').fill('Password@123')
    await page.locator('#lp-submit').click()

    await expect(page).toHaveURL(/\/dashboard$/)
    await page.getByRole('link', { name: /Kiểm tra/i }).click()
    await expect(page).toHaveURL(/\/assessment$/)
    await expect(page.getByText('Kiểm tra Chương 1: REST API & JWT Security')).toBeVisible()

    // Immediately click "Tạo bài thi mới" without changing the course <select>
    await page.getByRole('button', { name: 'Tạo bài thi mới' }).click()
    await page.getByPlaceholder(/Ví dụ: Kiểm tra giữa kỳ/i).fill('Quiz lỗi thiếu courseId')
    await page.getByRole('button', { name: 'Tạo bài thi', exact: true }).click()

    // UI calls POST /api/v1/courses//quizzes (empty courseId) and displays error alert inside modal
    expect(tracker.lastRequestedUrls).toContain('POST /api/v1/courses//quizzes')
    await expect(page.getByText(/missing courseId/i)).toBeVisible()
    await saveEvidenceScreenshot(page, 'BUG-011-instructor-empty-course-id.png')
    await page.getByRole('button', { name: 'Hủy' }).click()

    // Part C — Reproduce BUG-013 on QuizQuestionEditor: default points=1 fails HTML5 stepMismatch (min="0.1" step="0.5")
    await page.locator('select').first().selectOption('20000000-0000-0000-0000-000000000001')
    await page.getByRole('button', { name: 'Soạn câu hỏi' }).click()
    await page.getByRole('button', { name: 'Thêm câu hỏi mới' }).click()
    await page.locator('form select').first().selectOption('TRUE_FALSE')
    await page
      .getByPlaceholder('Nhập nội dung câu hỏi tại đây...')
      .fill('Câu hỏi kiểm tra điểm mặc định = 1')
    await page.getByRole('button', { name: 'Lưu câu hỏi' }).click()

    const stepValidation = await page
      .locator('form input[type="number"]')
      .evaluate((el: HTMLInputElement) => ({
        valid: el.validity.valid,
        stepMismatch: el.validity.stepMismatch,
        message: el.validationMessage,
      }))
    expect(stepValidation.valid).toBe(false)
    expect(stepValidation.stepMismatch).toBe(true)

    await saveEvidenceScreenshot(page, 'BUG-013-question-points-step-validation.png')
    await saveEvidenceVideo(page, 'BUG-011-BUG-013-BUG-009-instructor-ui-bugs.webm')
  })
})
