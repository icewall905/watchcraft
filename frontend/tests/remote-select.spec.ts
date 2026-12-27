import { test, expect, type Page } from '@playwright/test';
import { freshPage, remoteKeys } from './helpers';

const options = (page: Page) => page.getByRole('listbox').getByRole('option');

test.describe('with the remote', () => {
	test.beforeEach(async ({ page }) => { await remoteKeys(page); });

	test('OK opens a menu, arrows choose, OK applies it and Back leaves it alone', async ({ page }) => {
		await page.route('**/api/hub/memes/items?*', (route) => route.fulfill({ json: { total: 1, items: [{ id: 1, title: 'One', summary: '', first_seen: 1, url: 'https://example.com/meme', provider: 'mastodon', state: {} }] } }));
		await freshPage(page, '/memes');
		await page.getByText('Filter your feed', { exact: true }).click();
		const menu = page.getByLabel('Time range filter');
		await menu.focus();
		await page.keyboard.press('Enter');
		await expect(options(page).first()).toBeFocused(); // the current choice
		await page.keyboard.press('ArrowDown');
		await expect(options(page).nth(1)).toBeFocused();
		await page.keyboard.press('Backspace');
		await expect(options(page)).toHaveCount(0);
		await expect(menu).toBeFocused();
		expect(new URL(page.url()).searchParams.get('since')).toBeNull();

		await page.keyboard.press('Enter');
		await expect(options(page).first()).toBeFocused();
		await page.keyboard.press('ArrowDown');
		await page.keyboard.press('Enter');
		await expect(options(page)).toHaveCount(0);
		await expect(menu).toBeFocused();
		await expect.poll(() => new URL(page.url()).searchParams.get('since')).toBeTruthy();
		expect(await menu.evaluate((e: HTMLSelectElement) => e.selectedIndex)).toBe(1);
	});

	test('search menus are reachable and keep the choice', async ({ page }) => {
		await freshPage(page, '/find?q=test');
		const sort = page.getByLabel('Sort', { exact: true });
		await sort.focus();
		await expect(sort).toBeFocused();
		await page.keyboard.press('Enter');
		await expect(page.getByRole('dialog', { name: 'Sort' })).toBeVisible();
		await expect(options(page).first()).toBeFocused();
		await page.keyboard.press('ArrowDown');
		await page.keyboard.press('Enter');
		await expect(sort).toHaveValue('newest');
		await expect(sort).toBeFocused();
		await page.keyboard.press('Enter');
		await expect(options(page).nth(1)).toBeFocused(); // reopens on the new choice
	});
});

test('without the remote the browser menu is left alone', async ({ page }) => {
	await page.addInitScript(() => localStorage.setItem('wc.remoteKeys', 'off'));
	await freshPage(page, '/find?q=test');
	const sort = page.getByLabel('Sort', { exact: true });
	await sort.focus();
	await page.keyboard.press('Enter');
	await expect(page.getByRole('dialog', { name: 'Sort' })).toHaveCount(0);
});
