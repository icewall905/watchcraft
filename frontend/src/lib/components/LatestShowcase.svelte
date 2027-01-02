<script lang="ts">
	// The Screen's opening act: the newest videos from every playlist. A strip of tiles drives the stage above it,
	// so with a remote Left/Right browses the news and OK plays; the stage itself holds nothing to focus.
	import { api } from '$lib/api';
	import { focusable } from '$lib/nav';
	import { preview } from '$lib/preview';
	import { warmVideo } from '$lib/prefetch';
	import { shown } from '$lib/shown';
	import { deviceMode } from '$lib/stores/deviceMode.svelte';
	import { fmtDuration, parseTs, timeAgo } from '$lib/util';
	import type { LatestItem } from '$lib/types';

	let { items }: { items: LatestItem[] } = $props();

	let activeId = $state<string | null>(null);
	const active = $derived(items.find((i) => i.video.id === activeId) ?? items[0]);
	const activeVideoId = $derived(active.video.id);
	const href = (it: LatestItem) => `/watch/${it.video.id}?c=${it.category_id}`;
	const isToday = (it: LatestItem) => new Date(parseTs(it.added_at) ?? 0).toDateString() === new Date().toDateString();
	const today = $derived(items.filter(isToday).length);

	let artEl = $state<HTMLElement | null>(null);
	let strip = $state<HTMLElement | null>(null);
	let tiles = $state<Record<string, HTMLElement | null>>({});

	// Backdrop: swap only once the new picture has loaded, and fade it in over the previous one. The short wait
	// keeps a held-down arrow from fetching a large picture for every tile it passes.
	let layers = $state<string[]>([]);
	$effect(() => {
		const id = activeVideoId;
		let live = true;
		const show = (url: string) => { if (live) layers = [...layers.filter((l) => l !== url), url].slice(-2); };
		const timer = setTimeout(() => {
			const img = new Image();
			const big = api.thumb(id, 'maxres');
			img.onload = () => show(big);
			img.onerror = () => show(api.thumb(id, 'hq'));
			img.src = big;
		}, 120);
		return () => { live = false; clearTimeout(timer); };
	});

	let lastFocus = 0;
	function onFocus(it: LatestItem) {
		activeId = it.video.id;
		warmVideo(it.video.id, { offline: !!it.video.offline });
		if (document.documentElement.dataset.modality !== 'keys') return;
		// Keep the whole stage in view: centring the tile, as rows do, would push the title off the top.
		const now = performance.now();
		const behavior = now - lastFocus < 300 || matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth';
		lastFocus = now;
		const el = tiles[it.video.id];
		if (el && strip) strip.scrollTo({ left: el.offsetLeft + el.offsetWidth / 2 - strip.clientWidth / 2, behavior });
		window.scrollTo({ top: 0, behavior });
	}
</script>

<section class="latest" style:--cat={active.color || 'var(--ai)'} aria-label="New on your playlists">
	<div class="backdrop" aria-hidden="true">
		<div class="art" bind:this={artEl}>
			{#each layers as url (url)}<img src={url} alt="" />{/each}
		</div>
	</div>
	<div class="stage">
		<p class="eyebrow">
			<span class="dot"></span>New on your playlists
			{#if today}<span class="count">{today} new today</span>{/if}
		</p>
		<h1><a href={href(active)} tabindex="-1">{active.video.title || 'Untitled video'}</a></h1>
		<p class="meta">
			<span class="list">{active.emoji} {active.category}</span>
			{#if active.video.channel_name}<span>{active.video.channel_name}</span>{/if}
			{#if active.video.duration_s}<span>{fmtDuration(active.video.duration_s)}</span>{/if}
			<span>Added {timeAgo(active.added_at)}</span>
		</p>
		<p class="why">{active.summary}</p>
	</div>
	<div class="strip" class:remote={deviceMode.remote} data-nav-row bind:this={strip}>
		{#each items as it, i (it.video.id)}
			<a
				class="pick"
				class:on={it.video.id === activeVideoId}
				style:--cat={it.color || 'var(--ai)'}
				href={href(it)}
				aria-label="{it.video.title || 'Untitled video'}, {it.category}"
				bind:this={tiles[it.video.id]}
				onpointerenter={(e) => { if (e.pointerType === 'mouse') { activeId = it.video.id; warmVideo(it.video.id, { offline: !!it.video.offline }); } }}
				use:shown={{ videoId: it.video.id, categoryId: it.category_id }}
				use:preview={{ id: it.video.id, offline: !!it.video.offline, listenOn: tiles[it.video.id], host: artEl }}
				use:focusable={{ group: 'latest', id: `latest-${it.video.id}`, autofocus: i === 0, scroll: 'none', onFocus: () => onFocus(it) }}
			>
				<span class="thumb">
					<img src={api.thumb(it.video.id)} alt="" decoding="async" onerror={(e) => ((e.currentTarget as HTMLImageElement).hidden = true)} />
					{#if isToday(it)}<span class="new">New</span>{/if}
					{#if it.video.duration_s}<span class="dur">{fmtDuration(it.video.duration_s)}</span>{/if}
				</span>
				<span class="name">{it.video.title || 'Untitled video'}</span>
				<span class="from">{it.emoji} {it.category}</span>
			</a>
		{/each}
	</div>
</section>

<style>
	.latest {
		position: relative;
		isolation: isolate;
		overflow: hidden;
		min-height: clamp(20rem, 68vh, 44rem);
		display: flex;
		flex-direction: column;
		justify-content: flex-end;
		gap: clamp(0.4rem, 1.6vh, 1.4rem);
		padding-top: clamp(1rem, 3vh, 3rem);
	}
	.backdrop {
		position: absolute;
		inset: 0;
		z-index: -1;
	}
	.backdrop::after {
		content: '';
		position: absolute;
		inset: 0;
		/* playlist colour, over a scrim that keeps the text readable on any picture */
		background:
			radial-gradient(60% 80% at 15% 90%, color-mix(in srgb, var(--cat) 26%, transparent), transparent 70%),
			linear-gradient(90deg, color-mix(in srgb, var(--bg-0) 82%, transparent), color-mix(in srgb, var(--bg-0) 55%, transparent) 45%, transparent 85%);
	}
	/* The mask sits on the wrapper, so the still and the hover preview share one look. */
	.art {
		position: absolute;
		inset: 0 0 0 auto;
		width: min(100%, 80rem);
		opacity: 0.8;
		mask-image: linear-gradient(90deg, transparent 0%, #000 50%), linear-gradient(0deg, transparent 8%, #000 60%);
		mask-composite: intersect;
		-webkit-mask-composite: source-in;
	}
	.art img {
		position: absolute;
		inset: 0;
		z-index: -1; /* below the preview video, whichever still is on top */
		width: 100%;
		height: 100%;
		object-fit: cover;
		animation: appear 0.5s var(--ease);
	}
	@keyframes appear {
		from { opacity: 0; }
	}
	.stage {
		display: grid;
		gap: 0.6rem;
		width: min(52rem, 100%);
		padding: 0 var(--gutter);
	}
	.eyebrow {
		display: flex;
		align-items: center;
		gap: 0.55rem;
		font-weight: 650;
		color: var(--muted);
	}
	.dot {
		width: 0.55rem;
		height: 0.55rem;
		border-radius: 50%;
		background: var(--cat);
		box-shadow: 0 0 12px var(--cat);
	}
	.count {
		padding: 0.1rem 0.6rem;
		border-radius: var(--r-pill);
		font-size: 0.8rem;
		color: var(--accent);
		border: 1px solid color-mix(in srgb, var(--accent) 50%, transparent);
	}
	/* Fixed two-line slots: the tiles must not move up and down while browsing. */
	h1 {
		display: grid;
		align-items: end;
		min-height: 2.3em;
		font-size: clamp(1.6rem, 1.9vw + 0.8rem, 3rem);
		line-height: 1.15;
	}
	h1 a {
		color: inherit;
		text-decoration: none;
		display: -webkit-box;
		-webkit-line-clamp: 2;
		line-clamp: 2;
		-webkit-box-orient: vertical;
		overflow: hidden;
		overflow-wrap: anywhere;
	}
	.meta {
		display: flex;
		gap: 0.3rem 1rem;
		overflow: hidden;
		white-space: nowrap;
		color: var(--muted);
	}
	.meta span {
		flex: none;
	}
	.list {
		font-weight: 650;
		color: var(--text);
	}
	.why {
		height: 2.8em;
		line-height: 1.4;
		display: -webkit-box;
		-webkit-line-clamp: 2;
		line-clamp: 2;
		-webkit-box-orient: vertical;
		overflow: hidden;
	}
	.strip {
		position: relative; /* offsetParent for the tiles */
		display: flex;
		gap: clamp(0.7rem, 1vw, 1.2rem);
		overflow-x: auto;
		margin-top: -1.4rem; /* room for the focus glow inside the scroll box */
		padding: 2.2rem var(--gutter) 1.2rem;
		scroll-padding: 0 var(--gutter);
		overscroll-behavior-x: contain;
		scrollbar-width: thin; /* a mouse needs something to drag */
		scrollbar-color: color-mix(in srgb, var(--muted) 45%, transparent) transparent;
	}
	.strip.remote {
		scrollbar-width: none;
	}
	@media (hover: none) {
		.strip { scrollbar-width: none; }
	}
	.pick {
		flex: none;
		width: clamp(9.5rem, 11vw + 2rem, 15rem);
		display: grid;
		align-content: start;
		gap: 0.2rem;
		border-radius: var(--r-md);
		color: inherit;
		text-decoration: none;
	}
	.thumb {
		position: relative;
		display: block;
		aspect-ratio: 16 / 9;
		margin-bottom: 0.25rem;
		border-radius: var(--r-md);
		overflow: hidden;
		background: linear-gradient(135deg, color-mix(in srgb, var(--cat) 30%, var(--bg-2)), var(--bg-1));
		box-shadow: 0 10px 26px -12px rgba(0, 0, 0, 0.8);
		transition: box-shadow 0.2s var(--ease);
	}
	.thumb img[hidden] {
		display: none; /* no picture: the playlist colour shows instead */
	}
	.thumb img {
		width: 100%;
		height: 100%;
		object-fit: cover;
	}
	.pick.on .thumb {
		box-shadow: 0 0 0 2px var(--cat), 0 10px 26px -12px rgba(0, 0, 0, 0.8);
	}
	:global(html[data-modality='keys']) .pick:focus {
		box-shadow: none;
	}
	:global(html[data-modality='keys']) .pick:focus .thumb {
		box-shadow: 0 0 0 3px var(--accent), 0 0 30px 5px var(--accent-glow);
	}
	.new,
	.dur {
		position: absolute;
		padding: 0.05rem 0.45rem;
		border-radius: 0.4rem;
		font-size: 0.74rem;
		font-weight: 700;
	}
	.new {
		top: 0.4rem;
		left: 0.4rem;
		color: #1a1206;
		background: #ffb547;
	}
	.dur {
		right: 0.4rem;
		bottom: 0.4rem;
		color: #fff;
		background: rgba(0, 0, 0, 0.78);
		font-variant-numeric: tabular-nums;
	}
	.name,
	.from {
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}
	.name {
		font-size: 0.9rem;
		font-weight: 650;
	}
	.from {
		font-size: 0.8rem;
		color: var(--muted);
	}
	@media (max-width: 760px) {
		.art {
			width: 100%;
			opacity: 0.55;
			mask-image: linear-gradient(0deg, transparent 15%, #000 75%);
			-webkit-mask-image: linear-gradient(0deg, transparent 15%, #000 75%);
			mask-composite: add;
		}
		.meta {
			flex-wrap: wrap;
		}
	}
</style>
