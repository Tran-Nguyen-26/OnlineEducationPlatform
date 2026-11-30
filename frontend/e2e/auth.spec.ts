import { test, expect } from '@playwright/test'
import { saveEvidenceScreenshot, setupMockBackend } from './helpers/mock-backend'

/**
 * E2E Flow — Stream L1 (Auth, Password Recovery & Session Lifecycle)
 * Mapped to Test_Case_Specification.xlsx: TC-AUTH-03, TC-AUTH-04, TC-AUTH-05, TC-AUTH-12
 */
test.describe('Authentication & Password Recovery E2E Flows', () => {
  test('Login page renders required controls, validates empty/wrong credentials, and navigates to Choose Role', async ({
    page,
  }) => {
    await setupMockBackend(page)
    await page.goto('/login')

    await expect(page.locator('.lp-welcome-title')).toContainText('Chào mừng trở lại')
    const emailInput = page.locator('#lp-email')
    const passwordInput = page.locator('#lp-password')
    const submitBtn = page.locator('#lp-submit')

    await expect(emailInput).toBeVisible()
    await expect(passwordInput).toBeVisible()
    await expect(submitBtn).toBeVisible()

    // Empty submission validation
    await submitBtn.click()
    await expect(page.locator('.lp-alert--error')).toContainText('Vui lòng nhập địa chỉ email.')

    // Wrong password validation (TC-AUTH-05)
    await emailInput.fill('student@vnu.edu.vn')
    await passwordInput.fill('WrongPass@999')
    await submitBtn.click()
    await expect(page.locator('.lp-alert--error')).toContainText('Sai email hoặc mật khẩu')

    // Navigate to Choose Role -> Register
    await page.getByRole('link', { name: 'Tạo tài khoản' }).click()
    await expect(page).toHaveURL(/\/choose-role$/)
    await page.locator('#cr-btn-student').click()
    await expect(page).toHaveURL(/\/register$/)
  })

  test('Forgot Password 3-step OTP recovery flow -> Login with new password -> Logout (TC-AUTH-12)', async ({
    page,
  }) => {
    const tracker = await setupMockBackend(page)
    await page.goto('/forgot-password')

    // Step 1: Enter registered email
    await page.locator('#fp-email-input').fill('student@vnu.edu.vn')
    await page.locator('#fp-btn-send-email').click()

    // Step 2: Enter 6-digit OTP code (auto-submits on 6th digit)
    await expect(page.getByRole('heading', { name: 'Xác thực mã OTP' })).toBeVisible()
    const digits = tracker.lastOtpCode.split('')
    for (let i = 0; i < digits.length; i++) {
      await page.getByLabel(`Chữ số xác thực thứ ${i + 1}`).fill(digits[i])
    }

    // Step 3: Set strong new password satisfying all 4 security criteria
    await expect(page.getByRole('heading', { name: 'Đặt lại mật khẩu' })).toBeVisible()
    await page.locator('#fp-new-password').fill('ResetPass@2026')
    await page.locator('#fp-confirm-password').fill('ResetPass@2026')
    await page.locator('#fp-btn-save-password').click()

    // Step 4: Success screen -> Redirect to Login
    await expect(page.getByRole('heading', { name: 'Đặt lại mật khẩu thành công!' })).toBeVisible()
    await saveEvidenceScreenshot(page, 'happy-forgot-password-success.png')
    await page.locator('#fp-btn-login-now').click()

    // Login using the newly reset password -> Dashboard -> Logout
    await expect(page).toHaveURL(/\/login$/)
    await expect(page.locator('.lp-alert--success')).toContainText('Đặt lại mật khẩu thành công')
    await page.locator('#lp-password').fill('ResetPass@2026')
    await page.locator('#lp-submit').click()

    await expect(page).toHaveURL(/\/dashboard$/)
    await expect(page.getByRole('heading', { name: 'Tổng quan' })).toBeVisible()

    await page.getByRole('button', { name: /Đăng xuất/i }).click()
    await expect(page).toHaveURL(/\/login$/)
  })
})
