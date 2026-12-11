import { expect, test } from '@playwright/test'
import fs from 'node:fs'
import path from 'node:path'
import { installWavesMockBackend, SCREENSHOTS_DIR, VIDEOS_DIR } from './helpers/mock-waves-backend'

async function loginAsAlice(page: import('@playwright/test').Page) {
  await page.goto('/login')
  await page.locator('input[type="email"]').fill('alice@oep.vn')
  await page.locator('input[type="password"]').fill('StrongPass123!')
  await page.getByRole('button', { name: 'Đăng nhập' }).click()
  await expect(page).toHaveURL('/student')
}

test.describe('Student Waves 2-4 End-to-End Learning, Quiz & AI Tutor Journeys', () => {
  test('E2E-STU-01: Student discovers cohort, enrolls via invite code OEP2026, and enters Sequential Learning Space', async ({
    page,
  }) => {
    await installWavesMockBackend(page)
    await loginAsAlice(page)

    await page.getByRole('button', { name: 'Mở menu tài khoản' }).click()
    await page.getByRole('link', { name: 'Khám phá khóa học' }).click()
    await expect(page).toHaveURL('/student/explore')

    await expect(page.getByText('Kỹ thuật RAG & Hệ thống Đa Tác tử')).toBeVisible()
    await page.getByRole('button', { name: 'Nhập mã để học' }).click()

    await page.getByPlaceholder('VD: KB7GJ4FE').fill('OEP2026')
    await page.locator('form').getByRole('button', { name: 'Vào học' }).click()

    // Now enrolled -> click "Vào học" on the RAG course card
    const ragCard = page.locator('.surface', { hasText: 'Kỹ thuật RAG & Hệ thống Đa Tác tử' })
    await ragCard.getByRole('button', { name: 'Vào học' }).click()

    await expect(page).toHaveURL(/\/student\/courses\/course-2/)
    await expect(page.getByText('Bài 1: Kiến trúc Hybrid Retrieval & pgvector').first()).toBeVisible()
    await expect(page.getByText('Lan truyền ngược (Backpropagation)')).toBeVisible()

    await page.screenshot({
      path: path.join(SCREENSHOTS_DIR, 'happy-wave2-student-invite-enrolled.png'),
      fullPage: true,
    })
  })

  test('E2E-STU-02: Student takes online quiz in Course Viewer, selects answer, confirms submission, and views 10/10 score', async ({
    page,
  }) => {
    await installWavesMockBackend(page)
    await loginAsAlice(page)

    await page.goto('/student/courses/course-1?view=quizzes')
    await expect(page.getByText('Bài kiểm tra nhanh: Đạo hàm hàm hợp')).toBeVisible()

    await page.getByRole('button', { name: 'Làm bài' }).click()
    await expect(page.getByText(/Câu 1 \(10 điểm\):/)).toBeVisible()

    await page.getByText("f'(g(x)) · g'(x)").click()
    await page.getByRole('button', { name: 'Nộp bài' }).click()

    await expect(page.getByText('Sau khi nộp bạn không thể sửa bài làm này.')).toBeVisible()
    await page.getByRole('button', { name: 'Nộp bài' }).last().click()

    await expect(page.getByText(/10\s*\/\s*10/)).toBeVisible()

    await page.screenshot({
      path: path.join(SCREENSHOTS_DIR, 'happy-wave3-student-quiz-submitted.png'),
      fullPage: true,
    })
  })

  test('E2E-STU-03: Student asks Wave 4 AI Tutor a course question and receives Socratic grounded answer with citation & quota update', async ({
    page,
  }) => {
    await installWavesMockBackend(page)
    await loginAsAlice(page)

    await page.goto('/student/courses/course-1?view=ai')
    await expect(page.getByTestId('ai-quota-badge')).toContainText('Còn 18/20 lượt hôm nay')

    await page.locator('#ai-tutor-question').fill('Giải thích quy tắc đạo hàm hàm hợp?')
    await page.getByRole('button', { name: 'Gửi' }).click()

    await expect(page.getByText(/Theo tài liệu Bài 1, đạo hàm hàm hợp/)).toBeVisible()
    await expect(page.getByText(/Bài 1: Quy tắc đạo hàm hàm hợp/).first()).toBeVisible()
    await expect(page.getByTestId('ai-quota-badge')).toContainText('Còn 17/20 lượt hôm nay')

    await page.screenshot({
      path: path.join(SCREENSHOTS_DIR, 'happy-wave4-student-ai-tutor-chat.png'),
      fullPage: true,
    })
  })

  test('E2E-BUG-FE-02: ARCHIVED_STATIC course lacks entry/extension button on My Courses and COMPLETED course shows blank grades on GradesPage', async ({
    page,
  }) => {
    await installWavesMockBackend(page)
    const video = page.video()
    await loginAsAlice(page)

    // 1. Open My Courses (/student/my-courses)
    await page.goto('/student/my-courses')
    await expect(page.getByRole('heading', { name: 'Khóa học của tôi' })).toBeVisible()

    const archivedCard = page.locator('div.rounded-2xl', { hasText: 'Nhập môn Cơ sở dữ liệu Phân tán' }).first()
    await expect(archivedCard).toBeVisible()
    // BUG-FE-02a: ARCHIVED_STATIC card has NO button to open /student/courses/course-archived or redeem Extension Code!
    await expect(archivedCard.getByRole('button')).toHaveCount(0)

    // 2. Open GradesPage (/student/grades)
    await page.goto('/student/grades')
    await expect(page.getByRole('heading', { name: 'Điểm số' })).toBeVisible()

    const completedSection = page.locator('section', { hasText: 'Kiến trúc Microservices & Cloud Native' })
    await expect(completedSection).toBeVisible()
    // BUG-FE-02b: Completed course has a graded 9.5/10 final exam on server, yet displays "Chưa có điểm nào."!
    await expect(completedSection).toContainText('Chưa có điểm nào.')

    await page.screenshot({
      path: path.join(SCREENSHOTS_DIR, 'BUG-FE-02-archived-unreachable-and-completed-grades-blank.png'),
      fullPage: true,
    })

    await page.context().close()
    if (video) {
      const videoPath = await video.path()
      fs.copyFileSync(videoPath, path.join(VIDEOS_DIR, 'BUG-FE-02-student-archived-and-grades.webm'))
    }
  })
})
