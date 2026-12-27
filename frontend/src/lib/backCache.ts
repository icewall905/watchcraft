// Last data each feed page showed, kept across navigations. Coming back (browser Back, the player's Back) renders it
// at once, so SvelteKit's own scroll restore lands on a full-height page instead of a short loading skeleton.

import { nav } from './nav';

const entries = new Map<string, unknown>();
let returning = false;

/** Called by the layout before every navigation. */
export function markNavigation(type: string) {
	returning = type === 'popstate';
}

/** Cached value for `key`; `reuse` is true on a Back/Forward visit, where the page shows it as it was instead of
 * reloading (a reload would reorder rows under the restored scroll position). Normal visits reload. */
export function fromBackCache<T>(key: string): { value: T; reuse: boolean } | null {
	// One reuse per Back visit: later reloads on the same page (agent events, tab switches) fetch fresh data.
	const reuse = returning;
	returning = false;
	return entries.has(key) ? { value: entries.get(key) as T, reuse } : null;
}

/** Store what the page shows. */
export function toBackCache(key: string, value: unknown) {
	entries.set(key, value);
}

// Videos that left the feeds while a cached list was not on screen (watched to the end, disliked). A Back visit reuses
// the cached list without asking the server, so the page has to drop them itself.
const gone = new Set<string>();
const goneKey = (profileId: number | null | undefined, videoId: string) => `${profileId ?? ''}|${videoId}`;

/** Same rule as the server's `_finish_line` (backend/bt/api/core.py). */
export const isWatched = (position: number, duration: number) =>
	duration > 0 && position >= Math.min(duration * 0.92, Math.max(duration * 0.8, duration - 30));
export const noteGone = (profileId: number | null | undefined, videoId: string) => void gone.add(goneKey(profileId, videoId));
/** Replayed from the start: the server lists it again. */
export const noteBack = (profileId: number | null | undefined, videoId: string) => void gone.delete(goneKey(profileId, videoId));

/** The list without the videos that left. `navId` is the card's focus id: focus remembered on a removed card moves to
 * the card that takes its place, so a remote user stays where they were. */
export function withoutGone<T>(list: T[], profileId: number | null | undefined, videoId: (item: T) => string | undefined, navId: (item: T) => string): T[] {
	const left = (item: T) => { const id = videoId(item); return !!id && gone.has(goneKey(profileId, id)); };
	const kept = list.filter((item) => !left(item));
	if (kept.length === list.length) return list;
	let before = 0;
	for (const item of list) {
		if (!left(item)) before++;
		else if (kept.length) nav.forwardFocus(navId(item), navId(kept[Math.min(before, kept.length - 1)]));
	}
	return kept;
}
