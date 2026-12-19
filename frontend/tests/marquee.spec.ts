import { expect, test } from '@playwright/test';
import { expectFocus, freshPage, moveUntil } from './helpers';

const movieId = 'a'.repeat(32);
const seriesId = 'b'.repeat(32);
const episodeId = 'c'.repeat(32);
const seasonId = 'd'.repeat(32);
const trailerId = 'e'.repeat(32);
const item = (id: string, name: string, type: string) => ({
	id, name, type, overview: 'A mystery unfolds.', runtime_s: 5400, official_rating: 'PG-13',
	community_rating: 7.4, genres: ['Mystery'], played: false, favorite: false, progress: 0,
	playable: type === 'Movie' || type === 'Episode'
});

test('movie details show trailer playback and credits, and episodes have their own details', async ({ page }) => {
	await page.route(`**/api/jellyfin/items/${movieId}`, (route) => route.fulfill({ json: {
		...item(movieId, 'Quiet Film', 'Movie'), trailer: { item_id: trailerId }, studios: ['Studio One'],
		people: [
			{ name: 'An Actor', role: 'Detective', type: 'Actor', image: null },
			{ name: 'A Director', role: '', type: 'Director', image: null }
		]
	} }));
	await freshPage(page, `/jellyfin/item/${movieId}`);
	await expect(page.getByRole('link', { name: 'Play Trailer' })).toHaveAttribute('href', `/jellyfin/play/${trailerId}?start=0`);
	await expect(page.getByRole('region', { name: 'Cast' }).getByText('Detective')).toBeVisible();
	await expect(page.getByRole('region', { name: 'Details' }).getByText('A Director')).toBeVisible();
	await expect(page.getByRole('region', { name: 'Details' }).getByText('PG-13')).toBeVisible();

	const episode = { ...item(episodeId, 'Pilot', 'Episode'), episode: 1, season: 1, series_id: seriesId,
		series_name: 'Quiet Series', official_rating: 'TV-14', rating_from_series: true, premiere: '2025-01-02' };
	await page.route(`**/api/jellyfin/items/${seriesId}`, (route) => route.fulfill({ json: {
		...item(seriesId, 'Quiet Series', 'Series'), seasons: [item(seasonId, 'Season 1', 'Season')]
	} }));
	await page.route(`**/api/jellyfin/shows/${seriesId}/episodes?**`, (route) => route.fulfill({ json: { items: [episode] } }));
	await page.route(`**/api/jellyfin/items/${episodeId}`, (route) => route.fulfill({ json: episode }));
	await page.goto(`/jellyfin/item/${seriesId}`);
	await expect(page.getByRole('button', { name: 'Play episode 1: Pilot' })).toBeVisible();
	await page.getByRole('link', { name: 'Details for Pilot' }).click();
	await expect(page.getByRole('heading', { name: 'Pilot' })).toBeVisible();
	await expect(page.getByText('TV-14 (series rating)')).toBeVisible();
	await expect(page.getByRole('region', { name: 'Details' }).getByText('2025-01-02')).toBeVisible();
});

test('a YouTube trailer plays from the downloaded copy inside the app', async ({ page }) => {
	const videoId = 'abcdefghijk';
	let ready = false;
	const file = `/api/jellyfin/trailer/signed-${videoId}/file`;
	const preparing = { status: 'downloading', progress: 0.4, error: '', url: file };
	const done = { status: 'ready', progress: 1, error: '', url: file };
	await page.route(`**/api/jellyfin/items/${movieId}`, (route) => route.fulfill({ json: {
		...item(movieId, 'Quiet Film', 'Movie'),
		trailer: { url: `https://www.youtube.com/watch?v=${videoId}`, video_id: videoId }
	} }));
	await page.route(`**/api/jellyfin/trailer/${videoId}`, (route) => route.fulfill({ json: ready ? done : preparing }));
	await page.route(`**${file}`, (route) => route.fulfill({ status: 404 }));

	await freshPage(page, `/jellyfin/item/${movieId}`);
	await page.getByRole('button', { name: 'Play Trailer' }).click();
	const dialog = page.getByRole('dialog', { name: 'Quiet Film trailer' });
	await expect(dialog.getByRole('status')).toContainText('40%');

	ready = true;
	await expect(dialog.locator('video')).toHaveAttribute('src', file);
	await dialog.getByRole('button', { name: 'Close trailer' }).click();
	await expect(dialog).toBeHidden();
});

test('opening The Marquee with a remote focuses the library, not the search box, and never raises a keyboard', async ({ page }) => {
	await page.route('**/api/jellyfin/status', (r) => r.fulfill({ json: { configured: true, allowed: true, linked: true, user_name: 'me', is_admin: false, server_name: 'Den', version: '10.10' } }));
	await page.route('**/api/jellyfin/home', (r) => r.fulfill({ json: {
		resume: [item(movieId, 'Quiet Film', 'Movie')], next_up: [], latest: [],
		views: [{ ...item(seasonId, 'Movies', 'CollectionFolder'), playable: false }]
	} }));
	await freshPage(page, '/');
	await page.evaluate(() => localStorage.setItem('wc.remoteKeys', 'on')); // remote-key mode, as on the TV
	await page.goto('/jellyfin');
	await expect(page.getByRole('searchbox', { name: 'Search Jellyfin' })).toBeVisible();
	await expectFocus(page, /Quiet Film/);

	// Moving up onto the search box keeps the system keyboard down (OK opens the app's own keyboard).
	await moveUntil(page, 'ArrowUp', /Search movies and shows/);
	await expect(page.getByRole('searchbox', { name: 'Search Jellyfin' })).toHaveAttribute('inputmode', 'none');
	// The voice search mic sits right of the box, as on The Screen.
	await page.keyboard.press('ArrowRight');
	await expectFocus(page, /Voice search/);
	await page.keyboard.press('ArrowLeft');
	await expectFocus(page, /Search movies and shows/);

	// OK on the search box opens the app's keyboard; its OK runs the search (it used to do nothing).
	let asked = '';
	await page.route('**/api/jellyfin/search?**', (r) => { asked = new URL(r.request().url()).searchParams.get('q') ?? ''; return r.fulfill({ json: { items: [item(movieId, 'Quiet Film', 'Movie')] } }); });
	await page.keyboard.press('Enter');
	const osk = page.getByRole('dialog', { name: 'Search Jellyfin' });
	await expect(osk).toBeVisible();
	for (const k of ['q', 'u']) await osk.getByRole('button', { name: k, exact: true }).click();
	await osk.getByRole('button', { name: 'OK', exact: true }).click();
	await expect(page).toHaveURL(/[?&]q=qu/);
	await expect(page.getByRole('heading', { name: 'In your library' })).toBeVisible();
	expect(asked).toBe('qu');
});

const linked = { configured: true, allowed: true, linked: true, user_name: 'me', is_admin: false, server_name: 'Den', version: '10.10' };
const title = (id: number, name: string, status = 'none', media_type = 'movie') => ({
	tmdb_id: id, media_type, title: name, year: 2026, date: '2026-10-01', overview: 'Out there.', rating: 7.1,
	poster: null, backdrop: null, status, jellyfin_id: status === 'available' ? movieId : null
});

test('search also finds titles outside the library and people, and Add to wanted requests them', async ({ page }) => {
	await page.route('**/api/jellyfin/status', (r) => r.fulfill({ json: linked }));
	await page.route('**/api/jellyfin/home', (r) => r.fulfill({ json: { resume: [], next_up: [], latest: [], views: [] } }));
	await page.route('**/api/jellyfin/seerr/status', (r) => r.fulfill({ json: { configured: true, allowed: true } }));
	await page.route('**/api/jellyfin/seerr/discover', (r) => r.fulfill({ json: [{ id: 'trending', title: 'Trending this week' }] }));
	await page.route('**/api/jellyfin/seerr/discover/trending?**', (r) => r.fulfill({ json: { id: 'trending', title: 'Trending this week', items: [title(5, 'Hot Thing')], page: 1, pages: 1 } }));
	await page.route('**/api/jellyfin/search?**', (r) => r.fulfill({ json: { items: [] } }));
	await page.route('**/api/jellyfin/seerr/search?**', (r) => r.fulfill({ json: {
		titles: [title(1, 'Far Film'), title(2, 'Owned Film', 'available')],
		people: [{ id: 9, name: 'Ann Actor', image: null, department: 'Acting', known_for: ['Far Film'] }]
	} }));
	let wanted: unknown = null;
	await page.route('**/api/jellyfin/seerr/title/movie/1', (r) => r.fulfill({ json: {
		...title(1, 'Far Film'), tagline: '', genres: ['Drama'], runtime_min: 101, official_rating: 'PG', studios: [], status_text: 'Released',
		cast: [{ id: 9, name: 'Ann Actor', role: 'Lead', image: null }], crew: [{ role: 'Director', names: 'Dee Rector' }],
		seasons: [], trailer_key: null, original_title: 'Far Film', imdb_id: null
	} }));
	await page.route('**/api/jellyfin/seerr/title/movie/1/similar', (r) => r.fulfill({ json: { items: [] } }));
	await page.route('**/api/jellyfin/seerr/request', (r) => { wanted = r.request().postDataJSON(); return r.fulfill({ json: { ok: true, status: 'requested' } }); });
	await page.route('**/api/jellyfin/seerr/person/9', (r) => r.fulfill({ json: {
		id: 9, name: 'Ann Actor', biography: 'Born to act.', birth: '1980-01-01', death: null, birthplace: 'Oslo', department: 'Acting',
		image: null, cast: [title(1, 'Far Film', 'requested'), title(2, 'Owned Film', 'available')], crew: []
	} }));

	await freshPage(page, '/jellyfin');
	await expect(page.getByRole('heading', { name: 'Trending this week' })).toBeVisible();
	await expect(page.getByRole('link', { name: /Hot Thing/ })).toBeVisible();
	await page.getByRole('searchbox', { name: 'Search Jellyfin' }).fill('far');
	await expect(page).toHaveURL(/[?&]q=far/); // follows typing
	await expect(page.getByRole('heading', { name: 'Not in your library' })).toBeVisible();
	await expect(page.getByRole('link', { name: /Owned Film/ })).toHaveCount(0);
	await expect(page.getByRole('link', { name: 'Ann Actor', exact: true })).toHaveAttribute('href', '/jellyfin/person/9');

	await page.getByRole('link', { name: 'Far Film (2026)' }).click();
	await expect(page.getByRole('heading', { name: 'Far Film' })).toBeVisible();
	await expect(page.getByText('Dee Rector')).toBeVisible();
	await page.getByRole('button', { name: /Add to wanted/ }).click();
	await expect(page.getByRole('button', { name: /Wanted/ })).toBeVisible();
	expect(wanted).toEqual({ media_type: 'movie', tmdb_id: 1 });

	await page.getByRole('link', { name: /Ann Actor/ }).click();
	await expect(page.getByRole('heading', { name: 'Ann Actor' })).toBeVisible();
	await expect(page.getByText('Born to act.')).toBeVisible();
	await expect(page.getByRole('link', { name: /Owned Film/ })).toHaveAttribute('href', `/jellyfin/item/${movieId}`);
});

test('a library cast member opens their page with library titles and the online biography', async ({ page }) => {
	const personId = 'f'.repeat(32);
	await page.route(`**/api/jellyfin/items/${movieId}`, (route) => route.fulfill({ json: {
		...item(movieId, 'Quiet Film', 'Movie'), people: [{ id: personId, name: 'An Actor', role: 'Detective', type: 'Actor', image: null }]
	} }));
	await page.route(`**/api/jellyfin/items/${movieId}/similar`, (r) => r.fulfill({ json: { items: [item(seriesId, 'Alike Show', 'Series')] } }));
	await page.route(`**/api/jellyfin/people/${personId}`, (r) => r.fulfill({ json: {
		id: personId, name: 'An Actor', overview: '', birth: null, death: null, birthplace: null, tmdb_id: 77, image: null,
		items: [item(movieId, 'Quiet Film', 'Movie')]
	} }));
	await page.route('**/api/jellyfin/seerr/status', (r) => r.fulfill({ json: { configured: true, allowed: true } }));
	await page.route('**/api/jellyfin/seerr/person/77', (r) => r.fulfill({ json: {
		id: 77, name: 'An Actor', biography: 'A long career.', birth: null, death: null, birthplace: null, department: 'Acting',
		image: null, cast: [title(3, 'Elsewhere Film')], crew: []
	} }));
	await freshPage(page, `/jellyfin/item/${movieId}`);
	await expect(page.getByRole('heading', { name: 'More like this' })).toBeVisible();
	await page.getByRole('link', { name: /An Actor/ }).click();
	await expect(page.getByRole('heading', { name: 'An Actor' })).toBeVisible();
	await expect(page.getByText('A long career.')).toBeVisible();
	await expect(page.getByRole('heading', { name: 'In your library' })).toBeVisible();
	await expect(page.getByRole('link', { name: /Elsewhere Film/ })).toHaveAttribute('href', '/jellyfin/title/movie/3');
});

test('title pages add Rotten Tomatoes and IMDb scores after TMDB and Jellyfin ratings', async ({ page }) => {
	const ext = { rt_critics: 83, rt_critics_label: 'Certified Fresh', rt_audience: 85, rt_audience_label: 'Upright',
		rt_url: null, imdb: 8.7, imdb_url: null };
	await page.route(`**/api/jellyfin/items/${movieId}`, (route) => route.fulfill({ json: {
		...item(movieId, 'Quiet Film', 'Movie'), critic_rating: 82, tmdb_id: 603, external_ratings: ext
	} }));
	await page.route(`**/api/jellyfin/items/${movieId}/similar`, (r) => r.fulfill({ json: { items: [] } }));
	await freshPage(page, `/jellyfin/item/${movieId}`);
	await expect(page.locator('.hero .facts')).toContainText('★ 7.4 · RT 83% · Audience 85% · IMDb 8.7');
	const details = page.getByRole('region', { name: 'Details' });
	await expect(details).toContainText('Critics’ score82%Community rating7.4 / 10Rotten Tomatoes critics83% · Certified Fresh');
	await expect(details).toContainText('Rotten Tomatoes audience85% · UprightIMDb rating8.7 / 10');

	await page.route('**/api/jellyfin/seerr/title/tv/7', (r) => r.fulfill({ json: {
		...title(7, 'Far Show'), media_type: 'tv', rating: 7.9, tagline: '', genres: [], runtime_min: null, official_rating: null,
		studios: [], status_text: '', cast: [], crew: [], seasons: [], trailer_key: null, original_title: 'Far Show', imdb_id: null,
		external_ratings: { ...ext, rt_audience: null, rt_audience_label: null, imdb: null }
	} }));
	await page.route('**/api/jellyfin/seerr/title/tv/7/similar', (r) => r.fulfill({ json: { items: [] } }));
	await freshPage(page, '/jellyfin/title/tv/7');
	await expect(page.locator('.hero .facts')).toContainText('★ 7.9 · RT 83%');
	await expect(page.locator('.hero .facts')).not.toContainText('IMDb');
	await expect(page.locator('.details-section').filter({ hasText: 'Details' })).toContainText('TMDB rating7.9 / 10Rotten Tomatoes critics83% · Certified Fresh');
});
