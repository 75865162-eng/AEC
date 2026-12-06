const { defineConfig, devices } = require('@playwright/test');

/**
 * 补货建议 E2E 验收配置。
 * 基线 URL 与登录凭据通过环境变量注入，不写入代码：
 *   BASE_URL=https://aecob.com  AUTH_ACCOUNT=xxx  AUTH_PASSWORD=xxx  npx playwright test
 */
module.exports = defineConfig({
  testDir: './tests',
  timeout: 60000,
  expect: { timeout: 10000 },
  fullyParallel: false,
  retries: 0,
  reporter: [['list'], ['html', { outputFolder: 'playwright-report' }]],
  use: {
    baseURL: process.env.BASE_URL || 'https://aecob.com',
    trace: 'on-first-retry',
    screenshot: 'only-on-failure',
    consoleErrors: [],
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
});
