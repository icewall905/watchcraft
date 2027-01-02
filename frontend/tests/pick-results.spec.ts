import { test, expect } from '@playwright/test';
import { execFileSync } from 'node:child_process';
import { join } from 'node:path';

// Cards that were on screen are reported once, and Statistics shows what came of the picks.
const DATA = process.env.BT_E2E_DATA;
const BACKEND = process.env.BT_E2E_BACKEND;

test.skip(!DATA || !BACKEND, 'needs scripts/e2e.sh (seeds candidates in the throwaway data dir)');

test.beforeAll(() => {
	execFileSync(join(BACKEND!, '.venv/bin/python'), ['-c', `
from datetime import timedelta
from sqlmodel import select
from bt.db import init_db, session
from bt.models import Candidate, Category, Profile, Video, WatchHistory, now
init_db()
with session() as s:
    pid = s.exec(select(Profile)).first().id
    cat = Category(profile_id=pid, name="Pick results test", brief="b")
    s.add(cat); s.commit()
    old = now() - timedelta(days=20)
    for i in range(40):
        vid = f"pickres{i:04}"
        s.merge(Video(id=vid, title=f"Pick result {i:02}", channel_id=f"UC{i}", channel_name="Test", duration_s=600))
        s.add(Candidate(category_id=cat.id, video_id=vid, status="accepted", source="search: x", score=90 - i // 2,
                        created_at=old, judged_at=old))
    s.add(WatchHistory(profile_id=pid, video_id="pickres0039", position_s=590, duration_s=600, finished=True,
                       started_at=old + timedelta(days=2)))
    s.commit()
`], { cwd: BACKEND, env: { ...process.env, BT_DATA_DIR: DATA! } });
});

// The data dir is shared with the other specs: leave no old activity behind for the statistics tests.
test.afterAll(() => {
	execFileSync(join(BACKEND!, '.venv/bin/python'), ['-c', `
from sqlmodel import delete, select
from bt.db import session
from bt.models import Candidate, Category, Video, VideoImpression, WatchHistory
with session() as s:
    for cid in s.exec(select(Category.id).where(Category.name == "Pick results test")).all():
        s.exec(delete(Candidate).where(Candidate.category_id == cid))
        s.exec(delete(VideoImpression).where(VideoImpression.category_id == cid))
        s.exec(delete(Category).where(Category.id == cid))
    s.exec(delete(WatchHistory).where(WatchHistory.video_id.startswith("pickres")))
    s.exec(delete(Video).where(Video.id.startswith("pickres")))
    s.commit()
`], { cwd: BACKEND, env: { ...process.env, BT_DATA_DIR: DATA! } });
});

test.beforeEach(async ({ page }) => {
	await page.route('**/api/thumb/**', (route) => route.fulfill({ status: 200, contentType: 'image/svg+xml',
		body: '<svg xmlns="http://www.w3.org/2000/svg" width="160" height="90"/>' }));
});

test('cards on screen are reported once, cards below the fold are not', async ({ page, request }) => {
	const cats = await (await request.get('/api/categories')).json();
	const id = cats.find((c: { name: string }) => c.name === 'Pick results test').id;
	const sent: string[] = [];
	page.on('request', (r) => {
		if (r.url().endsWith('/api/history/shown')) for (const i of r.postDataJSON().items) { expect(i.category_id).toBe(id); sent.push(i.video_id); }
	});
	await page.goto(`/category/${id}`);
	await expect(page.locator('.grid-cards .card').first()).toBeVisible();
	await expect.poll(() => sent.length, { timeout: 10000 }).toBeGreaterThan(0);
	const first = [...sent];
	expect(first.length).toBeLessThan(39);

	await page.evaluate(() => window.scrollTo(0, document.body.scrollHeight));
	await expect.poll(() => sent.length, { timeout: 10000 }).toBeGreaterThan(first.length);
	await page.evaluate(() => window.scrollTo(0, 0));
	await page.waitForTimeout(4500);
	expect(new Set(sent).size).toBe(sent.length);

	const row = (await (await request.get('/api/stats/picks')).json()).playlists.find((p: { id: number }) => p.id === id);
	expect(row.shown).toBe(sent.length + 1); // the played one counts as shown
});

test('statistics shows pick results on a phone and a wide screen', async ({ page }) => {
	for (const width of [390, 1280]) {
		await page.setViewportSize({ width, height: 800 });
		await page.goto('/stats');
		const panel = page.getByRole('region', { name: 'Pick results' });
		const row = panel.getByRole('row', { name: /Pick results test/ });
		await expect(row).toBeVisible();
		await expect(row.getByRole('cell').nth(0)).toHaveText('40');
		await expect(row.getByRole('cell').nth(2)).toContainText('1');
		expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(0);
		await panel.screenshot({ path: `${process.env.SHOTS ?? DATA}/picks-${width}.png` });
	}
});
