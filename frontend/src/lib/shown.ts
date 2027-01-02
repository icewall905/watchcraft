import { api, currentProfileId } from '$lib/api';

// Which playlist cards were really on screen, so "not played" can be told from "never shown".
// Batched: sent after a short pause, or when the page is hidden.
export interface ShownItem { video_id: string; category_id: number }

const DWELL_MS = 1000;
const FLUSH_MS = 3000;
const BATCH = 100; // the server's limit per request
const REPEAT_MS = 30 * 60 * 1000; // the server counts one visit per half hour
const sent = new Map<string, number>();
/** Queued per profile: switching profile before a flush must not move the cards to the other one. */
const queues = new Map<string, ShownItem[]>();
let timer: ReturnType<typeof setTimeout> | undefined;

function flush(keepalive = false) {
	clearTimeout(timer);
	timer = undefined;
	for (const [profileId, items] of queues)
		for (let i = 0; i < items.length; i += BATCH) void api.markShown(items.slice(i, i + BATCH), profileId, keepalive).catch(() => {});
	queues.clear();
}

export function recordShown(video_id: string, category_id: number | null | undefined) {
	const profileId = currentProfileId();
	if (!category_id || !profileId) return;
	const key = `${profileId}:${category_id}:${video_id}`;
	const at = Date.now();
	if (at - (sent.get(key) ?? -Infinity) < REPEAT_MS) return;
	sent.set(key, at);
	queues.set(profileId, [...(queues.get(profileId) ?? []), { video_id, category_id }]);
	timer ??= setTimeout(() => flush(), FLUSH_MS);
}

interface ShownParams { videoId: string; categoryId?: number | null }

/** Svelte action: record the card once at least half of it has been on screen for a second. */
export function shown(node: HTMLElement, params: ShownParams) {
	if (typeof IntersectionObserver === 'undefined') return {};
	let current = params;
	let dwell: ReturnType<typeof setTimeout> | undefined;
	let visible = false;
	const arm = () => {
		clearTimeout(dwell);
		if (visible && current.categoryId) dwell = setTimeout(() => { if (!document.hidden) recordShown(current.videoId, current.categoryId); }, DWELL_MS);
	};
	const io = new IntersectionObserver((entries) => { visible = entries[entries.length - 1].isIntersecting; arm(); }, { threshold: 0.5 });
	io.observe(node);
	return {
		update(next: ShownParams) {
			if (next.videoId === current.videoId && next.categoryId === current.categoryId) return;
			current = next;
			arm();
		},
		destroy() { clearTimeout(dwell); io.disconnect(); }
	};
}

if (typeof window !== 'undefined') {
	addEventListener('pagehide', () => flush(true));
	document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'hidden') flush(true); });
}
