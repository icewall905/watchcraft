<script lang="ts">
	import { onMount } from 'svelte';
	import { goto } from '$app/navigation';
	import { api } from '$lib/api';
	import { agent } from '$lib/stores/agent.svelte';
	import { session } from '$lib/stores/session.svelte';
	import { dialogs } from '$lib/stores/dialogs.svelte';
	import { focusable } from '$lib/nav';
	import { isVideo } from '$lib/util';
	import { toast } from '$lib/stores/toast.svelte';
	import { warmVideo } from '$lib/prefetch';
	import { fromBackCache, toBackCache, withoutGone } from '$lib/backCache';
	import type { HomeRow, LatestItem, Video } from '$lib/types';
	import LatestShowcase from '$lib/components/LatestShowcase.svelte';
	import Row from '$lib/components/Row.svelte';
	import VideoCard from '$lib/components/VideoCard.svelte';
	import OfflineButton from '$lib/components/OfflineButton.svelte';
	import TodayCard from '$lib/hub/TodayCard.svelte';
	import ScoutReportPreview from '$lib/hub/ScoutReportPreview.svelte';
	import ScoutsShelf from '$lib/hub/ScoutsShelf.svelte';
	import LookingPlaceholder from '$lib/components/LookingPlaceholder.svelte';
	import AgentGlyph from '$lib/components/AgentGlyph.svelte';

	// Back from a video shows the rows the user left (see backCache), so the scroll position restores in place.
	const cacheKey = `home|${session.profile?.id ?? ''}`;
	const back = fromBackCache<{ rows: HomeRow[]; latest: LatestItem[] }>(cacheKey);
	const pid = session.profile?.id;
	/** What was watched since then is gone, as after a reload. Hand-picked lists keep it. */
	function stillListed(row: HomeRow): HomeRow {
		if (row.kind === 'category' && session.categoryById(row.category_id)?.kind === 'manual') return row;
		const prefix = row.kind === 'continue' ? 'cw-' : row.kind === 'category' ? `v-row-${row.category_id}-` : 'v-row-subs-';
		return { ...row, items: withoutGone(row.items, pid, (it) => it.video?.id, (it) => prefix + it.video?.id) };
	}
	let rows = $state<HomeRow[] | null>(back?.value.rows.map(stillListed) ?? null);
	let latest = $state<LatestItem[]>(withoutGone(back?.value.latest ?? [], pid, (it) => it.video.id, (it) => `latest-${it.video.id}`));
	let failed = $state(false);
	let feedVersion = 0;
	let loadSequence = 0;

	async function load() {
		const version = feedVersion;
		const sequence = ++loadSequence;
		try {
			// The rows matter more than the showcase: they still show when only the showcase fails.
			const [result, picks] = await Promise.all([api.home(24), api.latest().catch(() => null)]);
			if (version !== feedVersion || sequence !== loadSequence) return;
			rows = result;
			latest = picks ?? latest;
			failed = false;
			toBackCache(cacheKey, { rows: result, latest });
			warmLikely();
		} catch {
			if (version !== feedVersion || sequence !== loadSequence) return;
			failed = true;
			rows = rows ?? [];
		}
	}

	const WARM_GAP_MS = 3500;
	let warmTimers: ReturnType<typeof setTimeout>[] = [];

	/** Warm the likely first plays — the newest pick and each row's first card — spaced out in the
	 * background. A click then lands on ready streams instead of a 3s extraction plus format checks.
	 * Already-warm videos are no-ops; offline copies are skipped (they play instantly anyway). */
	function warmLikely() {
		for (const t of warmTimers) clearTimeout(t);
		warmTimers = [];
		if (!rows) return;
		const seen = new Set<string>();
		const targets: { id: string; offline?: boolean }[] = [];
		if (latest[0]) targets.push({ id: latest[0].video.id, offline: latest[0].video.offline });
		for (const r of catRows) {
			const it = r.items.find((x) => x.video && isVideo(x.video));
			if (it && isVideo(it.video)) targets.push({ id: it.video.id, offline: it.video.offline });
		}
		for (const t of targets.slice(0, 10)) {
			if (seen.has(t.id)) continue;
			seen.add(t.id);
			warmTimers.push(setTimeout(() => warmVideo(t.id, { offline: t.offline, manifest: true, force: true }), (seen.size - 1) * WARM_GAP_MS));
		}
	}

	function dropFromRows(pred: (v: Video) => boolean) {
		feedVersion++;
		rows = (rows ?? []).map((r) =>
			({ ...r, items: r.items.filter((it) => !it.video || !pred(it.video)) }));
		latest = latest.filter((it) => !pred(it.video));
		toBackCache(cacheKey, { rows, latest });
	}

	async function markSeen(v: Video) {
		try {
			await api.markSeen(v.id);
			dropFromRows((x) => x.id === v.id);
			toast.success("Marked as seen. The AI won't suggest it again.");
		} catch {
			toast.error('Could not mark it as seen.');
		}
	}

	async function dislikeChannel(v: Video) {
		if (!v.channel_id) return;
		try {
			await api.blockChannel(v.channel_id, v.channel_name);
			dropFromRows((x) => x.channel_id === v.channel_id);
			toast.success(`No more from ${v.channel_name ?? 'this channel'}. The AI will skip that channel.`);
		} catch {
			toast.error(`Could not block ${v.channel_name ?? 'this channel'}.`);
		}
	}

	function rateVideo(v: Video, categoryId?: number) {
		dialogs.openFeedback({
			videoId: v.id, categoryId: categoryId ?? null, title: v.title,
			onDone: (rating) => { if (rating < 0) dropFromRows((x) => x.id === v.id); }
		});
	}

	onMount(() => {
		if (!back?.reuse) load();
		let t: ReturnType<typeof setTimeout> | null = null;
		const off = agent.onEvent((e) => {
			if (e.kind !== 'accept') return;
			if (t) clearTimeout(t);
			t = setTimeout(load, 1500);
		});
		return () => {
			off();
			if (t) clearTimeout(t);
			for (const w of warmTimers) clearTimeout(w);
		};
	});

	const catRows = $derived((rows ?? []).filter((r) => r.kind === 'category'));
	const noCategories = $derived(rows !== null && !failed && catRows.length === 0 && session.categories.filter((c) => c.enabled && c.kind !== 'shorts').length === 0);
	const hasPicks = $derived(catRows.some((r) => r.items.length > 0));
	const greeting = $derived.by(() => {
		const h = new Date().getHours();
		const part = h < 5 ? 'Late night' : h < 12 ? 'Good morning' : h < 18 ? 'Good afternoon' : 'Good evening';
		return session.profile ? `${part}, ${session.profile.name}` : part;
	});
</script>


{#if rows === null}
	<div class="hero skeleton-hero">
		<div class="skeleton" style="height:2.5rem;width:40%"></div>
		<div class="skeleton" style="height:1.2rem;width:60%"></div>
		<div class="skeleton" style="height:3rem;width:12rem;border-radius:999px"></div>
	</div>
	{#each [0, 1] as _}
		<div class="sk-row">
			{#each [0, 1, 2, 3, 4] as __}<div class="skeleton sk-card"></div>{/each}
		</div>
	{/each}
{:else}
	{#if latest.length}
		<LatestShowcase items={latest} />
	{:else}
		<section class="hero welcome">
			<div class="hero-body">
				<p class="eyebrow"><span class="dot"></span>{greeting}</p>
				{#if noCategories}
					<h1>Tell the AI what you like to watch</h1>
					<p class="muted lead">Create a playlist like "Science for kids" or "Woodworking". The curator searches YouTube slowly in the background, reads transcripts and comments, and only keeps videos that fit.</p>
					<div class="hstack">
						{#if session.allows('playlists_edit')}<a class="btn primary big" href="/settings?tab=categories&new=1" use:focusable={{ group: 'hero', autofocus: true }}>Create a playlist</a>{/if}
						{#if session.allows('yt_search')}<a class="btn big" href="/search" use:focusable={{ group: 'hero' }}>Search instead</a>{/if}
					</div>
				{:else if hasPicks}
					<h1>You're all caught up</h1>
					<p class="muted lead">Nothing new on your playlists right now. New videos show up here as soon as they are added.</p>
					<div class="hstack">
						{#if session.allows('yt_search')}<a class="btn primary big" href="/search" use:focusable={{ group: 'hero', autofocus: true }}>Search</a>{/if}
					</div>
				{:else}
					<h1>Your curator is on it</h1>
					<p class="muted lead">No picks yet. The AI checks each video before it shows up here, so the first ones take a few minutes.</p>
					<div class="hstack">
						<a class="btn primary big" href="/agent" use:focusable={{ group: 'hero', autofocus: true }}>Watch the AI work</a>
						<a class="btn big" href="/search" use:focusable={{ group: 'hero' }}>Search</a>
					</div>
				{/if}
			</div>
			<ol class="how" aria-label="How the curator works">
				<li><span class="g"><AgentGlyph state="searching" size="1.6rem" /></span><div><strong>Searches slowly</strong><span>A few YouTube requests at a time, so the server never gets blocked.</span></div></li>
				<li><span class="g"><AgentGlyph state="transcript" size="1.6rem" /></span><div><strong>Reads before it picks</strong><span>Transcript, top comments and the thumbnail of every candidate.</span></div></li>
				<li><span class="g"><AgentGlyph state="judging" size="1.6rem" /></span><div><strong>Keeps only what fits</strong><span>Scores each video against your brief and explains why.</span></div></li>
			</ol>
		</section>
	{/if}

	{#if session.allows('playlists_edit') && !noCategories}
		<div class="page screen-tools"><a class="btn" href="/settings?tab=categories&new=1" use:focusable={{ group: 'screen-tools', id: 'new-playlist' }}>＋ New playlist</a></div>
	{/if}

	{#if session.profile?.prefs?.scouts_home_position !== 'bottom'}<TodayCard /><ScoutReportPreview /><ScoutsShelf />{/if}

	{#if failed}
		<p class="page muted">Could not load your rows. Check that the server is running, then press OK to retry.</p>
		<div class="page"><button class="btn" use:focusable={{ onSelect: load }}>Retry</button></div>
	{/if}

	{#each rows as row, ri (row.kind + (row.category_id ?? '') + ri)}
		{#if row.kind === 'continue'}
			<Row title={row.title} emoji={row.emoji} color="var(--accent)">
				{#each row.items as it, i}
					{#if it.video}
						{@const v = it.video}
						<VideoCard
							video={v}
							group="row-continue"
							id="cw-{v.id}"
							href="/watch/{v.id}{it.category_id ? `?c=${it.category_id}` : ''}"
							progress={v.duration_s ? (it.position_s ?? 0) / v.duration_s : 0}
							actionsGroup="cw-acts-{v.id}"
						>
							{#snippet actions()}
								<OfflineButton videoId={v.id} offline={!!v.offline} status={v.download_status ?? null} group="cw-acts-{v.id}" />
								<button class="btn why" use:focusable={{ group: `cw-acts-${v.id}`, onSelect: () => markSeen(v) }}>
									Seen it
								</button>
								<button class="btn why" aria-label="Rate video" use:focusable={{ group: `cw-acts-${v.id}`, onSelect: () => rateVideo(v, it.category_id ?? undefined) }}>
									👍 👎
								</button>
								{#if v.channel_id}
									<button class="btn why" use:focusable={{ group: `cw-acts-${v.id}`, onSelect: () => dislikeChannel(v) }}>
										Don't like channel
									</button>
								{/if}
							{/snippet}
						</VideoCard>
					{/if}
				{/each}
			</Row>
		{:else if row.kind === 'category'}
			<Row title={row.title} emoji={row.emoji} color={row.color} href="/category/{row.category_id}" badge={row.items.length ? `AI found ${row.items.length}` : undefined}>
				{#if row.items.length === 0}
					<LookingPlaceholder categoryId={row.category_id} color={row.color} />
					<a class="more" href="/category/{row.category_id}" style:--cat={row.color} use:focusable={{ group: `row-${row.category_id}`, id: `more-${row.category_id}` }}>
						<span class="e">{row.emoji}</span><span>Open playlist</span>
					</a>
				{:else}
					{#each row.items as it}
						{#if it.video && isVideo(it.video)}
							{@const v = it.video}
							<VideoCard
								video={v}
								group="row-{row.category_id}"
								href="/watch/{v.id}?c={row.category_id}"
								score={it.score}
								summary={it.summary}
								color={row.color}
								pickOf={row.category_id}
								actionsGroup="row-acts-{v.id}"
							>
								{#snippet actions()}
									<OfflineButton videoId={v.id} offline={!!v.offline} status={v.download_status ?? null} group="row-acts-{v.id}" />
									<button class="btn why" use:focusable={{ group: `row-acts-${v.id}`, onSelect: () => markSeen(v) }}>
										Seen it
									</button>
									<button class="btn why" aria-label="Rate video" use:focusable={{ group: `row-acts-${v.id}`, onSelect: () => rateVideo(v, it.category_id ?? undefined) }}>
										👍 👎
									</button>
									{#if v.channel_id}
										<button class="btn why" use:focusable={{ group: `row-acts-${v.id}`, onSelect: () => dislikeChannel(v) }}>
											Don't like channel
										</button>
									{/if}
								{/snippet}
							</VideoCard>
						{/if}
					{/each}
					<a class="more" href="/category/{row.category_id}" style:--cat={row.color} use:focusable={{ group: `row-${row.category_id}`, id: `more-${row.category_id}` }}>
						<span class="e">{row.emoji}</span><span>See all, plus why each was picked</span>
					</a>
				{/if}
			</Row>
		{:else}
			<Row title={row.title} emoji={row.emoji} color="var(--info)">
				{#each row.items as it}
					{#if it.video}<VideoCard video={it.video} group="row-subs" />{/if}
				{/each}
				{#if row.items.length === 0}<p class="muted">No new uploads from your channels yet.</p>{/if}
			</Row>
		{/if}
	{/each}
	{#if session.profile?.prefs?.scouts_home_position === 'bottom'}<TodayCard /><ScoutReportPreview /><ScoutsShelf />{/if}
	<div class="end"></div>
{/if}

<style>
	.hero {
		position: relative;
		min-height: clamp(20rem, 46vh, 34rem);
		display: flex;
		align-items: flex-end;
		padding: clamp(1.5rem, 3vw, 3.5rem) var(--gutter) clamp(1rem, 2vw, 2rem);
		overflow: hidden;
		isolation: isolate;
	}
	.hero-body {
		display: grid;
		gap: 1rem;
		max-width: min(46rem, 100%);
	}
	.eyebrow {
		display: flex;
		align-items: center;
		gap: 0.55rem;
		font-weight: 650;
		color: var(--muted);
	}
	.eyebrow .dot {
		width: 0.55rem;
		height: 0.55rem;
		border-radius: 50%;
		background: var(--cat, var(--accent));
		box-shadow: 0 0 12px var(--cat, var(--accent));
	}
	.hero h1 {
		text-shadow: 0 4px 30px rgba(0, 0, 0, 0.6);
		display: -webkit-box;
		-webkit-line-clamp: 3;
		line-clamp: 3;
		-webkit-box-orient: vertical;
		overflow: hidden;
	}
	.lead {
		font-size: 1.1rem;
		max-width: 40rem;
	}
	.welcome {
		gap: clamp(2rem, 5vw, 6rem);
		align-items: center;
		justify-content: space-between;
		flex-wrap: wrap;
		min-height: clamp(24rem, 62vh, 44rem);
	}
	/* A projector beam falling from the top-right corner. */
	.welcome::before {
		content: '';
		position: absolute;
		z-index: -1;
		right: -5%;
		top: -40%;
		width: 75%;
		height: 180%;
		background: conic-gradient(from 205deg at 100% 0%, transparent 0deg, rgba(255, 181, 71, 0.12) 14deg, rgba(157, 134, 255, 0.1) 30deg, transparent 48deg);
		filter: blur(24px);
		pointer-events: none;
	}
	.how {
		list-style: none;
		margin: 0;
		padding: 0;
		display: grid;
		gap: 1rem;
		width: min(100%, 30rem);
	}
	.how li {
		display: flex;
		gap: 1rem;
		align-items: flex-start;
		padding: 1rem 1.2rem;
		border-radius: var(--r-lg);
		background: rgba(28, 24, 62, 0.55);
		border: 1px solid var(--line);
		backdrop-filter: var(--blur);
	}
	.how .g {
		display: grid;
		place-items: center;
		width: 2.8rem;
		height: 2.8rem;
		flex: none;
		border-radius: 50%;
		color: var(--accent);
		background: rgba(255, 181, 71, 0.12);
	}
	.how div {
		display: grid;
		gap: 0.2rem;
	}
	.how span {
		color: var(--muted);
		font-size: 0.9rem;
	}
	.more {
		--focus-scale: 1.06;
		flex: none;
		width: calc(var(--card-w) * 0.62);
		aspect-ratio: 16 / 9;
		align-self: start;
		display: grid;
		place-content: center;
		justify-items: center;
		gap: 0.4rem;
		text-align: center;
		padding: 0.8rem;
		border-radius: var(--r-md);
		border: 1px solid color-mix(in srgb, var(--cat) 45%, transparent);
		background: color-mix(in srgb, var(--cat) 12%, rgba(255, 255, 255, 0.02));
		font-weight: 650;
		font-size: 0.9rem;
	}
	.more .e {
		font-size: 1.6rem;
	}
	.more:hover {
		background: color-mix(in srgb, var(--cat) 22%, transparent);
	}
	.skeleton-hero {
		display: grid;
		gap: 1rem;
		align-content: end;
	}
	.sk-row {
		display: flex;
		gap: 1.2rem;
		padding: 2rem var(--gutter) 0;
		overflow: hidden;
	}
	.sk-card {
		flex: none;
		width: var(--card-w);
		aspect-ratio: 16/9;
	}
	.end {
		height: 3rem;
	}
	/* Light themes (Paper): the hero text sits on the page colour, not a dark room. Dark themes are unchanged. */
	:global(html[data-scheme='light']) .hero h1 {
		text-shadow: 0 2px 24px color-mix(in srgb, var(--bg-0) 85%, transparent);
	}
	:global(html[data-scheme='light']) .how li {
		background: var(--surface);
	}
	.screen-tools { display: flex; justify-content: flex-end; margin-top: .75rem; }
</style>
