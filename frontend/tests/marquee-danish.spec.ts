import { expect, test } from '@playwright/test';
import { freshPage } from './helpers';

const movieId = 'a'.repeat(32);
const film = {
	id: movieId, name: 'Rød', library_name: 'Turning Red', original_title: 'Turning Red', type: 'Movie',
	overview: 'Mei Lee er en stærk og nørdet 13-årig pige.', runtime_s: 5980, official_rating: 'PG',
	dk_rating: { label: '7', estimated: false }, community_rating: 7.3, genres: ['Animation', 'Familie'],
	premiere: '2022-03-10', played: false, favorite: false, progress: 0, playable: true, localized: 'da'
};

test('Danish switches formats and Marquee age ratings for the profile, and switches back', async ({ page }) => {
	const profile = (await (await page.request.get('/api/profiles')).json())[0];
	await page.route(`**/api/jellyfin/items/${movieId}`, (route) => route.fulfill({ json: film }));
	try {
		await freshPage(page, '/settings?tab=appearance');
		const region = page.getByLabel('Language and region');
		await expect(region.getByRole('button', { name: /^Default/ })).toHaveAttribute('aria-pressed', 'true');

		// Default: the library's own rating string and ISO dates, as before.
		await page.goto(`/jellyfin/item/${movieId}`);
		const details = page.getByRole('region', { name: 'Details' });
		await expect(details.getByText('2022-03-10')).toBeVisible();
		await expect(details.getByText('PG', { exact: true })).toBeVisible();
		await expect(page.locator('html')).toHaveAttribute('lang', 'en');

		await page.goto('/settings?tab=appearance');
		await region.getByRole('button', { name: /^Dansk/ }).click();
		await expect(region.getByRole('button', { name: /^Dansk/ })).toHaveAttribute('aria-pressed', 'true');
		await expect(page.locator('html')).toHaveAttribute('lang', 'da');
		expect(await page.evaluate(() => (1234.5).toLocaleString())).toBe('1.234,5');

		await page.goto(`/jellyfin/item/${movieId}`);
		await expect(page.getByRole('heading', { name: 'Rød' })).toBeVisible();
		await expect(details.getByText('7 (Medierådet)')).toBeVisible();
		await expect(details.getByText('10. marts 2022')).toBeVisible();
		await expect(details.getByText('1 t. 40 min.')).toBeVisible();
		await expect(page.locator('.hero .rating')).toHaveText('7');

		// A rating estimated from another country's says so.
		await page.route(`**/api/jellyfin/items/${movieId}`, (route) => route.fulfill({ json: { ...film, dk_rating: { label: '7', estimated: true } } }));
		await page.reload();
		await expect(details.getByText('7 (Medierådet estimate from PG)')).toBeVisible();
		await expect(page.locator('.hero .rating')).toHaveText('≈ 7');

		await page.goto('/settings?tab=appearance');
		await region.getByRole('button', { name: /^Default/ }).click();
		await expect(page.locator('html')).toHaveAttribute('lang', 'en');
	} finally {
		await page.request.patch(`/api/profiles/${profile.id}`, { data: { prefs: { ...profile.prefs, locale: null } } });
	}
});
