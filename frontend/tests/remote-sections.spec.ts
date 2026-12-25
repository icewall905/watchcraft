import { test, expect } from '@playwright/test';
import { freshPage, remoteKeys } from './helpers';
test.beforeEach(async ({ page }) => { await remoteKeys(page); });

test('memes: the remote opens the feed filters and reaches every one', async ({ page }) => {
	await page.route('**/api/hub/memes/items?*', (route) => route.fulfill({ json: { total: 1, items: [{ id: 1, title: 'One', summary: '', first_seen: 1, url: 'https://example.com/meme', provider: 'mastodon', state: {} }] } }));
	await freshPage(page, '/memes');
	const summary = page.getByText('Filter your feed', { exact: true });
	await expect(summary).toBeVisible();
	const tab = page.getByRole('tab').first();
	await tab.focus();
	await page.keyboard.press('ArrowDown');
	await expect(summary).toBeFocused();
	await page.keyboard.press('Enter');
	await page.keyboard.press('ArrowDown');
	await expect(page.getByRole('searchbox', { name: 'Filter memes' })).toBeFocused();
	await page.keyboard.press('ArrowDown');
	const label = () => page.evaluate(() => document.activeElement?.getAttribute('aria-label') ?? null);
	for (let i = 0; i < 4 && (await label()) !== 'Community filter'; i++) await page.keyboard.press('ArrowLeft');
	for (const name of ['Community', 'Language', 'Topic', 'Time range']) {
		await expect(page.getByLabel(`${name} filter`)).toBeFocused();
		await page.keyboard.press('ArrowRight');
	}
});

test('curator: the remote opens the suggestions that did not answer', async ({ page, request }) => {
	const made = await request.post('/api/hub/curators', { data: { name: 'Remote memes', description: '', content_types: ['meme'] } });
	expect(made.ok(), await made.text()).toBe(true);
	const { id } = await made.json();
	await page.route(`**/api/hub/curators/${id}/find-sources`, (route) => route.fulfill({ json: { added: [], skipped: [{ provider: 'rss', url: 'https://dead.example/feed', reason: 'timed out' }] } }));
	await freshPage(page, `/curators/${id}`);
	await page.getByRole('button', { name: 'Find sources' }).click();
	const summary = page.getByText('1 suggestion did not answer');
	await expect(summary).toBeVisible();
	await page.getByRole('button', { name: 'Dismiss' }).focus();
	await page.keyboard.press('ArrowUp');
	await expect(summary).toBeFocused();
	await page.keyboard.press('Enter');
	await expect(page.getByText('https://dead.example/feed: timed out')).toBeVisible();
	await request.delete(`/api/hub/curators/${id}`);
});
