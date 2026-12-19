<script lang="ts">
	import { fmtDay } from '$lib/locale.svelte';
	import '$lib/jellyfin/detail.css';
	import { page } from '$app/state';
	import { goto } from '$app/navigation';
	import { focusable } from '$lib/nav';
	import Row from '$lib/components/Row.svelte';
	import Card from '$lib/jellyfin/Card.svelte';
	import TitleCard from '$lib/jellyfin/TitleCard.svelte';
	import { fadein } from '$lib/jellyfin/fadein';
	import { img, jellyfin, peek, remember, seerr, type JfPerson, type SeerrPerson } from '$lib/jellyfin/api';
	import { session } from '$lib/stores/session.svelte';

	/**
	 * A cast or crew member. Jellyfin ids (from a library title's cast) show what Jellyfin knows plus the online
	 * profile found by name; TMDB ids (from search or an online title) show the online profile.
	 */
	const id = $derived(page.params.id ?? '');
	const fromLibrary = $derived(/^[0-9a-f-]{32,36}$/i.test(id));
	let jfp = $state<JfPerson | null>(null);
	let web = $state<SeerrPerson | null>(null);
	let failed = $state('');
	let loading = $state(true);

	$effect(() => {
		const pid = id, lib = fromLibrary, v = session.version;
		let live = true;
		jfp = lib ? peek<JfPerson>(`jf:person:${pid}:${v}`) ?? null : null;
		web = null; failed = ''; loading = true;
		const online = (tmdb: number) => remember(`seerr:person:${tmdb}:${v}`, () => seerr.person(tmdb)).then((r) => { if (live) web = r; });
		(async () => {
			try {
				if (lib) {
					const p = await remember(`jf:person:${pid}:${v}`, () => jellyfin.person(pid));
					if (!live) return;
					jfp = p;
					const on = await seerr.status().then((s) => s.configured && s.allowed).catch(() => false);
					if (on) {
						const tmdb = p.tmdb_id ?? (await seerr.personByName(p.name).then((r) => r.id).catch(() => null));
						if (tmdb) await online(tmdb).catch(() => {});
					}
				} else if (/^\d+$/.test(pid)) {
					await online(Number(pid));
				} else {
					failed = 'Unknown person.';
				}
			} catch (e) {
				if (live) failed = (e as Error).message;
			} finally {
				if (live) loading = false;
			}
		})();
		return () => { live = false; };
	});

	const name = $derived(jfp?.name || web?.name || '');
	const bio = $derived(web?.biography || jfp?.overview || '');
	const photo = $derived(jfp?.image ? img(jfp.image, 500) : web?.image ?? null);
	const born = $derived(web?.birth ?? jfp?.birth ?? null);
	const died = $derived(web?.death ?? jfp?.death ?? null);
	const place = $derived(web?.birthplace ?? jfp?.birthplace ?? null);
	// Online credits not already shown in the library row.
	const inLib = $derived(new Set((jfp?.items ?? []).map((i) => i.id)));
	const libFromWeb = $derived(!jfp ? (web?.cast ?? []).concat(web?.crew ?? []).filter((t) => t.jellyfin_id) : []);
	const elsewhere = $derived((web?.cast ?? []).filter((t) => !t.jellyfin_id || (jfp && !inLib.has(t.jellyfin_id) && t.status !== 'available')));
	const crew = $derived((web?.crew ?? []).filter((t) => !t.jellyfin_id));
	let bioOpen = $state(false);
</script>

<svelte:head><title>{name || 'Person'} · The Marquee</title></svelte:head>

<div class="page detail jf-detail">
	{#if failed && !jfp && !web}
		<p class="err pad">{failed}</p>
		<button class="btn" use:focusable={{ autofocus: true, onSelect: () => (history.length > 1 ? history.back() : goto('/jellyfin')) }}>Back</button>
	{:else if jfp || web}
		<section class="hero">
			{#if photo}<img class="poster" src={photo} alt="" use:fadein />{/if}
			<div class="meta">
				<h1>{name}</h1>
				<p class="facts small">
					{[web?.department, born && `Born ${fmtDay(born)}${place ? ` in ${place}` : ''}`, died && `Died ${fmtDay(died)}`].filter(Boolean).join(' · ')}
				</p>
				{#if bio}
					<p class="ov" class:clamp6={!bioOpen}>{bio}</p>
					{#if bio.length > 600}<button class="btn mini" use:focusable={{ group: 'p-bio', onSelect: () => (bioOpen = !bioOpen) }}>{bioOpen ? 'Less' : 'More'}</button>{/if}
				{:else if loading}
					<p class="muted small">Looking for a biography…</p>
				{/if}
			</div>
		</section>
		{#if jfp?.items.length}
			<Row title="In your library">{#each jfp.items as it (it.id)}<Card item={it} />{/each}</Row>
		{:else if libFromWeb.length}
			<Row title="In your library">{#each libFromWeb as t (t.media_type + t.tmdb_id)}<TitleCard title={t} />{/each}</Row>
		{/if}
		{#if elsewhere.length}
			<Row title="Known for" badge="Add to wanted">{#each elsewhere as t (t.media_type + t.tmdb_id)}<TitleCard title={t} />{/each}</Row>
		{/if}
		{#if crew.length}
			<Row title="Behind the camera">{#each crew as t (t.media_type + t.tmdb_id)}<TitleCard title={t} />{/each}</Row>
		{/if}
		{#if !web && !loading && jfp}
			<p class="small muted pad">Add Jellyseerr in Settings → Jellyfin to see this person's full filmography and biography from TMDB.</p>
		{/if}
	{:else}
		<div class="hero skeleton" aria-busy="true"><span class="poster ghost"></span><div class="meta"><span class="line w60"></span><span class="line w40"></span><span class="line w80"></span></div></div>
	{/if}
</div>

<style>
	.clamp6 { display: -webkit-box; -webkit-line-clamp: 6; line-clamp: 6; -webkit-box-orient: vertical; overflow: hidden; }
	.meta .btn.mini { justify-self: start; }
</style>
