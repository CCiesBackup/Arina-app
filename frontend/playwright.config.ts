import { defineConfig, devices } from '@playwright/test';

export default defineConfig({
  testDir: './e2e',
  fullyParallel: false,
  workers: 1,
  timeout: 240_000,
  expect: { timeout: 15_000 },
  reporter: 'list',
  use: {
    ...devices['Desktop Chrome'],
    channel: process.env['E2E_BROWSER_CHANNEL'] || undefined,
    baseURL: process.env['E2E_STUDY_URL'] || 'http://127.0.0.1:18080',
    trace: 'retain-on-failure',
  },
});
