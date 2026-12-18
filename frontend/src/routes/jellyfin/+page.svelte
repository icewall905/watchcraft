<script lang="ts">
	import { onMount } from 'svelte';
	import { goto } from '$app/navigation';
	import { page } from '$app/state';
	import { focusable } from '$lib/nav';
	import Row from '$lib/components/Row.svelte';
	import VoiceSearch from '$lib/components/VoiceSearch.svelte';
	import { session } from '$lib/stores/session.svelte';
	import Card from '$lib/jellyfin/Card.svelte';
	import LinkForm from '$lib/jellyfin/LinkForm.svelte';
	import TitleCard from '$lib/jellyfin/TitleCard.svelte';
	import DiscoverRows from '$lib/jellyfin/DiscoverRows.svelte';
	import { fadein } from '$lib/jellyfin/fadein';
	import { jellyfin, peek, remember, seerr, type Home, type Item, type PersonCard, type Status, type Title } from '$lib/jellyfin/api';

	// Shown at once from the last visit, then refreshed quietly.
	let status = $state<Status | null>(peek<Status>(`jf:status:${session.version}`) ?? null);
	let home = $state<Home | null>(peek<Home>(`jf:home:${session.version}`) ?? null);
	let online = $state(peek<boolean>(`seerr:on:${session.version}`) ?? false);
	let failed = $state('');
	let results = $state<Item[] | null>(null);
	let titles = $state<Title[]>([]);
	let people = $state<PersonCard[]>([]);
	let searching = $state(false);
	let text = $state(page.url.searchParams.get('q') ?? '');
	const q = $derived(page.url.searchParams.get('q') ?? '');
	let typing: ReturnType<typeof setTimeout> | undefined;

	async function load() {
		failed = '';
		const v = session.version;
		try {
			status = await remember(`jf:status:${v}`, () => jellyfin.status());
			if (status.configured && status.allowed && status.linked) home = await remember(`jf:home:${v}`, () => jellyfin.home());
		} catch (e) {
			if (!home) failed = (e as Error).message;
		}
		remember(`seerr:on:${v}`, () => seerr.status().then((s) => s.configured && s.allowed)).then((on) => (online = on)).catch(() => {});
	}

	function setQuery(value: string, replace: boolean) {
		clearTimeout(typing);
		const u = new URL(page.url);
		if (value.trim()) u.searchParams.set('q', value.trim()); else u.searchParams.delete('q');
		if (u.search === page.url.search) return;
		goto(u, { keepFocus: true, noScroll: true, replaceState: replace });
	}

	function search(e: Event) {
		e.preventDefault();
		setQuery(text, false);
	}

	// Like the Jellyfin apps: results follow typing after a short pause.
	function onInput() {
		clearTimeout(typing);
		typing = setTimeout(() => setQuery(text, !!q), 450);
	}

	$effect(() => {
		const query = q;
		if (!query || !status?.linked) { results = null; titles = []; people = []; return; }
		searching = true;
		jellyfin.search(query, false).then((r) => { if (query === q) results = r.items; }).catch(() => { if (query === q) results = []; })
			.finally(() => { if (query === q) searching = false; });
		if (online) {
			seerr.search(query).then((r) => {
				if (query !== q) return;
				// Titles already in the library show in the library row above.
				titles = r.titles.filter((t) => t.status !== 'available');
				people = r.people;
			}).catch(() => { if (query === q) { titles = []; people = []; } });
		}
	});

	onMount(() => {
		void load();
		return () => clearTimeout(typing);
	});
</script>

<svelte:head><title>The Marquee · The Hub</title></svelte:head>

<div class="page jf">
	<header class="top">
		<h1>The Marquee</h1>
		{#if status?.linked}
			<form class="search" onsubmit={search} role="search" data-nav-skip-initial>
				<input type="search" placeholder="Search movies and shows" aria-label="Search Jellyfin" bind:value={text} oninput={onInput} use:focusable={{ group: 'jf-top' }} />
				<VoiceSearch group="jf-top" onresult={(said) => { text = said; setQuery(said, false); }} />
			</form>
			<span class="who small muted">{status.server_name || 'Jellyfin'} · {status.user_name}</span>
		{/if}
	</header>

	{#if failed}
		<p class="err">{failed}</p>
		<button class="btn" use:focusable={{ autofocus: true, onSelect: load }}>Try again</button>
	{:else if !status}
		<p class="muted">Loading…</p>
	{:else if !status.configured}
		<div class="empty">
			<p>Watch your Jellyfin movies and shows here: browse, resume and play with Jellyfin's own transcoding.</p>
			{#if session.grownUp}
				<a class="btn primary" href="/settings?tab=jellyfin" use:focusable={{ autofocus: true }}>Add your Jellyfin server</a>
			{:else}
				<p class="muted">Ask an administrator to add the Jellyfin server in Settings.</p>
			{/if}
		</div>
	{:else if !status.allowed}
		<p class="muted empty">Jellyfin is not available for this profile.</p>
	{:else if !status.linked}
		<div class="empty">
			<p>Sign in with your Jellyfin account to see your library on {status.server_name || 'the server'}.</p>
			<LinkForm onLinked={(s) => { status = s; void load(); }} />
		</div>
	{:else if q}
		<Row title={searching ? `Searching “${q}”…` : `In your library`}>
			{#each results ?? [] as it (it.id)}<Card item={it} />{/each}
		</Row>
		{#if results && !results.length && !searching}<p class="muted pad">Nothing in your library matches “{q}”.</p>{/if}
		{#if titles.length}
			<Row title="Not in your library" badge="Add to wanted">{#each titles as t (t.media_type + t.tmdb_id)}<TitleCard title={t} />{/each}</Row>
		{/if}
		{#if people.length}
			<Row title="People">
				{#each people as p (p.id)}
					<a class="person" href={`/jellyfin/person/${p.id}`} aria-label={p.name} use:focusable>
						<span class="face">{#if p.image}<img src={p.image} alt="" loading="lazy" use:fadein />{:else}{p.name.slice(0, 1)}{/if}</span>
						<span class="t">{p.name}</span>
						<span class="s">{p.known_for.join(', ') || p.department}</span>
					</a>
				{/each}
			</Row>
		{/if}
	{:else if home}
		{#if home.resume.length}
			<Row title="Continue watching">{#each home.resume as it (it.id)}<Card item={it} wide />{/each}</Row>
		{/if}
		{#if home.next_up.length}
			<Row title="Next up">{#each home.next_up as it (it.id)}<Card item={it} wide />{/each}</Row>
		{/if}
		<Row title="Libraries">{#each home.views as v (v.id)}<Card item={v} wide />{/each}</Row>
		{#each home.latest as row (row.view.id)}
			<Row title={`New in ${row.view.name}`} href={`/jellyfin/library/${row.view.id}`}>
				{#each row.items as it (it.id)}<Card item={it} />{/each}
			</Row>
		{/each}
		{#if online}<DiscoverRows />{/if}
	{:else}
		<p class="muted">Loading your library…</p>
	{/if}
</div>

<style>
	.jf { padding-bottom: 3rem; }
	.top { display: flex; flex-wrap: wrap; gap: 1rem; align-items: center; padding: 1rem var(--gutter) 0; }
	.top h1 { margin: 0; font-family: var(--font-display); }
	.search { flex: 1 1 16rem; max-width: 31rem; display: flex; gap: .5rem; align-items: center; }
	.search input { flex: 1; min-width: 0; }
	.empty { display: grid; gap: 1rem; padding: 2rem var(--gutter); max-width: 40rem; }
	.err { color: var(--bad); padding: 0 var(--gutter); }
	.pad { padding: 0 var(--gutter); }
	.muted:only-child { padding: 0 var(--gutter); }
	.person { display: grid; gap: 0.3rem; width: clamp(7rem, 10vw, 9.5rem); flex: 0 0 auto; color: inherit; text-decoration: none; text-align: center; }
	.face {
		display: grid; place-items: center; aspect-ratio: 1; border-radius: 50%; overflow: hidden; background: var(--surface-solid);
		font-size: 2rem; color: var(--muted); transition: transform 0.18s ease, box-shadow 0.18s ease;
	}
	.face img { width: 100%; height: 100%; object-fit: cover; opacity: 0; transition: opacity 0.25s ease; }
	.face img:global(.in) { opacity: 1; }
	.person:focus-visible .face, .person:hover .face { transform: scale(1.05); box-shadow: 0 0 0 3px var(--accent); }
	.person .t { font-weight: 600; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
	.person .s { font-size: var(--fs-sm); color: var(--muted); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
</style>
