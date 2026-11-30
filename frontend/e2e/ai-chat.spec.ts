import { test, expect } from '@playwright/test'
import { setupMockBackend } from './helpers/mock-backend'

/**
 * E2E Flow — Stream L1 (Assessment & Quiz Engine View)
 * Verifies quiz cards, open/locked status badges, and exam player modal
 */
test.describe('Assessment & Interactive Learning Flows', () => {
  test('Assessment page displays quizzes, status badges, and launches StudentQuizPlayer', async ({
    page,
  }) => {
    await setupMockBackend(page)
    await page.goto('/assessment')

    // 1. Verify assessment page heading
    await expect(page.getByRole('heading', { name: /Kiểm tra & Bài tập/i })).toBeVisible()

    // 2. Verify quiz card & open badge are rendered from API
    await expect(page.getByText('Kiểm tra Chương 1: REST API & JWT Security')).toBeVisible()
    await expect(page.getByText('Đang mở làm bài')).toBeVisible()

    // 3. Launch quiz player and verify Exam Mode header
    await page.getByRole('button', { name: /Làm bài ngay/i }).click()
    await expect(page.getByText('Exam Mode')).toBeVisible()
  })
})
