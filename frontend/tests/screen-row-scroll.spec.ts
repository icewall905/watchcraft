import { test, expect, type Page } from '@playwright/test';
import { freshPage, remoteKeys, resetBackend } from './helpers';

test.beforeEach(async ({ request }) => {
	await resetBackend(request);
	const cat = await (await request.post('/api/categories', { data: { name: 'Sideways', brief: 'x' } })).json();
	for (let v = 0; v < 20; v++) {
		await request.post('/api/candidates', { data: { video_id: `side${String(v).padStart(2, '0')}aaaaa`, category_id: cat.id } });
	}
});

const row = (page: Page) => page.locator('section.row', { hasText: 'Sideways' });
const left = (page: Page) => row(page).locator('[data-nav-row]').evaluate((e) => Math.round(e.scrollLeft));

test('mouse: arrows reach the last video of a playlist and back', async ({ page }) => {
	await page.setViewportSize({ width: 1400, height: 900 });
	await freshPage(page, '/');
	const right = page.getByRole('button', { name: 'Scroll Sideways right' });
	const back = page.getByRole('button', { name: 'Scroll Sideways left' });
	const last = row(page).getByRole('link', { name: /See all/ });
	await expect(right).toBeVisible();
	await expect(back).toHaveCount(0);
	await expect(last).not.toBeInViewport();
	for (let i = 0; i < 12 && (await right.count()); i++) { await right.click(); await page.waitForTimeout(100); }
	await expect(right).toHaveCount(0);
	await expect(last).toBeInViewport();
	await back.click();
	await expect(right).toBeVisible();
	expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(0);
	await page.screenshot({ path: 'test-results/row-scroll.png' });
});

test('remote: Right moves through the row and scrolls it', async ({ page }) => {
	await remoteKeys(page);
	await freshPage(page, '/tv');
	await row(page).locator('a.hit').first().focus();
	for (let i = 0; i < 10; i++) { await page.keyboard.press('ArrowRight'); await page.waitForTimeout(60); }
	expect(await left(page)).toBeGreaterThan(500);
	await expect(row(page).locator('a.hit').nth(10)).toBeFocused();
	await expect(row(page).locator('a.hit').nth(10)).toBeInViewport();
});
