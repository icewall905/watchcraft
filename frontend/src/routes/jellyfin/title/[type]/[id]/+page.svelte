<script lang="ts">
	import '$lib/jellyfin/detail.css';
	import { page } from '$app/state';
	import { focusable } from '$lib/nav';
	import Row from '$lib/components/Row.svelte';
	import TitleCard from '$lib/jellyfin/TitleCard.svelte';
	import WantButton from '$lib/jellyfin/WantButton.svelte';
	import TrailerPlayer from '$lib/jellyfin/TrailerPlayer.svelte';
	import { fadein } from '$lib/jellyfin/fadein';
	import { peek, ratingBadges, ratingFacts, remember, seerr, WANT_LABEL, type Title, type TitleDetail } from '$lib/jellyfin/api';
	import { fmtDay, fmtMinutes, ratingDetail, ratingText } from '$lib/locale.svelte';
	import { session } from '$lib/stores/session.svelte';

	/** A movie or show from Jellyseerr (TMDB data): details, cast, and Add to wanted when it is not in the library. */
	const kind = $derived(page.params.type === 'tv' ? 'tv' : 'movie');
	const id = $derived(Number(page.params.id));
	let t = $state<TitleDetail | null>(null);
	let similar = $state<Title[]>([]);
	let failed = $state('');
	let trailerOpen = $state(false);
	let picked = $state<number[]>([]);

	$effect(() => {
		const k = kind, n = id, v = session.version;
		const key = `seerr:title:${k}:${n}:${v}`;
		t = peek<TitleDetail>(key) ?? null; failed = ''; similar = []; trailerOpen = false; picked = [];
		let live = true;
		remember(key, () => seerr.title(k, n)).then((r) => { if (live) t = r; }).catch((e) => { if (live && !t) failed = (e as Error).message; });
		seerr.similar(k, n).then((r) => { if (live) similar = r.items; }).catch(() => {});
		return () => { live = false; };
	});

	const missing = $derived(t?.seasons.filter((s) => s.status === 'none') ?? []);
	const facts = $derived(t ? [
		{ label: kind === 'tv' ? 'First aired' : 'Release date', value: fmtDay(t.date) },
		{ label: 'Age rating', value: ratingDetail(t.official_rating, t.dk_rating) },
		{ label: 'Runtime', value: t.runtime_min ? fmtMinutes(t.runtime_min) : null },
		{ label: 'Genres', value: t.genres.join(', ') },
		{ label: kind === 'tv' ? 'Network' : 'Studios', value: t.studios.join(', ') },
		{ label: 'Status', value: t.status_text },
		{ label: 'Original title', value: t.original_title !== t.title ? t.original_title : null },
		{ label: 'TMDB rating', value: t.rating ? `${t.rating.toFixed(1)} / 10` : null },
		...ratingFacts(t.external_ratings),
		...t.crew.map((c) => ({ label: c.role, value: c.names }))
	].filter((f) => f.value) : []);

	function toggle(n: number) {
		picked = picked.includes(n) ? picked.filter((x) => x !== n) : [...picked, n];
	}
</script>

<svelte:head><title>{t?.title ?? 'Title'} · The Marquee</title></svelte:head>

<div class="page detail jf-detail">
	{#if failed}
		<p class="err pad">{failed}</p>
	{:else if t}
		{#if t.backdrop}<div class="bd" style:background-image="url({t.backdrop})" aria-hidden="true"></div>{/if}
		<section class="hero">
			{#if t.poster}<img class="poster" src={t.poster.replace('/w342/', '/w500/')} alt="" use:fadein />{/if}
			<div class="meta">
				<h1>{t.title}</h1>
				<p class="facts small">
					{[t.year, kind === 'tv' ? 'Show' : 'Movie'].filter(Boolean).join(' · ')}
					{#if ratingText(t.official_rating, t.dk_rating)} · <span class="rating" title={ratingDetail(t.official_rating, t.dk_rating)}>{ratingText(t.official_rating, t.dk_rating)}</span>{/if}
					{#if t.rating} · ★ {t.rating.toFixed(1)}{/if}
					{#each ratingBadges(t.external_ratings) as score}{' · '}<span class="ext-score">{score}</span>{/each}
					{#if WANT_LABEL[t.status]} · <strong class="state">{WANT_LABEL[t.status]}</strong>{/if}
				</p>
				<div class="acts">
					{#if t.jellyfin_id}
						<a class="btn primary" href={`/jellyfin/item/${t.jellyfin_id}`} use:focusable={{ group: 'd-acts', autofocus: true }}>▶ Open in library</a>
					{/if}
					{#if t.status !== 'available'}
						{#key t.status}
							<WantButton mediaType={kind} tmdbId={t.tmdb_id} bind:status={t.status}
								seasons={kind === 'tv' && picked.length ? picked : undefined}
								label={kind === 'tv' && t.status === 'partial' ? (picked.length ? `Want ${picked.length} season${picked.length > 1 ? 's' : ''}` : 'Want the missing seasons') : undefined} />
						{/key}
					{/if}
					{#if t.trailer_key}
						<button class="btn" use:focusable={{ group: 'd-acts', onSelect: () => (trailerOpen = true) }}>▶ Play Trailer</button>
					{/if}
				</div>
				{#if t.tagline}<p class="tagline">{t.tagline}</p>{/if}
				{#if t.overview}<p class="ov">{t.overview}</p>{/if}
			</div>
		</section>

		{#if kind === 'tv' && t.seasons.length}
			<section class="details-section">
				<h2>Seasons</h2>
				{#if missing.length && t.status !== 'none'}<p class="small muted">Pick seasons to want only those, or want every missing one.</p>{/if}
				<div class="seasons">
					{#each t.seasons as s (s.number)}
						{#if s.status === 'none'}
							<button class="btn mini" aria-pressed={picked.includes(s.number)} class:primary={picked.includes(s.number)}
								use:focusable={{ group: 'd-seasons', onSelect: () => toggle(s.number) }}>{s.name} · {s.episodes} ep</button>
						{:else}
							<span class="btn mini static" title={WANT_LABEL[s.status]}>{s.name} · {s.status === 'available' ? '✓' : '★'}</span>
						{/if}
					{/each}
				</div>
			</section>
		{/if}

		{#if t.cast.length}
			<section class="details-section" aria-labelledby="cast-h">
				<h2 id="cast-h">Cast</h2>
				<ul class="cast">
					{#each t.cast as p (p.id + p.role)}
						<li>
							<a class="person" href={`/jellyfin/person/${p.id}`} use:focusable={{ group: 'd-cast' }}>
								{#if p.image}<img src={p.image} alt="" loading="lazy" use:fadein />{:else}<span class="initial" aria-hidden="true">{p.name.slice(0, 1)}</span>{/if}
								<div><strong>{p.name}</strong>{#if p.role}<span class="small muted">{p.role}</span>{/if}</div>
							</a>
						</li>
					{/each}
				</ul>
			</section>
		{/if}
		{#if facts.length}
			<section class="details-section">
				<h2>Details</h2>
				<dl class="metadata">{#each facts as f}<div><dt>{f.label}</dt><dd>{f.value}</dd></div>{/each}</dl>
			</section>
		{/if}
		{#if similar.length}
			<Row title="More like this">{#each similar as s (s.media_type + s.tmdb_id)}<TitleCard title={s} />{/each}</Row>
		{/if}
	{:else}
		<div class="hero skeleton" aria-busy="true"><span class="poster ghost"></span><div class="meta"><span class="line w60"></span><span class="line w40"></span><span class="line w80"></span></div></div>
	{/if}
</div>

{#if trailerOpen && t?.trailer_key}
	<TrailerPlayer videoId={t.trailer_key} name={t.title} onClose={() => (trailerOpen = false)} />
{/if}

<style>
	.state { color: var(--accent); }
	.static { opacity: 0.75; cursor: default; }
</style>
