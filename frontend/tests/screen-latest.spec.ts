import { test, expect, type Page } from '@playwright/test';
import { freshPage, remoteKeys, resetBackend } from './helpers';

// The Screen opens on the newest videos from every playlist: a strip of tiles that drives the stage above it.
test.use({ serviceWorkers: 'block' });

const titles = ['How a lighthouse lens bends light across the sea and why it still matters to ships today', 'Building a cedar canoe', 'Octopus dreams',
	'Bread without kneading', 'The quiet bridge', 'Night trains of Europe', 'A tiny steam engine', 'Moss under a microscope', 'Repairing a radio', 'Kites in winter', 'Salt', 'The last ferry'];
const lists = [['🔬', 'Science', '#59c2ff'], ['🪚', 'Woodworking', '#ffb547'], ['🌍', 'Slow travel', '#3ddc97']];

async function mock(page: Page) {
	const items = titles.map((title, i) => ({
		video: { id: `latest${String(i).padStart(5, '0')}`, title, channel_name: 'Harbour Films', duration_s: 600 + i * 37, offline: false },
		category_id: (i % 3) + 1, emoji: lists[i % 3][0], category: lists[i % 3][1], color: lists[i % 3][2],
		score: 90 - i, summary: i === 1 ? '' : `Clear and calm. Reason ${i}.`,
		added_at: new Date(Date.now() - (i < 3 ? i * 1000 : i * 86400_000)).toISOString()
	}));
	await page.route('**/api/feed/latest', (r) => r.fulfill({ json: items }));
	await page.route('**/api/thumb/**', (r) => {
		const hue = (Number(/latest(\d+)/.exec(r.request().url())?.[1] ?? 0) * 47) % 360;
		return r.fulfill({ contentType: 'image/svg+xml', body: `<svg xmlns="http://www.w3.org/2000/svg" width="1280" height="720"><rect width="1280" height="720" fill="hsl(${hue} 45% 35%)"/><circle cx="900" cy="300" r="220" fill="hsl(${hue + 40} 70% 65%)"/></svg>` });
	});
}

test.beforeEach(async ({ page, request }) => { 
	await resetBackend(request);
	const cat = await (await request.post('/api/categories', { data: { name: 'Below', brief: 'x' } })).json();
	await request.post('/api/candidates', { data: { video_id: 'belowaaaaaa', category_id: cat.id } });
	await mock(page);
});

const stage = (page: Page) => page.getByRole('region', { name: 'New on your playlists' });
const tiles = (page: Page) => stage(page).locator('.pick');

for (const [name, width, height] of [['projector', 853, 480], ['tv', 1920, 1080]] as const) {
	test(`remote: browsing the tiles changes the stage and OK plays (${name})`, async ({ page }) => {
		await page.setViewportSize({ width, height });
		await remoteKeys(page);
		await freshPage(page, '/tv');
		await expect(tiles(page).first()).toBeFocused();
		await expect(stage(page).getByText('3 new today')).toBeVisible();
		await expect(stage(page).getByRole('heading', { level: 1 })).toHaveText(titles[0]);
		await expect(stage(page).locator('.art img')).toHaveCount(1);
		await page.waitForTimeout(700);
		await page.screenshot({ path: `test-results/latest-${name}.png` });
		const stripTop = await stage(page).locator('.strip').evaluate((e) => e.getBoundingClientRect().top);
		for (let i = 1; i < titles.length; i++) {
			await page.keyboard.press('ArrowRight');
			await page.waitForTimeout(120);
			await expect(tiles(page).nth(i)).toBeFocused();
			await expect(stage(page).getByRole('heading', { level: 1 })).toHaveText(titles[i]);
			const box = await tiles(page).nth(i).evaluate((e) => { const r = e.getBoundingClientRect(); return { l: r.left, r: r.right, b: r.bottom, w: innerWidth, h: innerHeight }; });
			expect(box.l, `tile ${i}`).toBeGreaterThanOrEqual(0);
			expect(box.r, `tile ${i}`).toBeLessThanOrEqual(box.w);
			expect(box.b, `tile ${i}`).toBeLessThanOrEqual(box.h);
			// Titles and reasons of any length leave the tiles where they are.
			expect(await stage(page).locator('.strip').evaluate((e) => e.getBoundingClientRect().top)).toBeCloseTo(stripTop, 0);
		}
		await page.waitForTimeout(700);
		await page.screenshot({ path: `test-results/latest-${name}-end.png` });
		// Down leaves the showcase, Up comes back to the same tile with the title on screen.
		await page.keyboard.press('ArrowDown');
		await expect(tiles(page).last()).not.toBeFocused();
		await page.keyboard.press('ArrowUp');
		await expect(tiles(page).last()).toBeFocused();
		await expect(stage(page).getByRole('heading', { level: 1 })).toBeInViewport({ ratio: 1 });
		await page.keyboard.press('Enter');
		await expect(page).toHaveURL(/\/watch\/latest00011\?c=3/);
	});
}

test('mouse: pointing at a tile shows it on the stage', async ({ page }) => {
	await freshPage(page, '/');
	await tiles(page).nth(2).hover();
	await expect(stage(page).getByRole('heading', { level: 1 })).toHaveText(titles[2]);
	await stage(page).getByRole('heading', { level: 1 }).getByRole('link').click();
	await expect(page).toHaveURL(/\/watch\/latest00002/);
});

test('phone: fits the width', async ({ page }) => {
	await page.setViewportSize({ width: 390, height: 760 });
	await freshPage(page, '/');
	await expect(tiles(page).first()).toBeVisible();
	expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(0);
	await page.waitForTimeout(700);
	await page.screenshot({ path: 'test-results/latest-phone.png' });
});
