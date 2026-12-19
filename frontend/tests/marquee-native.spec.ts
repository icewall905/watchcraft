import { expect, test } from '@playwright/test';
import { freshPage } from './helpers';

// Inside the projector app (scripts/projector/hub-player) the page gets `window.wcNative`: mpv under the page.
// Here a stand-in records what the page asks of it and lets the test push mpv's state.

const MOVIE = 'f'.repeat(32);
const media = '/api/jellyfin/xmedia/signed/';
const track = (index: number, label: string, extra: Record<string, unknown> = {}) =>
	({ index, label, lang: 'eng', codec: 'x', default: false, forced: false, external: false, url: null, burned: false, ...extra });
const play = {
	session: 's1', method: 'DirectPlay', kind: 'file', url: media + 'film.mkv', start_s: 30, duration_s: 6000,
	audio: [track(1, 'English 5.1'), track(2, 'Danish stereo')],
	subtitles: [track(3, 'English (in file)'), track(5, 'Danish (Jellyfin)', { external: true, url: media + 'da.vtt' })],
	audio_index: 1, subtitle_index: 5, transcode_reasons: [],
	item: { id: MOVIE, name: 'Quiet Film', type: 'Movie' }, next: null, video: { width: 3840, height: 2160, codec: 'hevc', framerate: 25 }, stray_video: true
};

test('in the projector app The Marquee drives mpv under its own controls', async ({ page }) => {
	await page.addInitScript(() => {
		const w = window as unknown as Record<string, unknown>;
		const calls: unknown[][] = [];
		const listeners = new Set<(s: unknown) => void>();
		w.__calls = calls;
		w.__emit = (s: unknown) => listeners.forEach((f) => f(s));
		const rec = (name: string) => (...a: unknown[]) => { calls.push([name, ...a]); return Promise.resolve(name === 'load' ? { ok: true } : undefined); };
		w.wcNative = {
			version: 1, load: rec('load'), pause: rec('pause'), seek: rec('seek'), setAudio: rec('setAudio'), setSub: rec('setSub'), stop: rec('stop'),
			onState: (f: (s: unknown) => void) => { listeners.add(f); return () => listeners.delete(f); }
		};
	});
	let asked: Record<string, unknown> = {};
	await page.route('**/api/jellyfin/items/*/play', (r) => { asked = r.request().postDataJSON(); return r.fulfill({ json: play }); });
	const reports: { position_s: number; event: string }[] = [];
	await page.route('**/api/jellyfin/progress', (r) => { reports.push(r.request().postDataJSON()); return r.fulfill({ json: { ok: true } }); });
	const calls = () => page.evaluate(() => (window as unknown as { __calls: unknown[][] }).__calls);
	const emit = (s: Record<string, unknown>) => page.evaluate((st) => (window as unknown as { __emit: (x: unknown) => void }).__emit({
		active: true, position: 0, duration: 6000, paused: false, buffering: false, ended: false, error: '', hwdec: 'nvdec', video: 'hevc · 3840×2160', audio: 'eac3 · 5.1', fps: 25, ...st
	}), s);

	await freshPage(page, `/jellyfin/play/${MOVIE}`);

	// The film opens in mpv with Jellyfin's tracks: original file, the chosen audio and the Jellyfin subtitle file by name.
	await expect.poll(async () => (await calls()).find((c) => c[0] === 'load')).toBeTruthy();
	expect(asked).toMatchObject({ external: true });
	const load = (await calls()).find((c) => c[0] === 'load')![1] as Record<string, unknown>;
	expect(load).toMatchObject({ start: 30, aid: 1, sid: 'no', framerate: 25, title: 'Quiet Film', lavf: true });
	expect(load.url).toMatch(/\/api\/jellyfin\/xmedia\/signed\/film\.mkv$/);
	expect(load.subs).toEqual([{ url: expect.stringMatching(/da\.vtt$/), title: 'Danish (Jellyfin)', lang: 'eng', select: true }]);

	// The page is see-through over the film; there is no <video> of its own.
	await expect(page.locator('html')).toHaveClass(/wc-native-video/);
	await expect(page.locator('.player video')).toHaveCount(0);

	await emit({ position: 75 });
	await expect(page.locator('.bottom .time')).toContainText('1:15');

	// Its own buttons drive mpv.
	await page.getByRole('button', { name: 'Pause' }).click();
	await page.getByRole('button', { name: 'Forward 10 seconds' }).click();
	await expect.poll(async () => (await calls()).filter((c) => c[0] === 'pause' || c[0] === 'seek')).toEqual([['pause', true], ['seek', 85]]);

	// Audio and subtitles switch inside mpv without reopening the film; the in-file subtitle goes by mpv's number.
	await page.getByRole('button', { name: 'Audio' }).click();
	await page.getByRole('button', { name: 'Danish stereo' }).click();
	await page.getByRole('button', { name: 'Subtitles' }).click();
	await page.getByRole('button', { name: 'English (in file)' }).click();
	await page.getByRole('button', { name: 'Subtitles' }).click();
	await page.getByRole('button', { name: 'Danish (Jellyfin)' }).click();
	await expect.poll(async () => (await calls()).filter((c) => c[0] === 'setAudio' || c[0] === 'setSub'))
		.toEqual([['setAudio', 2], ['setSub', 1], ['setSub', expect.stringMatching(/da\.vtt$/)]]);
	expect((await calls()).filter((c) => c[0] === 'load')).toHaveLength(1);
	await expect(page.getByRole('button', { name: 'Quality' })).toHaveCount(0);

	// Playback info says how mpv decodes.
	await page.getByRole('button', { name: 'Playback info' }).click();
	await expect(page.getByRole('dialog', { name: 'Player options' })).toContainText('Graphics card (nvdec)');
	await page.getByRole('button', { name: 'Close' }).click();

	// Leaving stops mpv and reports where the film was left.
	await page.getByRole('button', { name: 'Back', exact: true }).click();
	await expect.poll(async () => (await calls()).some((c) => c[0] === 'stop')).toBe(true);
	await expect.poll(() => reports.some((r) => r.event === 'stopped' && r.position_s >= 75)).toBe(true);
	await expect(page.locator('html')).not.toHaveClass(/wc-native-video/);
});
