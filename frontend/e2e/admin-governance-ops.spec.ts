import { expect, test } from '@playwright/test'
import path from 'node:path'
import { installWavesMockBackend, SCREENSHOTS_DIR } from './helpers/mock-waves-backend'

async function loginAsRootAdmin(page: import('@playwright/test').Page) {
  await page.goto('/login')
  await page.locator('input[type="email"]').fill('rootadmin@oep.vn')
  await page.locator('input[type="password"]').fill('Admin@12345!')
  await page.getByRole('button', { name: 'Đăng nhập' }).click()
  await expect(page).toHaveURL('/admin')
}

test.describe('Admin Waves 1-5 User Governance & Mass Exam Operations', () => {
  test('E2E-ADM-01: Root Admin provisions new student account with temporary password, suspends active user, and logs out', async ({
    page,
  }) => {
    const state = await installWavesMockBackend(page)
    await loginAsRootAdmin(page)

    await page.getByRole('link', { name: 'Người dùng' }).click()
    await expect(page).toHaveURL('/admin/users')
    await expect(page.getByText('Root Admin')).toBeVisible()

    // Provision a new student
    await page.getByRole('button', { name: 'Thêm học sinh' }).click()
    const modalForm = page.locator('form')
    await modalForm.locator('input').nth(0).fill('Trần Học Viên Mới')
    await modalForm.locator('input').nth(1).fill('provisioned@oep.vn')
    await modalForm.locator('button[type="submit"]').click()

    await expect(page.getByText('Temp@Password2026!')).toBeVisible()
    await page.keyboard.press('Escape')

    // Suspend Bob's account
    await page.getByRole('button', { name: 'Tạm ngưng Bob Trần' }).click()
    await expect.poll(() => state.accounts['bob@oep.vn'].accountStatus).toBe('DISABLED')

    await page.screenshot({
      path: path.join(SCREENSHOTS_DIR, 'happy-wave1-admin-user-management.png'),
      fullPage: true,
    })

    await page.getByRole('button', { name: 'Đăng xuất' }).click()
    await expect(page).toHaveURL('/login')
  })

  test('E2E-ADM-02: Admin monitors Outbox/DLQ pipelines, activates Exam Panic Mode with confirmation, and restores normal traffic', async ({
    page,
  }) => {
    await installWavesMockBackend(page)
    await loginAsRootAdmin(page)

    await page.getByRole('link', { name: 'Vận hành' }).click()
    await expect(page).toHaveURL('/admin/ops')
    await expect(page.getByRole('heading', { name: 'Vận hành' })).toBeVisible()

    // Validation requires reason before activating Exam Panic Mode
    await page.getByRole('button', { name: 'Bật Exam Panic Mode' }).click()
    await expect(page.getByText('Vui lòng nhập lý do trước khi bật Exam Panic Mode.')).toBeVisible()

    await page.getByLabel('Lý do Exam Panic Mode').fill('Thi tập trung 500 thí sinh K2026')
    await page.getByRole('button', { name: 'Bật Exam Panic Mode' }).click()
    await page.getByRole('button', { name: 'Xác nhận bật' }).click()

    await expect(
      page.getByText(/Cảnh báo: Exam Panic Mode đang BẬT/),
    ).toBeVisible()
    await expect(page.getByText('Thi tập trung 500 thí sinh K2026')).toBeVisible()

    await page.screenshot({
      path: path.join(SCREENSHOTS_DIR, 'happy-wave3-admin-exam-panic-ops.png'),
      fullPage: true,
    })

    // Turn off Exam Panic Mode
    await page.getByRole('button', { name: 'Tắt Exam Panic Mode' }).click()
    await page.getByRole('button', { name: 'Xác nhận tắt' }).click()
    await expect(page.getByRole('button', { name: 'Bật Exam Panic Mode' })).toBeVisible()
  })
})
