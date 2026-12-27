import { test, expect, type Page } from '@playwright/test';
import { execFileSync } from 'node:child_process';
import { mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { freshPage, remoteKeys, resetBackend } from './helpers';

// Back shows the list as it was, without a reload (see backCache). A video watched to the end must be gone from it.
const DATA = process.env.BT_E2E_DATA;
const BACKEND = process.env.BT_E2E_BACKEND;
test.skip(!DATA || !BACKEND, 'needs scripts/e2e.sh');
test.use({ serviceWorkers: 'block' });

const ids = [0, 1, 2, 3].map((n) => `wleaves000${n}`);
let auto = 0;
let manual = 0;

test.beforeEach(async ({ request }) => {
	await resetBackend(request);
	auto = (await (await request.post('/api/categories', { data: { name: 'Curated', brief: 'x' } })).json()).id;
	manual = (await (await request.post('/api/categories', { data: { name: 'Hand picked', kind: 'manual' } })).json()).id;
	for (const id of ids) {
		mkdirSync(join(DATA!, 'media', 'wl'), { recursive: true });
		execFileSync('ffmpeg', ['-y', '-loglevel', 'error', '-f', 'lavfi', '-i', 'color=c=teal:duration=20:size=320x180:rate=10', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', '-movflags', '+faststart', join(DATA!, 'media', 'wl', `${id}.mp4`)]);
	}
	execFileSync(join(BACKEND!, '.venv/bin/python'), ['-c', `
from bt.db import session
from bt.models import Candidate, Download, Video, now
with session() as s:
    for n, vid in enumerate(${JSON.stringify(ids)}):
        s.merge(Video(id=vid, title=f"Leaves {n}", channel_name="Test", duration_s=20, fetched_at=now()))
        s.merge(Download(video_id=vid, status="done", path=f"wl/{vid}.mp4", size_bytes=1000, height=180, progress=1.0))
        for cat in (${auto}, ${manual}):
            s.add(Candidate(category_id=cat, video_id=vid, status="accepted", score=90 - n, judged_at=now()))
    s.commit()
`], { cwd: BACKEND, env: { ...process.env, BT_DATA_DIR: DATA! } });
});

const card = (page: Page, cat: number, id: string) => page.locator(`.card a.hit[href="/watch/${id}?c=${cat}"]`);

/** Play the focused card, stop at `at` seconds and go back to the list. */
async function watchTo(page: Page, at: number) {
	await page.keyboard.press('Enter');
	await expect(page).toHaveURL(/\/watch\//);
	const video = page.locator('video').first();
	await expect.poll(() => video.evaluate((v: HTMLVideoElement) => v.duration)).toBeGreaterThan(19);
	await expect.poll(() => video.evaluate((v: HTMLVideoElement) => v.currentTime)).toBeGreaterThan(0.2);
	await video.evaluate((v: HTMLVideoElement, t) => { v.currentTime = t; v.pause(); }, at);
	await page.waitForTimeout(400);
	await page.keyboard.press('Escape');
	await expect(page).not.toHaveURL(/\/watch\//);
}

for (const where of ['screen', 'category'] as const) {
	test(`${where}: a watched video is gone after Back and the remote stays on its neighbour`, async ({ page }) => {
		await remoteKeys(page);
		await page.route('**/api/thumb/**', (r) => r.fulfill({ contentType: 'image/svg+xml', body: '<svg xmlns="http://www.w3.org/2000/svg" width="16" height="9"/>' }));
		await freshPage(page, where === 'screen' ? '/tv' : `/category/${auto}`);
		await card(page, auto, ids[1]).focus();
		await watchTo(page, 5);
		await expect(card(page, auto, ids[1])).toBeFocused(); // stopped early: still there
		let loads = 0;
		await page.route('**/api/feed/**', (r) => { loads++; return r.continue(); });
		await watchTo(page, 17);
		await expect(card(page, auto, ids[1])).toHaveCount(0);
		await expect(card(page, auto, ids[2])).toBeFocused();
		if (where === 'screen') {
			await expect(page.locator('.latest .pick', { hasText: 'Leaves 1' })).toHaveCount(0);
			await expect(card(page, manual, ids[1])).toHaveCount(1); // hand-picked lists keep it
		}
		expect(loads).toBeLessThanOrEqual(1); // only the player's own "up next"
		await page.reload();
		await expect(card(page, auto, ids[2])).toBeVisible();
		await expect(card(page, auto, ids[1])).toHaveCount(0); // the server agrees
	});
}
