import { defineConfig, devices } from '@playwright/test';

/**
 * Browser smoke tests against the built site. Build it first with `sbt buildSite` in the repository root, then run `npx playwright test` here.
 * Both projects use Chrome's strict autoplay rule, the setting under which the sound bugs of the alpha appeared.
 * Set CHROMIUM_PATH to use a Chromium that is already installed instead of Playwright's own.
 */
const strictAutoplay = {
  launchOptions: {
    args: ['--autoplay-policy=document-user-activation-required'],
    executablePath: process.env.CHROMIUM_PATH || undefined,
  },
};

export default defineConfig({
  testDir: './tests',
  timeout: 120_000,
  expect: { timeout: 15_000 },
  fullyParallel: true,
  // Each browser renders the game's WebGL in software. More than two at once makes the game too slow to start reliably.
  workers: 2,
  forbidOnly: !!process.env.CI,
  retries: process.env.CI ? 1 : 0,
  reporter: process.env.CI ? [['list'], ['html', { open: 'never' }]] : 'list',
  use: {
    baseURL: 'http://127.0.0.1:4173',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [
    { name: 'desktop', use: { ...devices['Desktop Chrome'], viewport: { width: 1280, height: 720 }, ...strictAutoplay } },
    { name: 'galaxy-s24', use: { ...devices['Galaxy S24 landscape'], ...strictAutoplay } },
  ],
  webServer: {
    // SITE_DIR lets a check run against another build, for example an old one, to confirm a test catches its bug.
    command: `python3 -m http.server 4173 --bind 127.0.0.1 --directory ${process.env.SITE_DIR || '../dist'}`,
    url: 'http://127.0.0.1:4173/index.html',
    reuseExistingServer: false,
    timeout: 30_000,
  },
});
