<script lang="ts">
	import Row from '$lib/components/Row.svelte';
	import { session } from '$lib/stores/session.svelte';
	import TitleCard from './TitleCard.svelte';
	import { peek, remember, seerr, type DiscoverRow } from './api';

	/** Rows from Jellyseerr below the library rows. Each loads when it scrolls near, so the library never waits. */
	let rows = $state<{ id: string; title: string }[]>([]);
	let data = $state<Record<string, DiscoverRow | null>>({});

	$effect(() => {
		const v = session.version;
		const key = `seerr:rows:${v}`;
		const hit = peek<{ id: string; title: string }[]>(key);
		if (hit) { rows = hit; return; }
		remember(key, () => seerr.rows()).then((r) => { if (v === session.version) rows = r; }).catch(() => {});
	});

	function load(id: string) {
		const key = `seerr:row:${id}:${session.version}`;
		const hit = peek<DiscoverRow>(key);
		if (hit) { data[id] = hit; return; }
		remember(key, () => seerr.row(id)).then((r) => (data[id] = r)).catch(() => (data[id] = null));
	}

	function near(el: HTMLElement, id: string) {
		const io = new IntersectionObserver((es) => {
			if (es.some((e) => e.isIntersecting)) { io.disconnect(); load(id); }
		}, { rootMargin: '800px 0px' });
		io.observe(el);
		return { destroy: () => io.disconnect() };
	}
</script>

{#each rows as r (r.id)}
	{@const d = data[r.id]}
	{#if d === null || (d && !d.items.length)}
		<!-- failed or empty: leave it out -->
	{:else}
		<div use:near={r.id} class="slot">
			<Row title={r.title} badge="Discover">
				{#if d}
					{#each d.items as t (t.media_type + t.tmdb_id)}<TitleCard title={t} />{/each}
				{:else}
					{#each Array(8) as _, i (i)}<span class="ghost" aria-hidden="true"></span>{/each}
				{/if}
			</Row>
		</div>
	{/if}
{/each}

<style>
	.ghost {
		flex: 0 0 auto; width: clamp(8.5rem, 13vw, 12rem); aspect-ratio: 2 / 3; border-radius: var(--r-md);
		background: linear-gradient(100deg, var(--surface-solid) 40%, color-mix(in srgb, var(--surface-solid) 70%, white) 50%, var(--surface-solid) 60%);
		background-size: 200% 100%; animation: shimmer 1.4s linear infinite; opacity: 0.6;
	}
	@keyframes shimmer { to { background-position: -200% 0; } }
	@media (prefers-reduced-motion: reduce) { .ghost { animation: none; } }
</style>
