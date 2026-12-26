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

// The projector and TV run with animations on; the other specs turn them off.
for (const [name, motion, gap] of [['step by step', 'no-preference', 600], ['held down', 'no-preference', 90], ['without animations', 'reduce', 60]] as const) {
	test(`remote: the row follows the focus (${name})`, async ({ page }) => {
		await page.emulateMedia({ reducedMotion: motion });
		await remoteKeys(page);
		await page.addInitScript(() => {
			// Chromium 122 (projector) ignores a smooth scrollIntoView inside a row when the page need not move.
			const native = Element.prototype.scrollIntoView;
			Element.prototype.scrollIntoView = function (o) {
				if (typeof o === 'object' && o.behavior === 'smooth' && this.closest('[data-nav-row]') && !this.matches('[data-nav-row]')) return;
				native.call(this, o);
			};
		});
		await freshPage(page, '/tv');
		await row(page).locator('a.hit').first().focus();
		for (let i = 1; i <= 10; i++) {
			await page.keyboard.press('ArrowRight');
			await page.waitForTimeout(gap);
			const card = row(page).locator('a.hit').nth(i);
			await expect(card).toBeFocused();
			// The first press may still be animating; from then on the focused card is on screen at every step.
			if (i > 1) expect(await card.evaluate((e) => { const r = e.getBoundingClientRect(); return r.left >= 0 && r.right <= innerWidth; }), `card ${i}`).toBe(true);
		}
		expect(await left(page)).toBeGreaterThan(500);
		for (let i = 9; i >= 0; i--) { await page.keyboard.press('ArrowLeft'); await page.waitForTimeout(gap); }
		await expect.poll(() => left(page)).toBe(0);
	});
}
