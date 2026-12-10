import { expect, test } from '@playwright/test'
import fs from 'node:fs'
import path from 'node:path'
import { installWavesMockBackend, SCREENSHOTS_DIR, VIDEOS_DIR } from './helpers/mock-waves-backend'

test.describe('Wave 1 Identity/OTP, Wave 4 Open Badges 3.0 & Cross-User Cache Security', () => {
  test('E2E-AUTH-01: Guest registers with PDPD/Heartbeat consent, verifies 6-digit OTP, accesses Student Portal, and logs out', async ({
    page,
  }) => {
    await installWavesMockBackend(page)

    await page.goto('/register')
    await expect(page.getByRole('heading', { name: 'Đăng ký học sinh' })).toBeVisible()

    const inputs = page.locator('form input:not([type="checkbox"])')
    await inputs.nth(0).fill('Nguyễn Minh Khôi')
    await inputs.nth(1).fill('minhkhoi@oep.vn')
    await inputs.nth(2).fill('StrongPass123!')

    const registerBtn = page.getByRole('button', { name: 'Đăng ký' })
    await expect(registerBtn).toBeDisabled()

    await page.locator('input[type="checkbox"]').check()
    await expect(registerBtn).toBeEnabled()
    await registerBtn.click()

    await expect(page).toHaveURL(/\/verify-email\?email=minhkhoi%40oep\.vn/)
    await expect(page.getByRole('heading', { name: 'Xác thực email' })).toBeVisible()

    await page.getByPlaceholder('123456').fill('123456')
    await page.getByRole('button', { name: 'Xác thực & đăng nhập' }).click()

    await expect(page).toHaveURL('/student')
    await expect(page.getByText('Nguyễn Minh Khôi').first()).toBeVisible()

    await page.screenshot({
      path: path.join(SCREENSHOTS_DIR, 'happy-wave1-register-otp-verified.png'),
      fullPage: true,
    })

    await page.getByRole('button', { name: 'Mở menu tài khoản' }).click()
    await page.getByRole('button', { name: 'Đăng xuất' }).click()
    await expect(page).toHaveURL('/login')
  })

  test('E2E-AUTH-02: Guest verifies RS256 Open Badges 3.0 certificate with QR & JSON-LD without student email leak', async ({
    page,
  }) => {
    await installWavesMockBackend(page)

    await page.goto('/verify-certificate?code=OEP-2026-0001')
    await expect(page.getByText('Chứng chỉ hợp lệ.')).toBeVisible()
    await expect(page.getByText('Chữ ký số RS256 hợp lệ')).toBeVisible()
    await expect(page.getByText('Kiến trúc Microservices & Cloud Native')).toBeVisible()
    await expect(page.getByText('Điểm tổng kết: 94.5%')).toBeVisible()

    await page.getByRole('button', { name: 'Xem JSON-LD' }).click()
    await expect(page.getByText('OpenBadgeCredential')).toBeVisible()

    // Privacy invariant: public verification must never expose learner email
    await expect(page.locator('body')).not.toContainText('alice@oep.vn')

    await page.screenshot({
      path: path.join(SCREENSHOTS_DIR, 'happy-wave4-open-badge-verified.png'),
      fullPage: true,
    })
  })

  test('E2E-BUG-FE-01: Unauthenticated QR deep-link dropped on Login + Cross-User TanStack Query PII Cache Leak after Logout', async ({
    page,
  }) => {
    await installWavesMockBackend(page)
    const video = page.video()

    // 1. Visit QR invite deep-link while unauthenticated -> ProtectedRoute redirects to /login
    await page.goto('/student/explore?courseId=course-2&code=OEP2026')
    await expect(page).toHaveURL('/login')

    // Login as Alice -> BUG-FE-04: LoginPage drops ?courseId=course-2&code=OEP2026 query string (from.search)!
    await page.locator('input[type="email"]').fill('alice@oep.vn')
    await page.locator('input[type="password"]').fill('StrongPass123!')
    await page.getByRole('button', { name: 'Đăng nhập' }).click()
    await expect(page).toHaveURL('/student/explore')

    // 2. Alice opens ProfilePage, caching ['profile'] with Alice's PII (alice@oep.vn, 0901112222)
    await page.getByRole('button', { name: 'Mở menu tài khoản' }).click()
    await page.getByRole('link', { name: 'Hồ sơ cá nhân' }).click()
    await expect(page).toHaveURL('/student/profile')
    await expect(page.locator('input[disabled]')).toHaveValue('alice@oep.vn')

    // 3. Alice clicks Logout
    await page.getByRole('button', { name: 'Mở menu tài khoản' }).click()
    await page.getByRole('button', { name: 'Đăng xuất' }).click()
    await expect(page).toHaveURL('/login')

    // 4. Bob logs in immediately in the same browser tab -> state.from sends Bob straight to /student/profile!
    await page.locator('input[type="email"]').fill('bob@oep.vn')
    await page.locator('input[type="password"]').fill('StrongPass123!')
    await page.getByRole('button', { name: 'Đăng nhập' }).click()
    await expect(page.getByText('Bob Trần').first()).toBeVisible()
    if (!page.url().endsWith('/student/profile')) {
      await page.getByRole('button', { name: 'Mở menu tài khoản' }).click()
      await page.getByRole('link', { name: 'Hồ sơ cá nhân' }).click()
    }
    await expect(page).toHaveURL('/student/profile')

    // BUG-FE-01 Reproduction: Header says Bob Trần, while ProfilePage displays Alice's cached email & phone!
    await expect(page.locator('input[disabled]')).toHaveValue('alice@oep.vn')

    await page.screenshot({
      path: path.join(SCREENSHOTS_DIR, 'BUG-FE-01-cross-user-pii-cache-leak.png'),
      fullPage: true,
    })

    await page.context().close()
    if (video) {
      const videoPath = await video.path()
      fs.copyFileSync(videoPath, path.join(VIDEOS_DIR, 'BUG-FE-01-cross-user-cache-leak.webm'))
    }
  })
})
