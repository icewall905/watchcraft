// Jellyfin API client (/api/jellyfin). Backend: backend/bt/jellyfin/api.py.
// Image and media URLs come back signed and proxied: the Jellyfin token never reaches the browser.
import { request } from '$lib/api';
import { fmtMinutes, type DkRating } from '$lib/locale.svelte';

export type Track = { index: number; label: string; lang: string | null; default: boolean; forced?: boolean; external?: boolean; text?: boolean; url?: string; burned?: boolean };
export type Item = {
	id: string; name: string; type: string; collection_type: string | null; year: number | null; overview: string;
	runtime_s: number; official_rating: string | null; dk_rating?: DkRating; community_rating: number | null; genres: string[];
	series_id: string | null; series_name: string | null; season_id: string | null; season: number | null; episode: number | null;
	premiere: string | null; is_folder: boolean; child_count: number | null; unplayed: number | null; played: boolean; favorite: boolean;
	position_s: number; progress: number; image: string | null; thumb: string | null; backdrop: string | null; playable: boolean;
	people?: { id?: string; name: string; role: string; type: string; image: string | null }[];
	tmdb_id?: number | null;
	audio?: Track[]; subtitles?: Track[];
	rating_from_series?: boolean; studios?: string[]; countries?: string[];
	tagline?: string; original_title?: string | null; critic_rating?: number | null; external_ratings?: ExternalRatings | null;
	/** Danish profiles: the library's own title when the page shows TMDB's Danish one. */
	library_name?: string; localized?: 'da' | null;
	video?: { width: number | null; height: number | null; codec: string | null; range: string | null };
	trailer?: { item_id: string } | { url: string; video_id: string } | null;
	seasons?: Item[]; episodes?: Item[]; next_up?: Item | null;
}
/** A film's YouTube trailer is downloaded to the server when its page opens (backend/bt/jellyfin/trailer.py). */
export type TrailerState = {
	status: 'ready' | 'queued' | 'downloading' | 'error' | 'none'; progress: number; error: string;
	/** Signed media URL of the downloaded copy, for the player's <video>. */
	url: string;
};
export type Status = { configured: boolean; allowed: boolean; linked: boolean; user_name: string; is_admin: boolean; server_name: string; version: string };
export type Home = { resume: Item[]; next_up: Item[]; views: Item[]; latest: { view: Item; items: Item[] }[] };
export type Caps = { hevc: boolean; av1: boolean; vp9: boolean; ac3: boolean; surround: boolean; hdr: boolean; max_height: number };
export type PlayIn = {
	caps: Caps & { native?: boolean }; max_bitrate?: number; start_s?: number; audio_index?: number | null; subtitle_index?: number | null; force_transcode?: boolean;
	/** For an external player on this device (mpv): expiring cookie-free media links. */
	external?: boolean;
};
export type Play = {
	session: string; method: 'DirectPlay' | 'DirectStream' | 'Transcode'; kind: 'file' | 'hls'; url: string; start_s: number; duration_s: number;
	audio: Track[]; subtitles: Track[]; audio_index: number | null; subtitle_index: number | null; transcode_reasons: string[]; item: Item; next: Item | null;
	video?: { width: number | null; height: number | null; codec: string | null; framerate: number | null } | null;
	stray_video?: boolean;
};
export type Playing = {
	method: string | null;
	transcode: null | { video_codec: string; audio_codec: string; container: string; video_direct: boolean; audio_direct: boolean; hardware: string | null;
		bitrate: number | null; framerate: number | null; width: number | null; height: number | null; progress: number | null; reasons: string[] };
};
export type Encoding = { known: boolean; reason?: string; hardware?: string | null; decoding_codecs?: string[]; hevc_encoding?: boolean; av1_encoding?: boolean; tonemapping?: boolean; low_power?: boolean };

const J = '/jellyfin';
// Set while this screen plays a title another profile sent to it: requests then act as the sender,
// even when this screen is signed in to another account (backend/bt/jellyfin/cast.py).
let castGrant: string | null = null;
export const setCastGrant = (g: string | null) => { castGrant = g; };
const hdrs = () => (castGrant ? { 'X-Cast-Grant': castGrant } : undefined);
const get = <T>(p: string, toast = true) => request<T>(J + p, { toast, headers: hdrs() });
const send = <T>(method: string, p: string, body?: unknown, toast = true) => request<T>(J + p, { method, body: body ?? {}, toast, headers: hdrs() });
const qs = (o: Record<string, string | number | boolean | undefined | null>) =>
	new URLSearchParams(Object.entries(o).filter(([, v]) => v !== undefined && v !== null && v !== '' && v !== false).map(([k, v]) => [k, String(v)])).toString();

export const jellyfin = {
	status: () => get<Status>('/status', false),
	config: () => get<{ url: string; allow_children: boolean }>('/config'),
	saveConfig: (url: string, allow_children: boolean) => send<{ url: string; server_name?: string; version?: string }>('PUT', '/config', { url, allow_children }, false),
	encoding: () => get<Encoding>('/encoding', false),
	link: (username: string, password: string) => send<Status>('POST', '/link', { username, password }, false),
	unlink: () => send<Status>('DELETE', '/link'),
	home: () => get<Home>('/home'),
	views: () => get<Item[]>('/views'),
	items: (o: { parent_id?: string; types?: string; sort?: string; descending?: boolean; start?: number; limit?: number; q?: string; unplayed?: boolean; favorite?: boolean; genre?: string; max_age?: number | null }) =>
		get<{ items: Item[]; total: number }>(`/items?${qs(o)}`),
	filters: (parent_id: string, types?: string) => get<{ genres: string[]; ages: number[] }>(`/filters?${qs({ parent_id, types })}`, false),
	search: (q: string, toast = true) => get<{ items: Item[] }>(`/search?${qs({ q })}`, toast),
	item: (id: string) => get<Item>(`/items/${id}`),
	episodes: (seriesId: string, seasonId?: string) => get<{ items: Item[] }>(`/shows/${seriesId}/episodes?${qs({ season_id: seasonId })}`),
	played: (id: string, on: boolean) => send<{ ok: boolean }>('POST', `/items/${id}/played`, { on }),
	favorite: (id: string, on: boolean) => send<{ ok: boolean }>('POST', `/items/${id}/favorite`, { on }),
	// A trailer's downloaded copy: the file URL is what the in-app <video> plays (no browser tab, no ads).
	trailerState: (videoId: string) => get<TrailerState>(`/trailer/${videoId}`, false),
	trailerRetry: (videoId: string) => send<TrailerState>('POST', `/trailer/${videoId}`, {}, false),
	play: (id: string, body: PlayIn) => send<Play>('POST', `/items/${id}/play`, body, false),
	progress: (session: string, position_s: number, paused: boolean, event: 'progress' | 'stopped' = 'progress', keepalive = false) =>
		request<{ ok: boolean }>(J + '/progress', { method: 'POST', body: { session, position_s, paused, event }, toast: false, keepalive, headers: hdrs() }),
	playing: (session: string) => get<Playing>(`/playing?${qs({ session })}`, false),
	similar: (id: string) => get<{ items: Item[] }>(`/items/${id}/similar`, false),
	person: (id: string) => get<JfPerson>(`/people/${id}`)
};

export type JfPerson = { id: string; name: string; overview: string; birth: string | null; death: string | null; birthplace: string | null; tmdb_id: number | null; image: string | null; items: Item[] };

// ---------------------------------------------------------------- Jellyseerr (backend/bt/jellyfin/seerr.py)

/** Rotten Tomatoes and IMDb scores Jellyseerr looks up by TMDB id (seerr.external_ratings). */
export type ExternalRatings = {
	rt_critics: number | null; rt_critics_label: string | null; rt_audience: number | null; rt_audience_label: string | null;
	rt_url: string | null; imdb: number | null; imdb_url: string | null;
};

/** Short scores for a title page's hero line, after TMDB's and Jellyfin's own. */
export function ratingBadges(r: ExternalRatings | null | undefined): string[] {
	if (!r) return [];
	return [
		r.rt_critics != null ? `RT ${r.rt_critics}%` : '',
		r.rt_audience != null ? `Audience ${r.rt_audience}%` : '',
		r.imdb != null ? `IMDb ${r.imdb.toFixed(1)}` : ''
	].filter(Boolean);
}

/** The same scores, spelled out for the Details list. */
export function ratingFacts(r: ExternalRatings | null | undefined): { label: string; value: string | null }[] {
	if (!r) return [];
	const pct = (n: number | null, label: string | null) => (n != null ? [`${n}%`, label].filter(Boolean).join(' · ') : null);
	return [
		{ label: 'Rotten Tomatoes critics', value: pct(r.rt_critics, r.rt_critics_label) },
		{ label: 'Rotten Tomatoes audience', value: pct(r.rt_audience, r.rt_audience_label) },
		{ label: 'IMDb rating', value: r.imdb != null ? `${r.imdb.toFixed(1)} / 10` : null }
	];
}

export type WantStatus = 'available' | 'partial' | 'requested' | 'processing' | 'none';
export type Title = {
	tmdb_id: number; media_type: 'movie' | 'tv'; title: string; year: number | null; date: string | null; overview: string;
	rating: number | null; poster: string | null; backdrop: string | null; status: WantStatus; jellyfin_id: string | null;
};
export type TitleDetail = Title & {
	tagline: string; genres: string[]; runtime_min: number | null; official_rating: string | null; dk_rating?: DkRating; studios: string[]; status_text: string;
	cast: { id: number; name: string; role: string; image: string | null }[]; crew: { role: string; names: string }[];
	seasons: { number: number; name: string; episodes: number; date: string | null; status: WantStatus }[];
	trailer_key: string | null; original_title: string | null; imdb_id: string | null; external_ratings: ExternalRatings | null;
};
export type PersonCard = { id: number; name: string; image: string | null; department: string; known_for: string[] };
export type SeerrPerson = {
	id: number; name: string; biography: string; birth: string | null; death: string | null; birthplace: string | null;
	department: string; image: string | null; cast: Title[]; crew: Title[];
};
export type DiscoverRow = { id: string; title: string; items: Title[]; page: number; pages: number };

const S = '/jellyfin/seerr';
export const seerr = {
	status: () => request<{ configured: boolean; allowed: boolean }>(S + '/status', { toast: false }),
	config: () => request<{ url: string; has_key: boolean }>(S + '/config'),
	saveConfig: (url: string, api_key: string) => request<{ url: string; has_key: boolean; version?: string }>(S + '/config', { method: 'PUT', body: { url, api_key }, toast: false }),
	rows: () => request<{ id: string; title: string }[]>(S + '/discover', { toast: false }),
	row: (id: string, page = 1) => request<DiscoverRow>(`${S}/discover/${id}?${qs({ page })}`, { toast: false }),
	search: (q: string) => request<{ titles: Title[]; people: PersonCard[] }>(`${S}/search?${qs({ q })}`, { toast: false }),
	title: (type: string, id: number | string) => request<TitleDetail>(`${S}/title/${type}/${id}`),
	similar: (type: string, id: number | string) => request<{ items: Title[] }>(`${S}/title/${type}/${id}/similar`, { toast: false }),
	person: (id: number | string) => request<SeerrPerson>(`${S}/person/${id}`),
	personByName: (name: string) => request<{ id: number }>(`${S}/person-by-name?${qs({ name })}`, { toast: false }),
	want: (media_type: 'movie' | 'tv', tmdb_id: number, seasons?: number[]) =>
		request<{ ok: boolean; status: WantStatus }>(S + '/request', { method: 'POST', body: { media_type, tmdb_id, seasons } })
};

export const titleHref = (t: Title) => (t.jellyfin_id ? `/jellyfin/item/${t.jellyfin_id}` : `/jellyfin/title/${t.media_type}/${t.tmdb_id}`);
export const WANT_LABEL: Record<WantStatus, string> = {
	available: 'In your library', partial: 'Partly in your library', requested: 'Wanted', processing: 'Downloading', none: ''
};

/**
 * Remembers recent Marquee responses for a few minutes, so going back to a page shows it at once
 * (then refreshes it quietly) instead of flashing "Loading…".
 */
const memo = new Map<string, { at: number; value: unknown }>();
export function peek<T>(key: string): T | undefined {
	const hit = memo.get(key);
	return hit && Date.now() - hit.at < 10 * 60_000 ? (hit.value as T) : undefined;
}
export async function remember<T>(key: string, load: () => Promise<T>): Promise<T> {
	const value = await load();
	if (memo.size > 200) memo.delete(memo.keys().next().value!);
	memo.set(key, { at: Date.now(), value });
	return value;
}
export const forget = (prefix: string) => { for (const k of [...memo.keys()]) if (k.startsWith(prefix)) memo.delete(k); };

export const img = (url: string | null, w: number) => (url ? `${url}?w=${w}` : null);

export function fmtRuntime(s: number): string {
	return s ? fmtMinutes(Math.round(s / 60)) : '';
}

export function fmtTime(s: number): string {
	s = Math.max(0, Math.floor(s));
	const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), sec = s % 60;
	return h ? `${h}:${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}` : `${m}:${String(sec).padStart(2, '0')}`;
}

export function subtitleLine(it: Item): string {
	if (it.type === 'Episode') return `${it.series_name ?? ''}${it.season != null ? ` · S${it.season}` : ''}${it.episode != null ? `E${it.episode}` : ''}`;
	return [it.year, it.type === 'Series' && it.child_count ? `${it.child_count} seasons` : fmtRuntime(it.runtime_s)].filter(Boolean).join(' · ');
}

export function href(it: Item): string {
	if (it.type === 'CollectionFolder' || it.collection_type) return `/jellyfin/library/${it.id}`;
	if (it.type === 'Episode' || it.type === 'Movie' || it.type === 'Video' || it.type === 'MusicVideo') return `/jellyfin/item/${it.id}`;
	return `/jellyfin/item/${it.id}`;
}

/** What this browser can decode, so Jellyfin direct-plays where possible and transcodes the rest. */
export function deviceCaps(): Caps {
	const v = document.createElement('video');
	const can = (t: string) => {
		try {
			if (typeof MediaSource !== 'undefined' && MediaSource.isTypeSupported(t)) return true;
		} catch { /* old engines */ }
		return v.canPlayType(t) === 'probably';
	};
	return {
		hevc: can('video/mp4; codecs="hvc1.1.6.L120.90"') || can('video/mp4; codecs="hev1.1.6.L120.90"'),
		av1: can('video/mp4; codecs="av01.0.08M.08"'),
		vp9: can('video/webm; codecs="vp9"'),
		ac3: can('audio/mp4; codecs="ac-3"') || can('audio/mp4; codecs="ec-3"'),
		surround: false,
		// HDR sources stay HDR only on HDR screens; elsewhere Jellyfin tonemaps them to SDR while transcoding.
		hdr: typeof matchMedia === 'function' && matchMedia('(dynamic-range: high)').matches,
		max_height: Math.round(Math.max(screen.height, screen.width * 9 / 16) * (window.devicePixelRatio || 1)) >= 1440 ? 2160 : 1080
	};
}

export const QUALITIES: { label: string; bitrate: number; force: boolean }[] = [
	{ label: 'Auto', bitrate: 120_000_000, force: false },
	{ label: '20 Mbps', bitrate: 20_000_000, force: true },
	{ label: '8 Mbps', bitrate: 8_000_000, force: true },
	{ label: '4 Mbps', bitrate: 4_000_000, force: true },
	{ label: '1.5 Mbps', bitrate: 1_500_000, force: true }
];

/** Where a search hit opens: playable titles start playing (resuming), everything else shows its page. */
export const openHref = (it: Item) => (it.playable ? `/jellyfin/play/${it.id}` : `/jellyfin/item/${it.id}`);
