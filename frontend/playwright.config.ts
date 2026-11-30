import path from 'node:path'
import { defineConfig, devices } from '@playwright/test'

const evidenceArtifactsDir = path.resolve(
  import.meta.dirname,
  '../docs/testing/evidence/playwright-artifacts'
)

/**
 * Playwright E2E configuration for OnlineEducationPlatform
 * Automatically captures screenshots, videos, and traces into docs/testing/evidence/
 */
export default defineConfig({
  testDir: './e2e',
  outputDir: evidenceArtifactsDir,
  fullyParallel: true,
  expect: {
    timeout: 15000,
  },
  forbidOnly: !!process.env.CI,
  retries: process.env.CI ? 2 : 0,
  workers: process.env.CI ? 1 : undefined,
  reporter: process.env.CI ? [['html'], ['github']] : [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL: process.env.E2E_BASE_URL || 'http://localhost:5173',
    viewport: { width: 1440, height: 900 },
    screenshot: 'on',
    video: 'on',
    trace: 'on',
  },
  projects: [
    {
      name: 'chromium',
      use: { ...devices['Desktop Chrome'] },
    },
  ],
  webServer: process.env.E2E_BASE_URL
    ? undefined
    : {
        command: process.env.CI ? 'npm run preview -- --port 5173' : 'npm run dev',
        url: 'http://localhost:5173',
        reuseExistingServer: !process.env.CI,
        timeout: 120000,
      },
})
