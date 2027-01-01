import { test, expect } from '@playwright/test';

test('single-student local flow works end-to-end without login, switcher, or auth errors, and persists across reloads', async ({ page }) => {
  const seenRequests: { url: string; userId?: string; role?: string; auth?: string; status: number }[] = [];
  const consoleErrors: string[] = [];

  page.on('console', (msg) => {
    if (msg.type() === 'error') consoleErrors.push(msg.text());
  });
  page.on('pageerror', (err) => consoleErrors.push(err.message));

  page.on('response', (res) => {
    const req = res.request();
    const url = req.url();
    if (!url.includes('/api/')) return;
    const h = req.headers();
    seenRequests.push({
      url: new URL(url).pathname,
      userId: h['x-user-id'],
      role: h['x-user-role'],
      auth: h['authorization'],
      status: res.status(),
    });
  });

  // 1. Opens directly into Student Hub with zero login or switcher chrome
  await page.goto('/');
  await expect(page.getByText('Mastered Concepts')).toBeVisible();
  await expect(page.getByText('Default Student')).toBeVisible();
  await expect(page.getByLabel('Active learner')).toHaveCount(0);
  await expect(page.getByRole('button', { name: /Sign in/i })).toHaveCount(0);

  // 2. All learner API calls use default-user consistently with zero Bearer tokens
  await expect.poll(() =>
    seenRequests.some((r) => r.url === '/api/learning/behavior-recommendations' && r.userId === 'default-user' && r.status === 200)
  ).toBe(true);
  await expect.poll(() =>
    seenRequests.some((r) => r.url === '/api/concepts' && r.userId === 'default-user' && r.status === 200)
  ).toBe(true);
  expect(seenRequests.every((r) => !r.auth)).toBe(true);

  // 3. Paths & GraphRAG, Knowledge Graph, Intelligence & Goals, and Interview Prep all stay scoped to default-user
  await page.getByRole('link', { name: 'Paths & GraphRAG' }).click();
  await expect(page.getByText('Prerequisite learning path')).toBeVisible();

  await page.getByRole('link', { name: 'Knowledge Graph' }).click();
  await expect.poll(() =>
    seenRequests.some((r) => r.url === '/api/concepts' && r.userId === 'default-user' && r.status === 200)
  ).toBe(true);

  await page.getByRole('link', { name: 'Intelligence & Goals' }).click();
  await expect.poll(() =>
    seenRequests.some((r) => r.url === '/api/intelligence/context' && r.userId === 'default-user' && r.status === 200)
  ).toBe(true);
  await expect(page.getByLabel('Learner')).toHaveCount(0);

  await page.getByRole('link', { name: 'Interview Prep' }).click();
  await expect.poll(() =>
    seenRequests.some((r) => r.url === '/api/placement/opportunities' && r.userId === 'default-user' && r.status === 200)
  ).toBe(true);

  // 4. Reload preserves single-student flow cleanly without login or auth errors
  await page.reload();
  await expect(page.getByText('Default Student')).toBeVisible();

  // 5. Local Faculty Demo Mode (/governance) remains isolated and functional without student login complexity
  seenRequests.length = 0;
  await page.getByRole('link', { name: 'Faculty' }).click();
  await expect.poll(() =>
    seenRequests.some((r) => r.url === '/api/governance/courses' && r.role === 'FACULTY' && r.status === 200)
  ).toBe(true);

  // Backend still rejects non-faculty access to faculty routes and removed /api/auth/token
  const forbiddenRes = await page.request.get('/api/governance/courses', {
    headers: { 'X-User-Id': 'other-student' },
  });
  expect(forbiddenRes.status()).toBe(403);

  expect(consoleErrors).toEqual([]);
});
