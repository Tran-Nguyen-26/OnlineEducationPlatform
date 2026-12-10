import { expect, test } from '@playwright/test'
import path from 'node:path'
import { installWavesMockBackend, SCREENSHOTS_DIR } from './helpers/mock-waves-backend'

async function loginAsTeacher(page: import('@playwright/test').Page) {
  await page.goto('/login')
  await page.locator('input[type="email"]').fill('teacher@oep.vn')
  await page.locator('input[type="password"]').fill('StrongPass123!')
  await page.getByRole('button', { name: 'Đăng nhập' }).click()
  await expect(page).toHaveURL('/teacher')
}

test.describe('Instructor Waves 2-3 Blind Grading, Peer Appeal Resolution & Content Flagging', () => {
  test('E2E-INS-01: Instructor grades blind essay question, resolves >15% delta peer appeal, and logs out', async ({
    page,
  }) => {
    const state = await installWavesMockBackend(page)
    await loginAsTeacher(page)

    await page.getByRole('link', { name: /Cần chấm bài/ }).click()
    await expect(page).toHaveURL('/teacher/grading')

    await expect(page.getByText('Học viên ẩn danh #A19F')).toBeVisible()
    await expect(page.getByText('Lệch > 15% (18.5%)')).toBeVisible()

    // Grade pending essay
    const essayCard = page.locator('div.rounded-lg', { hasText: 'Học viên ẩn danh #A19F' }).first()
    await essayCard.locator('input[type="number"]').fill('9.25')
    await essayCard.locator('input:not([type="number"])').fill('Giải thích chính xác ý nghĩa hình học của Gradient.')
    await essayCard.getByRole('button', { name: 'Lưu điểm' }).click()

    await expect.poll(() => state.lastGradedEssayPayload?.score).toBe(9.25)

    // Resolve open peer appeal
    const appealCard = page.locator('div.rounded-lg', { hasText: 'Bài luận Tuần 2: Chuỗi Taylor' }).first()
    await appealCard.getByPlaceholder('Phản hồi cho học sinh (bắt buộc)').fill('Chấp nhận bổ sung điểm phần dư Lagrange.')
    await appealCard.getByPlaceholder('Điểm mới (tùy chọn)').fill('9.0')
    await appealCard.getByRole('button', { name: 'Chấp nhận' }).click()

    await expect(page.getByText('Chấp nhận bổ sung điểm phần dư Lagrange.')).toBeVisible()

    await page.screenshot({
      path: path.join(SCREENSHOTS_DIR, 'happy-wave3-instructor-essay-and-appeal-graded.png'),
      fullPage: true,
    })

    await page.getByRole('button', { name: 'Đăng xuất' }).click()
    await expect(page).toHaveURL('/login')
  })

  test('E2E-INS-02: Instructor reviews read-only course content and submits a Content/Rubric Issue Flag', async ({
    page,
  }) => {
    const state = await installWavesMockBackend(page)
    await loginAsTeacher(page)

    await page.goto('/teacher/courses/course-1')
    await expect(page.getByRole('heading', { name: 'Giải tích & Tối ưu hóa AI' })).toBeVisible()
    await expect(page.getByText('Tài liệu lý thuyết Đạo hàm')).toBeVisible()

    await page.getByRole('button', { name: /Báo lỗi nội dung \/ Rubric/ }).first().click()
    await page.locator('#flag-category').selectOption('RUBRIC_ISSUE')
    await page.locator('#flag-description').fill('Thang điểm tiêu chí 2 cần tách rõ phần chứng minh công thức.')
    await page.getByRole('button', { name: 'Gửi báo lỗi' }).click()

    await expect.poll(() => state.contentFlags.length).toBe(1)

    await page.screenshot({
      path: path.join(SCREENSHOTS_DIR, 'happy-wave2-instructor-content-flag.png'),
      fullPage: true,
    })
  })

  test('E2E-BUG-FE-03: Teacher EssayRow input outside <form> bypasses HTML5 maxPoints=10 validation and posts score=999', async ({
    page,
  }) => {
    const state = await installWavesMockBackend(page)
    await loginAsTeacher(page)

    await page.goto('/teacher/grading')
    const essayCard = page.locator('div.rounded-lg', { hasText: 'Học viên ẩn danh #A19F' }).first()
    await expect(essayCard.getByText('Điểm (tối đa 10)')).toBeVisible()

    // Enter 999 into input[max="10"] and click "Lưu điểm"
    await essayCard.locator('input[type="number"]').fill('999')

    await page.screenshot({
      path: path.join(SCREENSHOTS_DIR, 'BUG-FE-05-grading-maxpoints-validation-bypass.png'),
      fullPage: true,
    })

    await essayCard.getByRole('button', { name: 'Lưu điểm' }).click()

    // BUG-FE-05 Reproduction: Browser min/max constraint never fires because EssayRow has no <form>; API receives 999!
    await expect.poll(() => state.lastGradedEssayPayload?.score).toBe(999)
  })
})
