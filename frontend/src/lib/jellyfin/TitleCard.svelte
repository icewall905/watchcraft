<script lang="ts">
	import { focusable } from '$lib/nav';
	import { titleHref, WANT_LABEL, type Title } from './api';
	import { fadein } from './fadein';

	let { title, group, sub }: { title: Title; group?: string; sub?: string } = $props();
	const line = $derived(sub ?? [title.year, title.media_type === 'tv' ? 'Show' : 'Movie'].filter(Boolean).join(' · '));
</script>

<a class="card" href={titleHref(title)} use:focusable={{ group }} aria-label={`${title.title}${title.year ? ` (${title.year})` : ''}${WANT_LABEL[title.status] ? `, ${WANT_LABEL[title.status]}` : ''}`}>
	<span class="art">
		{#if title.poster}<img src={title.poster} alt="" loading="lazy" decoding="async" use:fadein />{:else}<span class="ph">{title.title.slice(0, 1)}</span>{/if}
		{#if title.status === 'available'}<span class="badge done" title="In your library">✓</span>
		{:else if title.status === 'partial'}<span class="badge done" title="Partly in your library">½</span>
		{:else if title.status === 'requested' || title.status === 'processing'}<span class="badge want" title={WANT_LABEL[title.status]}>★</span>{/if}
	</span>
	<span class="t">{title.title}</span>
	<span class="s">{line}</span>
</a>

<style>
	.card { display: grid; gap: 0.3rem; width: clamp(8.5rem, 13vw, 12rem); flex: 0 0 auto; color: inherit; text-decoration: none; border-radius: var(--r-md); }
	.art {
		position: relative; display: block; aspect-ratio: 2 / 3; border-radius: var(--r-md); overflow: hidden;
		background: var(--surface-solid, #222); box-shadow: var(--shadow-calm);
		transition: transform 0.18s var(--ease, ease), box-shadow 0.18s var(--ease, ease);
	}
	img { width: 100%; height: 100%; object-fit: cover; display: block; opacity: 0; transition: opacity 0.25s ease; }
	img:global(.in) { opacity: 1; }
	.ph { display: grid; place-items: center; height: 100%; font-size: 2.5rem; color: var(--muted); }
	.badge {
		position: absolute; top: 0.4rem; right: 0.4rem; min-width: 1.5rem; padding: 0.1rem 0.4rem; border-radius: 999px;
		background: var(--accent); color: var(--accent-ink); font-size: var(--fs-xs); text-align: center;
	}
	.badge.done { background: var(--ok); }
	.t { font-weight: 600; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
	.s { font-size: var(--fs-sm); color: var(--muted); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
	.card:focus-visible .art, .card:hover .art { transform: scale(1.04); box-shadow: 0 0 0 3px var(--accent), var(--shadow-lg); }
	@media (prefers-reduced-motion: reduce) { .art, img { transition: none; } }
</style>
