<script lang="ts">
	// What came of the curator's picks: shown, played, finished, liked.
	import { onMount } from 'svelte';
	import { api } from '$lib/api';
	import { focusable } from '$lib/nav';
	import type { PickCounts, PickStats } from '$lib/types';

	let data = $state<PickStats | null>(null);
	let error = $state(false);
	let all = $state(false);
	const FEW = 10;

	async function load() {
		try { data = await api.pickStats(); error = false; } catch { error = true; }
	}
	onMount(load);

	const pct = (part: number, whole: number) => (whole ? `${Math.round((part / whole) * 100)}%` : '–');
	const tiles = (t: PickCounts) => [
		{ label: 'Picked', value: t.picks, note: '' },
		{ label: 'Played', value: t.played, note: pct(t.played, t.picks) },
		{ label: 'Played within 14 days', value: t.played_14d, note: `${pct(t.played_14d, t.mature)} of ${t.mature}` },
		{ label: 'Finished', value: t.finished, note: `${pct(t.finished, t.played)} of played` },
		{ label: 'Liked', value: t.liked, note: '' },
		{ label: 'Disliked', value: t.disliked, note: '' }
	];
	const lists = $derived(data ? (all ? data.playlists : data.playlists.slice(0, FEW)) : []);
</script>

{#snippet table(caption: string, rows: (PickCounts & { name: string; emoji?: string; profile_name?: string })[])}
	<div class="wrap">
		<table aria-label={caption}>
			<thead><tr><th>{caption}</th><th>Picked</th><th>Shown</th><th>Played</th><th>In 14 days</th><th>Finished</th><th>Liked</th><th>Disliked</th></tr></thead>
			<tbody>
				{#each rows as r}
					<tr>
						<th scope="row">{r.emoji ?? ''} {r.name}{#if r.profile_name}{" "}<span class="faint small">· {r.profile_name}</span>{/if}</th>
						<td>{r.picks}</td><td>{data?.shown_since ? r.shown : '–'}</td><td>{r.played} <span class="faint small">{pct(r.played, r.picks)}</span></td>
						<td>{pct(r.played_14d, r.mature)}</td><td>{r.finished}</td><td>{r.liked}</td><td>{r.disliked}</td>
					</tr>
				{/each}
			</tbody>
		</table>
	</div>
{/snippet}

<section class="panel stack" aria-label="Pick results">
	<div class="hstack"><h2>Pick results <span class="faint small">last {data?.days ?? 90} days</span></h2><button class="chip" use:focusable={{ group: 'stats-picks', onSelect: load }}>↻ Refresh results</button></div>
	{#if error}<p role="status" class="muted">Pick results could not load. Try Refresh results.</p>{/if}
	{#if data}
		<p class="muted">What you did with the videos the AI picked. Imported and hand-added videos are left out.</p>
		<div class="counts">{#each tiles(data.totals) as t}<div><strong>{t.value}</strong><span>{t.label}{t.note ? ` · ${t.note}` : ''}</span></div>{/each}</div>
		{#if data.playlists.length}
			{@render table('Playlist', lists)}
			{#if data.playlists.length > FEW}<button class="chip more" use:focusable={{ group: 'stats-picks', onSelect: () => (all = !all) }}>{all ? 'Show fewer' : `Show all ${data.playlists.length} playlists`}</button>{/if}
			{@render table('Found by', data.sources)}
			{@render table('AI score', data.scores)}
			<div class="wrap">
				<table aria-label="Per week">
					<thead><tr><th>Seven days from</th><th>Picked</th><th>Played</th><th>Liked</th></tr></thead>
					<tbody>{#each data.weeks as w (w.start)}<tr><th scope="row">{w.start}</th><td>{w.picks}</td><td>{w.played}</td><td>{w.liked}</td></tr>{/each}</tbody>
				</table>
			</div>
		{/if}
		<p class="small faint">{data.shown_since ? `Shown is counted since ${data.shown_since.slice(0, 10)}; a played video always counts as shown.` : 'Shown starts counting from the next time a playlist is opened.'}</p>
	{:else if !error}<p class="muted">Loading pick results…</p>{/if}
</section>

<style>
	.counts { display: grid; grid-template-columns: repeat(auto-fit, minmax(8rem, 1fr)); gap: 1rem; }
	.counts div { display: grid; gap: 0.2rem; }
	.counts strong { font-size: 1.6rem; }
	.counts span { color: var(--muted); font-size: 0.85rem; }
	.wrap { overflow-x: auto; }
	table { width: 100%; border-collapse: collapse; font-variant-numeric: tabular-nums; }
	th, td { padding: 0.4rem 0.6rem; text-align: right; border-bottom: 1px solid var(--line); white-space: nowrap; }
	th:first-child { text-align: left; white-space: normal; min-width: 12rem; overflow-wrap: anywhere; }
	thead th { color: var(--muted); font-size: 0.8rem; }
	tbody th { font-weight: 600; }
	.more { justify-self: start; }
</style>
