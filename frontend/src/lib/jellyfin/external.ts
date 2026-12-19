// An external player on this device: mpv on the projector box (scripts/projector/wc-mpv-bridge).
// Opt-in per device, because probing 127.0.0.1 from any other browser would ask for local-network access:
// opening The Hub with ?player=mpv turns it on, ?player=web turns it off again.
import type { Caps } from './api';

const KEY = 'wc.externalPlayer';
const BASE = 'http://127.0.0.1:47810';

export type ExternalStatus = { state: 'idle' | 'starting' | 'playing' | 'ended'; position: number; duration: number; paused: boolean; title: string; error: string };
export type ExternalPlay = { url: string; title: string; start_s: number; duration_s: number; aid?: number; sid?: number | 'no'; sub_files?: (string | { url: string; title: string; lang: string; select: boolean })[]; framerate?: number | null; lavf?: boolean };

/** Read ?player= from the address The Hub was opened with. */
export function rememberPlayerChoice(url: URL) {
	const p = url.searchParams.get('player');
	try {
		if (p === 'mpv') localStorage.setItem(KEY, 'mpv');
		else if (p === 'web') localStorage.removeItem(KEY);
	} catch { /* storage off */ }
}

export function externalWanted(): boolean {
	try { return localStorage.getItem(KEY) === 'mpv'; } catch { return false; }
}

/** What mpv plays: everything, in any container, with in-file audio and subtitle tracks. */
export const externalCaps = (): Caps & { native: boolean } =>
	({ hevc: true, av1: true, vp9: true, ac3: true, surround: true, hdr: true, max_height: 2160, native: true });

async function call<T>(method: 'GET' | 'POST', path: string, body?: unknown, ms = 4000): Promise<T> {
	const r = await fetch(BASE + path, {
		method, cache: 'no-store', signal: AbortSignal.timeout(ms),
		headers: body ? { 'content-type': 'application/json' } : undefined,
		body: body ? JSON.stringify(body) : undefined
	});
	const data = await r.json().catch(() => ({}));
	if (!r.ok) throw new Error(data.error || `mpv bridge HTTP ${r.status}`);
	return data as T;
}

export const mpv = {
	/** True when the bridge answers; short timeout so a missing bridge falls back to the page's player fast. */
	available: () => call<{ ok: boolean }>('GET', '/hello', undefined, 800).then((r) => !!r.ok).catch(() => false),
	play: (p: ExternalPlay) => call<{ ok: boolean }>('POST', '/play', p, 8000),
	status: () => call<ExternalStatus>('GET', '/status'),
	stop: () => call<{ ok: boolean }>('POST', '/stop', {}).catch(() => ({ ok: false }))
};
