<script lang="ts">
	import { session } from '$lib/stores/session.svelte';
	import { onMount, untrack } from 'svelte';
	import { page } from '$app/state';
	import { goto } from '$app/navigation';
	import { focusable, navScope } from '$lib/nav';
	import CommonsSwitch from '$lib/commonroom/CommonsSwitch.svelte';
	import { hub, ago } from '$lib/hub/api';
	import { sinceTs, errMsg } from '$lib/hub/util';
	import type { Item, MemeExplain, MemeFormat, MemeTrend, Topic } from '$lib/hub/types';
	import { MemeTile } from '$lib/hub/calm';
	import LiveFilter from '$lib/hub/LiveFilter.svelte';
	import LocalImage from '$lib/hub/LocalImage.svelte';
	import LocalVideo from '$lib/hub/LocalVideo.svelte';
	import Icon from '$lib/components/Icon.svelte';
	import Modal from '$lib/components/Modal.svelte';
	import { toast } from '$lib/stores/toast.svelte';

	const LIMIT = 24;
	const TABS = [['examples', 'Explore'], ['trending', 'Trends'], ['emerging', 'Emerging'], ['formats', 'Formats'], ['saved', 'Saved'], ['history', 'History'], ['set-aside', 'Set aside']] as const;
	const STATE_LABEL: Record<string, string> = { newly_observed: 'Newly observed', emerging: 'Emerging', trending: 'Trending', established: 'Established', fading: 'Fading' };
	const SINCE = [['', 'All time'], ['168', 'Last 7 days'], ['720', 'Last 30 days']] as const;

	let tab = $derived(page.url.searchParams.get('tab') ?? 'examples');
	let items = $state<Item[]>([]);
	let total = $state(0);
	let trends = $state<MemeTrend[]>([]);
	let formats = $state<MemeFormat[]>([]);
	let communities = $state<{ key: string; count: number }[]>([]);
	let languages = $state<{ key: string; count: number }[]>([]);
	let topics = $state<Topic[]>([]);
	let loading = $state(true);
	let more = $state(false);
	let error = $state('');
	let seq = 0;
	let offset = $state(0);
	let cursor: string | null = null;
	let hasMore = $state(false);
	let sentinel = $state<HTMLDivElement>();
	let autoPaused = $state(false);
	let open = $state<Item | null>(null);
	// Thumbs are per item and per session: the curator's tuned lists are the durable record.
	let verdicts = $state<Record<number, 'more' | 'less'>>({});
	let tuning = $state<number | null>(null);
	let promoting = $state<number | null>(null);
	// A thumbs down always asks why: the title words are often generic ("humor", "memes")
	// and learning those would suppress good memes too.
	let ask = $state<Item | null>(null);
	let why = $state('');
	let whyLang = $state('');
	let similar = $state<Item[]>([]);
	let explanation = $state<MemeExplain | null>(null);
	let explainError = $state('');
	let explaining = $state(false);
	let captureMessage = $state('');
	let queuing = $state(false);
	let sweeping = $state(false);
	let sweepNote = $state('');
	const isVideo = (it: Item) => ['video', 'gifv'].includes(String((it.meta?.media as { type?: string } | undefined)?.type ?? ''));

	const feed = $derived(tab === 'examples' || tab === 'saved' || tab === 'history' || tab === 'set-aside');
	const params = $derived.by(() => {
		const p = page.url.searchParams;
		return {
			view: tab, q: p.get('q') || undefined, community: p.get('community') || undefined,
			language: p.get('language') || undefined, provider: p.get('provider') || undefined,
			topic: p.get('topic') || undefined, format_id: p.get('format_id') || undefined,
			since: sinceTs(p.get('since')), limit: LIMIT, offset: 0
		};
	});

	function setParam(key: string, value: string) {
		const u = new URL(page.url);
		if (value) u.searchParams.set(key, value); else u.searchParams.delete(key);
		goto(u, { replaceState: true, keepFocus: true, noScroll: true });
	}
	function setTab(t: string) {
		const u = new URL(page.url);
		if (t === 'examples') u.searchParams.delete('tab'); else u.searchParams.set('tab', t);
		if (t !== 'examples') u.searchParams.delete('format_id');
		goto(u, { replaceState: true, keepFocus: true, noScroll: true });
	}

	async function loadFeed(append = false) {
		if (append && (loading || more || !hasMore)) return;
		const id = ++seq;
		const start = append ? offset : 0;
		if (!append) { cursor = null; more = false; hasMore = false; autoPaused = false; }
		if (append) more = true; else loading = true;
		error = '';
		try {
			const r = tab === 'set-aside'
				? await hub.setAside({ type: 'meme', offset: start, limit: LIMIT })
				: await hub.memeItems({ ...params, offset: append && cursor ? 0 : start, cursor: append ? cursor ?? undefined : undefined });
			if (id !== seq) return;
			const seen = new Set(append ? items.map((it) => it.id) : []);
			const fresh = r.items.filter((it) => { if (seen.has(it.id)) return false; seen.add(it.id); return true; });
			items = append ? [...items, ...fresh] : fresh;
			offset = start + r.items.length;
			const paging = r as { next_cursor?: string | null; has_more?: boolean };
			cursor = paging.next_cursor ?? null;
			hasMore = r.items.length > 0 && (paging.has_more ?? offset < r.total);
			if (append && !fresh.length) autoPaused = true;
			total = r.total;
		} catch (e) { if (id === seq) error = errMsg(e); }
		finally { if (id === seq) { loading = false; more = false; } }
	}
	async function loadSide() {
		try {
			if (tab === 'trending') trends = (await hub.memeTrends({ state: 'trending,established' })).trends;
			else if (tab === 'emerging') trends = (await hub.memeTrends({ state: 'newly_observed,emerging' })).trends;
			else if (tab === 'formats') formats = (await hub.memeFormats({ sort: 'new' })).formats;
		} catch (e) { error = error || errMsg(e); }
	}
	$effect(() => {
		const current = params;
		untrack(() => {
			if (feed) void loadFeed(false);
			else { ++seq; loading = true; more = false; void loadSide().finally(() => (loading = false)); }
		});
	});
	$effect(() => {
		const target = sentinel;
		if (!target || loading || more || !hasMore || error || autoPaused || typeof IntersectionObserver === 'undefined') return;
		const observer = new IntersectionObserver(([entry]) => {
			if (entry.isIntersecting) void loadFeed(true);
		}, { rootMargin: '400px' });
		observer.observe(target);
		return () => observer.disconnect();
	});

	onMount(() => {
		hub.memeFacets().then((f) => { communities = f.communities; languages = f.languages; }).catch(() => {});
		hub.topics().then((t) => (topics = t)).catch(() => {});
		let refreshing = false;
		const timer = setInterval(async () => {
			if (refreshing || !open || open.local_video || !isVideo(open)) return;
			const iid = open.id;
			refreshing = true;
			try {
				const detail = await hub.item(iid);
				if (open?.id === iid) {
					open = { ...detail, meme: open.meme };
					if (detail.capture?.error) captureMessage = detail.capture.error;
					else if (detail.local_video) captureMessage = '';
				}
			} catch { /* Keep the poster and original link available. */ }
			finally { refreshing = false; }
		}, 3000);
		return () => clearInterval(timer);
	});

	async function toggleTrend(t: MemeTrend, patch: { followed?: boolean; hidden?: boolean }) {
		const r = await hub.memeTrendState(t.id, patch);
		t.followed = r.followed; t.hidden = r.hidden;
		if (r.hidden) trends = trends.filter((x) => x.id !== t.id);
	}
	function trendToFeed(t: MemeTrend) {
		const u = new URL(page.url);
		u.searchParams.set('tab', 'examples');
		if (t.target_kind === 'format') { u.searchParams.set('format_id', String(t.target_key)); u.searchParams.delete('community'); }
		else { u.searchParams.set('community', t.target_key); u.searchParams.delete('format_id'); }
		goto(u, { keepFocus: true, noScroll: true });
	}
	function formatToFeed(f: MemeFormat) {
		const u = new URL(page.url);
		u.searchParams.set('tab', 'examples');
		u.searchParams.set('format_id', String(f.id));
		goto(u, { keepFocus: true, noScroll: true });
	}

	async function openItem(it: Item) {
		open = it; captureMessage = ''; similar = []; explanation = (it.enrichment?.meme_explain as MemeExplain) ?? null; explainError = '';
		hub.memeSimilar(it.id).then((r) => { if (open?.id === it.id) similar = r.items; }).catch(() => {});
	}
	async function captureVideo() {
		if (!open || queuing) return;
		queuing = true; captureMessage = '';
		try { await hub.queueCapture(open.id); captureMessage = 'Video capture queued. Reopen Meme Radar shortly to check it.'; }
		catch (e) { captureMessage = errMsg(e); }
		finally { queuing = false; }
	}
	function closeDrawer() { open = null; }
	function onKey(e: KeyboardEvent) { if (e.key === 'Escape' && open) closeDrawer(); }

	async function learn(it: Item, verdict: 'more' | 'less', terms?: string[]): Promise<string[]> {
		const learned: string[] = [];
		for (const cid of it.curator_ids ?? []) {
			const r = await hub.curatorFeedback(it.id, cid, verdict, terms);
			learned.push(...r.added);
		}
		return [...new Set(learned)];
	}
	async function hide(it: Item) {
		await hub.setState(it.id, { dismissed: true });
		verdicts = { ...verdicts, [it.id]: 'less' };
		items = items.filter((x) => x.id !== it.id);
		total = Math.max(0, total - 1);
		offset = Math.max(0, offset - 1);
		if (open?.id === it.id) closeDrawer();
	}
	async function promote(it: Item) {
		if (promoting !== null) return;
		promoting = it.id;
		try {
			await hub.overrule(it.id, 'promote');
			items = items.filter((x) => x.id !== it.id);
			total = Math.max(0, total - 1);
			offset = Math.max(0, offset - 1);
		} catch (e) { toast.error(errMsg(e)); }
		finally { promoting = null; }
	}
	async function tune(it: Item, verdict: 'more' | 'less') {
		if (tuning !== null || !it.curator_ids?.length) return;
		tuning = it.id;
		try {
			if (verdict === 'more') {
				const words = await learn(it, 'more');
				verdicts = { ...verdicts, [it.id]: verdict };
				toast.success(`${words.length ? `Learned: ${words.join(', ')}. ` : ''}Similar memes will rank higher.`);
				return;
			}
			// Hide first, then ask: the meme leaves the feed whatever the answer is.
			await hide(it);
			ask = it; why = ''; whyLang = '';
		} catch (e) { toast.error(errMsg(e)); }
		finally { tuning = null; }
	}
	async function submitWhy(e: SubmitEvent) {
		e.preventDefault();
		const item = ask;
		const word = why.trim();
		const lang = whyLang;
		ask = null; why = ''; whyLang = '';
		if (!item) return;
		try {
			if (lang) {
				await hub.hideMemeLanguage(lang, true);
				toast.success(`${languageName(lang)} memes will not appear again.`, {
					action: { label: 'Undo', run: () => void unhideLanguage(lang) }, timeout: 8000
				});
				await loadFeed(false);
				return;
			}
			if (word.length < 2) return;
			const words = await learn(item, 'less', [word]);
			toast.success(`Learned: ${words.join(', ') || word}. Similar memes will rank lower.`,
				{ action: { label: 'Undo', run: () => void restore(item) }, timeout: 8000 });
		} catch (err) { toast.error(errMsg(err)); }
	}
	function skipWhy() {
		const item = ask;
		ask = null; why = ''; whyLang = '';
		// Skipping still leaves the meme hidden, so keep the undo within reach.
		if (item) toast.success('Hidden from your feed.', { action: { label: 'Undo', run: () => void restore(item) }, timeout: 8000 });
	}
	async function unhideLanguage(code: string) {
		try { await hub.hideMemeLanguage(code, false); await loadFeed(false); }
		catch (err) { toast.error(errMsg(err)); }
	}
	const languageName = (code: string) => {
		try { return new Intl.DisplayNames(['en'], { type: 'language' }).of(code) ?? code.toUpperCase(); }
		catch { return code.toUpperCase(); }
	};
	// Reasons worth offering: the language (the one that actually needs a filter), the
	// community and the format. Anything else the person types.
	const reasons = $derived.by(() => {
		const it = ask;
		if (!it) return [] as { label: string; value: string; lang?: string }[];
		const out: { label: string; value: string; lang?: string }[] = [];
		const lang = it.meme?.language;
		if (lang && lang !== 'en') out.push({ label: `${languageName(lang)} memes`, value: languageName(lang), lang });
		if (it.meme?.community) out.push({ label: it.meme.community, value: it.meme.community });
		if (it.meme?.format_name) out.push({ label: it.meme.format_name, value: it.meme.format_name });
		return out;
	});
	async function restore(it: Item) {
		try {
			await hub.setState(it.id, { dismissed: false });
			const next = { ...verdicts };
			delete next[it.id];
			verdicts = next;
			await loadFeed(false);
		} catch (e) { toast.error(errMsg(e)); }
	}
	async function toggleState(key: 'saved' | 'dismissed') {
		if (!open) return;
		const iid = open.id;
		const st = await hub.setState(iid, { [key]: !open.state[key] });
		if (open?.id !== iid) return;
		open = { ...open, state: st };
		if (st.dismissed) { items = items.filter((x) => x.id !== iid); offset = Math.max(0, offset - 1); total = Math.max(0, total - 1); }
	}
	async function explain() {
		if (!open) return;
		explaining = true; explainError = '';
		const iid = open.id;
		try { const result = await hub.memeExplain(iid); if (open?.id === iid) explanation = result.explanation; }
		catch (e) { explainError = errMsg(e); }
		finally { explaining = false; }
	}
	async function refreshRadar() {
		if (sweeping) return;
		sweeping = true; sweepNote = '';
		try {
			const r = await hub.memeRefresh();
			if (r.started || r.running) sweepNote = 'Looking for fresh memes… Your curators are collecting now. Refresh this feed shortly to see what they find.';
			else if (r.recent) {
				const minutes = r.next_at ? Math.max(1, Math.ceil((r.next_at * 1000 - Date.now()) / 60000)) : 5;
				sweepNote = `Your meme curators refreshed recently. Try again in ${minutes} minute${minutes === 1 ? '' : 's'}.`;
			} else sweepNote = 'Enable a Meme Tracker curator to start finding fresh memes.';
			// Also classify any memes already waiting locally. Collection continues in
			// the background; never claim that scheduling means new memes arrived.
			await hub.memeSweep().catch(() => null);
			if (feed) await loadFeed(false); else await loadSide();
		} catch (e) { sweepNote = errMsg(e); }
		finally { sweeping = false; }
	}
	let finding = $state(false);
	async function findSources() {
		if (finding || sweeping) return;
		finding = true; sweepNote = 'Asking the AI for meme communities and checking each one…';
		try {
			const mine = (await hub.curators('watch')).filter((c) => c.content_types?.includes('meme'));
			if (!mine.length) { sweepNote = 'Create a Meme Tracker curator first, then find sources for it.'; return; }
			const added: string[] = []; let skipped = 0;
			for (const c of mine) {
				const r = await hub.findMemeSources(c.id);
				added.push(...r.added.map((a) => a.name || a.url)); skipped += r.skipped.length;
			}
			sweepNote = added.length
				? `Added ${added.length} source${added.length === 1 ? '' : 's'}: ${added.join(', ')}. Press Refresh memes to collect from them now.`
				: `No new working meme sources found${skipped ? ` (${skipped} suggestion${skipped === 1 ? '' : 's'} did not answer)` : ''}.`;
		} catch (e) { sweepNote = errMsg(e); }
		finally { finding = false; }
	}
	const spark = (t: MemeTrend) => t.observations.map((o) => o.count);
</script>

<svelte:head><title>Meme Radar · The Commons · The Hub</title></svelte:head>

<svelte:window onkeydown={onKey} />

<div class="page">
	<header class="head">
		<div>
			<p class="eyebrow">The Commons</p>
			<h1>Meme Radar</h1>
			<p class="muted">Fresh laughs from your curators. Scroll, enjoy, and tune your taste.</p>
		</div>
		<div class="head-acts">
			<button class="btn" disabled={sweeping} use:focusable onclick={refreshRadar}>{sweeping ? 'Refreshing…' : 'Refresh memes'}</button>
			{#if !session.isChild}<button class="btn" disabled={finding || sweeping} use:focusable onclick={findSources}>{finding ? 'Finding sources…' : 'Find sources'}</button>{/if}
			<a class="btn ghost" href="/curators" use:focusable>Manage curators</a>
		</div>
	</header>
	<CommonsSwitch />
	{#if sweepNote}<p class="small muted" role="status">{sweepNote}</p>{/if}

	<div class="tabs" role="tablist" aria-label="Meme Radar views">
		{#each TABS.filter(([k]) => !session.isChild || k !== 'set-aside') as [k, name]}
			<button role="tab" aria-selected={tab === k} class="chip tab" class:on={tab === k} use:focusable onclick={() => setTab(k)}>{name}</button>
		{/each}
		{#if feed && !loading && !error}<span class="faint small count">{total} meme{total === 1 ? '' : 's'}</span>{/if}
	</div>

	{#if feed && tab !== 'set-aside'}
		<details class="feed-filters"><summary use:focusable>Filter your feed</summary>
		<LiveFilter placeholder="Filter memes by words or tags…" label="Filter memes" count={loading ? null : total} />
		<div class="filters">
			<select class="input" use:focusable aria-label="Community filter" value={page.url.searchParams.get('community') ?? ''} onchange={(e) => setParam('community', e.currentTarget.value)}>
				<option value="">All communities</option>
				{#each communities as c}<option value={c.key}>{c.key} ({c.count})</option>{/each}
			</select>
			<select class="input" use:focusable aria-label="Language filter" value={page.url.searchParams.get('language') ?? ''} onchange={(e) => setParam('language', e.currentTarget.value)}>
				<option value="">All languages</option>
				{#each languages as l}<option value={l.key}>{l.key} ({l.count})</option>{/each}
			</select>
			<select class="input" use:focusable aria-label="Topic filter" value={page.url.searchParams.get('topic') ?? ''} onchange={(e) => setParam('topic', e.currentTarget.value)}>
				<option value="">All topics</option>
				{#each topics as t}<option value={t.id}>{t.name}</option>{/each}
			</select>
			<select class="input" use:focusable aria-label="Time range filter" value={page.url.searchParams.get('since') ?? ''} onchange={(e) => setParam('since', e.currentTarget.value)}>
				{#each SINCE as [v, label]}{#if v || label === 'All time'}<option value={v}>{label}</option>{/if}{/each}
			</select>
			{#if page.url.searchParams.get('format_id')}
				<button class="chip on" use:focusable onclick={() => setParam('format_id', '')}>Format filter — clear ✕</button>
			{/if}
		</div>
		</details>
	{/if}

	{#if loading}
		<div class="skeletons" aria-busy="true">{#each Array(6) as _}<div class="skeleton sk"></div>{/each}</div>
	{:else if error && !items.length && !trends.length && !formats.length}
		<div class="empty" role="alert"><p>Couldn't load the radar: {error}</p><button class="btn primary" use:focusable onclick={() => location.reload()}>Retry</button></div>
	{:else if tab === 'trending' || tab === 'emerging'}
		{#if !trends.length}
			<div class="empty"><span class="big-emoji">✧</span><h2>Nothing counted {tab} yet</h2><p>Trends need repeated examples across communities before they are labelled. Give your curators a few runs.</p></div>
		{:else}
			<div class="trends">
				{#each trends as t (t.id)}
					<article class="panel trend" class:hidden-trend={t.hidden}>
						<header>
							<h2>{t.name}</h2>
							<span class="badge b-{t.state}">{STATE_LABEL[t.state] ?? t.state}</span>
						</header>
						<div class="spark" aria-hidden="true">
							{#each t.observations as o (o.day)}<div class="bar" style={`height: ${Math.max(4, (o.count / Math.max(...spark(t), 1)) * 100)}%`} title={`${o.day}: ${o.count}`}></div>{/each}
						</div>
						<p class="evidence">{t.evidence.join(' · ')}</p>
						<p class="faint small">First seen {ago(t.first_observed)} · last {ago(t.last_observed)} · {t.metrics.communities} communit{t.metrics.communities === 1 ? 'y' : 'ies'}</p>
						<footer>
							<button class="btn" use:focusable onclick={() => trendToFeed(t)}>View examples</button>
							<button class="btn ghost" aria-pressed={t.followed} use:focusable onclick={() => toggleTrend(t, { followed: !t.followed })}>{t.followed ? 'Following' : 'Follow'}</button>
							<button class="btn ghost" use:focusable onclick={() => toggleTrend(t, { hidden: true })}>Hide</button>
						</footer>
					</article>
				{/each}
			</div>
			{#if error}<p class="warn small">{error}</p>{/if}
			{/if}
	{:else if tab === 'formats'}
		{#if !formats.length}
			<div class="empty"><span class="big-emoji">✧</span><h2>No formats grouped yet</h2><p>When the same image or caption pattern shows up in more than one place, the radar groups it here.</p></div>
		{:else}
			<div class="formats">
				{#each formats as f (f.id)}
					<button class="panel fmt-card" use:focusable onclick={() => formatToFeed(f)}>
						<h2>{f.name}</h2>
						<p class="faint small">{f.kind} · {f.example_count} examples · {f.community_count} communities · first {ago(f.first_seen)}</p>
						{#if f.first_seen > (Date.now() / 1000 - 7 * 86400)}<span class="badge b-newly_observed">New</span>{/if}
					</button>
				{/each}
			</div>
		{/if}
	{:else if !items.length}
		<div class="empty"><span class="big-emoji">✧</span>
			{#if tab === 'saved'}<h2>Nothing saved yet</h2><p>Open a meme and save it and it lands here.</p>
			{:else if tab === 'set-aside'}<h2>Nothing set aside</h2><p>Your curator has no memes waiting for review.</p>
			{:else}<h2>No memes yet</h2><p>Create a Meme Tracker curator and it starts collecting formats here.</p><a class="btn primary big" href="/curators/new?template=meme-radar" use:focusable>Create a Meme Tracker</a>{/if}
		</div>
	{:else}
		<div class="gallery">
			{#each items as it (it.id)}
				<article class="meme-card">
					<MemeTile label={`Open meme: ${it.title || it.summary}`} caption={it.meme?.spoiler || it.title || it.summary}
						meta={`${it.meme?.community || it.publisher || it.provider}${it.meme?.language ? ` · ${it.meme.language}` : ''}`}
						sensitive={!!it.meme?.sensitive} video={isVideo(it)} onopen={() => openItem(it)}>
						{#snippet media()}<span class="shot" class:sensitive={!!it.meme?.sensitive}>
							{#if it.local_image}<LocalImage id={it.id} alt={it.meme?.spoiler || it.title} />{:else}<span class="text-meme" class:sensitive={!!it.meme?.sensitive}>{it.title || it.summary}</span>{/if}
						</span>{/snippet}
					</MemeTile>
					<div class="tile-acts">
						{#if tab === 'set-aside'}
							<button class="btn sm" disabled={promoting !== null} use:focusable onclick={() => promote(it)}>{promoting === it.id ? 'Promoting…' : 'Promote'}</button>
						{:else if it.curator_ids?.length}
							<button class="icon-btn thumb" aria-label={`More memes like this: ${it.title}`} aria-pressed={verdicts[it.id] === 'more'} disabled={tuning === it.id} use:focusable onclick={() => tune(it, 'more')}>👍</button>
							<button class="icon-btn thumb" aria-label={`Fewer memes like this: ${it.title}`} aria-pressed={verdicts[it.id] === 'less'} disabled={tuning === it.id} use:focusable onclick={() => tune(it, 'less')}>👎</button>
						{/if}
						{#if it.verdict?.reasons?.length}<span class="quiet-reason">{it.verdict.reasons[0]}</span>{/if}
					</div>
				</article>
			{/each}
		</div>
		{#if error}<p class="warn small" role="alert">Couldn’t load more memes: {error}</p>{/if}
		{#if hasMore}
			<div class="more" bind:this={sentinel}><button class="btn big" disabled={more} use:focusable onclick={() => { autoPaused = false; void loadFeed(true); }}>{more ? 'Loading…' : 'Load more memes'}</button></div>
		{:else}<p class="caught-up muted" role="status">You’re caught up. New memes will appear as your curators find them.</p>
		{/if}
	{/if}
</div>

{#if open}
	<div class="scrim" role="dialog" aria-modal="true" aria-label="Meme detail" tabindex="-1" onclick={(e) => e.target === e.currentTarget && closeDrawer()} onkeydown={(e) => e.key === 'Escape' && closeDrawer()} use:navScope={{ onBack: closeDrawer }}>
		<div class="drawer">
			<button class="btn ghost close" use:focusable onclick={closeDrawer} aria-label="Close"><Icon name="x" /></button>
			<div class="shot">
				{#if open.local_video}
					{#key open.id}<LocalVideo id={open.id} />{/key}
				{:else if open.local_image}<LocalImage id={open.id} alt={open.meme?.spoiler || open.title} loading="eager" />
				{:else}<p class="text-meme">{open.title || open.summary}</p>{/if}
			</div>
			<div class="body">
				<h2>{open.meme?.spoiler || open.title || open.summary}</h2>
				<p class="faint small">
					{open.meme?.community || open.publisher || open.provider}
					{#if open.meme?.language}· {open.meme.language}{/if} · seen {ago(open.first_seen)}
					{#if open.meme?.format_id}· <button class="link" use:focusable onclick={() => { const f = open?.meme?.format_id; closeDrawer(); if (f) formatToFeed({ id: f } as MemeFormat); }}>in format “{open.meme?.format_name}”</button>{/if}
				</p>
				{#if open.meme?.sensitive}<p class="warn small">Marked sensitive by the source{open.meme.spoiler ? `: ${open.meme.spoiler}` : ''}.</p>{/if}
				{#if isVideo(open) && !open.local_video}
					<p class="muted">Video is not stored locally yet. Short clips up to 3 minutes and 25 MB can play here.</p>
					<button class="btn" disabled={queuing} onclick={captureVideo}>{queuing ? 'Queuing…' : 'Capture video'}</button>
				{/if}
				{#if captureMessage}<p role="status">{captureMessage}</p>{/if}
				<div class="acts">
					{#if open.curator_ids?.length}
						<button class="btn" class:on={verdicts[open.id] === 'more'} aria-pressed={verdicts[open.id] === 'more'}
							disabled={tuning === open.id} use:focusable onclick={() => open && tune(open, 'more')}>👍 More like this</button>
						<button class="btn" class:on={verdicts[open.id] === 'less'} aria-pressed={verdicts[open.id] === 'less'}
							disabled={tuning === open.id} use:focusable onclick={() => open && tune(open, 'less')}>👎 Less like this</button>
					{/if}
					<button class="btn" aria-pressed={open.state.saved} use:focusable onclick={() => toggleState('saved')}>{open.state.saved ? 'Saved' : 'Save'}</button>
					<button class="btn ghost" aria-pressed={open.state.dismissed} use:focusable onclick={() => toggleState('dismissed')}>{open.state.dismissed ? 'Dismissed' : 'Dismiss'}</button>
					<a class="btn ghost" href={open.url} target="_blank" rel="noreferrer" use:focusable>Original</a>
					<button class="btn ghost" disabled={explaining} use:focusable onclick={explain}>{explaining ? 'Explaining…' : explanation ? 'Re-explain' : 'Why is this funny?'}</button>
				</div>
				{#if explainError}<p class="warn small">{explainError}</p>{/if}
				{#if explanation}
					<dl class="explain">
						{#if explanation.what_shows}<dt>What shows</dt><dd>{explanation.what_shows}</dd>{/if}
						{#if explanation.why_funny}<dt>Why it lands</dt><dd>{explanation.why_funny}</dd>{/if}
						{#if explanation.referencing}<dt>Referencing</dt><dd>{explanation.referencing}</dd>{/if}
						{#if explanation.origin && explanation.origin !== 'unknown'}<dt>Origin</dt><dd>{explanation.origin}</dd>{/if}
						{#if explanation.uncertain}<dt>Uncertain</dt><dd>{explanation.uncertain}</dd>{/if}
					</dl>
				{/if}
				{#if similar.length}
					<h3>Similar memes</h3>
					<div class="similar">
						{#each similar.filter((x) => x.id !== open?.id) as s (s.id)}
							<button class="sim" use:focusable onclick={() => openItem(s)} title={s.title}>
								{#if s.local_image}<LocalImage id={s.id} alt={s.title} />{:else}<span>{s.title}</span>{/if}
							</button>
						{/each}
					</div>
				{/if}
			</div>
		</div>
	</div>
{/if}

{#if ask}
	<Modal title="Why hide this?" size="sm" onClose={() => (ask = null)}
		subtitle="It is already hidden. Tell me what to avoid and the Meme Tracker learns from it.">
		<form class="why" onsubmit={submitWhy}>
			{#if reasons.length}
				<div class="reasons">
					{#each reasons as r (r.label)}
						<button type="button" class="chip" class:on={r.lang ? whyLang === r.lang : !whyLang && why === r.value}
							use:focusable onclick={() => { why = r.value; whyLang = r.lang ?? ''; }}>{r.label}</button>
					{/each}
				</div>
			{/if}
			<input class="input" bind:value={why} oninput={() => (whyLang = '')} placeholder="e.g. spongebob"
				aria-label="What to avoid" maxlength="40" use:focusable />
			<div class="hstack">
				<button class="btn primary" disabled={why.trim().length < 2} use:focusable>Learn this</button>
				<button type="button" class="btn ghost" use:focusable onclick={skipWhy}>Skip</button>
			</div>
		</form>
	</Modal>
{/if}

<style>
	.page { display: grid; gap: 1rem; align-content: start; }
	.head { display: flex; justify-content: space-between; align-items: end; gap: 1rem; flex-wrap: wrap; }
	.head-acts { display: flex; gap: .6rem; flex-wrap: wrap; }
	.eyebrow { margin: 0 0 .3rem; font-size: .75rem; letter-spacing: .14em; text-transform: uppercase; color: var(--ai); font-weight: 700; }
	.tabs { display: flex; gap: .5rem; flex-wrap: wrap; align-items: center; }
	.tab { min-height: 2.75rem; padding: .4rem 1rem; }
	.count { margin-left: auto; }
	.filters { display: flex; gap: .6rem; flex-wrap: wrap; }
	.filters .input { min-height: 2.75rem; width: auto; max-width: 16rem; }
	.skeletons { display: grid; grid-template-columns: repeat(auto-fill, minmax(15rem, 1fr)); gap: 1rem; }
	.sk { height: 16rem; }
	.gallery { display: grid; grid-template-columns: minmax(0, 40rem); justify-content: center; gap: 1.5rem; }
	.feed-filters summary { cursor: pointer; color: var(--ink-soft); margin-bottom: .7rem; }
	.gallery :global(.meme-tile > .thumb) { aspect-ratio: auto; min-height: 10rem; }
	.gallery .shot { width: 100%; height: auto; }
	.gallery .shot :global(img) { width: 100%; height: auto; max-height: 80vh; object-fit: contain; }
	.gallery :global(.caption) { font-size: 1rem; }
	.caught-up { text-align: center; padding: 2rem 1rem; }
	.gallery > :global(*) { break-inside: avoid; margin-bottom: 1rem; }
	.more { display: grid; place-items: center; padding: 1rem; }
	.trends { display: grid; gap: 1rem; grid-template-columns: repeat(auto-fill, minmax(20rem, 1fr)); }
	.trend { display: grid; gap: .6rem; }
	.trend header { display: flex; justify-content: space-between; align-items: start; gap: .5rem; }
	.trend h2 { margin: 0; font-size: 1.05rem; }
	.hidden-trend { opacity: .5; }
	.badge { font-size: .72rem; font-weight: 700; border-radius: var(--r-pill); padding: .2rem .6rem; background: var(--paper-raised); color: var(--ink-soft); white-space: nowrap; }
	.b-trending { background: var(--accent); color: var(--accent-ink); }
	.b-emerging, .b-newly_observed { background: var(--success); color: #05140b; }
	.spark { display: flex; gap: 3px; align-items: end; height: 3.5rem; }
	.spark .bar { flex: 1; background: var(--accent); border-radius: 2px 2px 0 0; min-height: 3px; opacity: .85; }
	.evidence { margin: 0; font-size: .9rem; }
	.trend footer { display: flex; gap: .5rem; flex-wrap: wrap; }
	.formats { display: grid; gap: 1rem; grid-template-columns: repeat(auto-fill, minmax(16rem, 1fr)); }
	.fmt-card { display: grid; gap: .4rem; text-align: start; color: inherit; cursor: pointer; }
	.fmt-card h2 { margin: 0; font-size: 1rem; }
	.scrim { position: fixed; inset: 0; background: rgba(0, 0, 0, .6); display: grid; place-items: center; z-index: 60; padding: 1rem; }
	.drawer { position: relative; background: var(--paper); border: 1px solid var(--rule); border-radius: var(--r-md); max-width: min(72rem, 96vw); max-height: 92vh; display: grid; grid-template-columns: minmax(0, 1.2fr) minmax(0, 1fr); overflow: hidden; box-shadow: var(--shadow-calm); }
	.close { position: absolute; top: .6rem; right: .6rem; z-index: 2; }
	.shot { display: grid; place-items: center; background: rgba(255, 255, 255, .04); overflow: auto; }
	.shot :global(img) { max-width: 100%; max-height: 92vh; object-fit: contain; }
	.text-meme { padding: 2rem 1.5rem; font-size: 1.3rem; font-weight: 600; }
	.body { padding: 1.4rem; overflow: auto; display: grid; gap: .7rem; align-content: start; }
	.acts { display: flex; gap: .5rem; flex-wrap: wrap; }
	.acts .btn.on { border-color: var(--accent); background: color-mix(in srgb, var(--accent) 18%, transparent); }
	.why { display: grid; gap: .8rem; }
	.reasons { display: flex; flex-wrap: wrap; gap: .4rem; }
	.reasons .chip { min-height: 2.25rem; padding: .3rem .7rem; }
	.reasons .chip.on { border-color: var(--accent); background: color-mix(in srgb, var(--accent) 18%, transparent); }
	.explain { display: grid; grid-template-columns: auto 1fr; gap: .3rem .8rem; margin: 0; font-size: .92rem; }
	.explain dt { color: var(--ink-soft); font-weight: 600; }
	.explain dd { margin: 0; }
	.link { background: none; border: 0; color: var(--accent); padding: 0; font: inherit; cursor: pointer; text-decoration: underline; }
	.similar { display: flex; gap: .5rem; flex-wrap: wrap; }
	.sim { width: 6rem; height: 6rem; border-radius: var(--r-md); overflow: hidden; border: 1px solid var(--rule); background: var(--paper-raised); padding: 0; cursor: pointer; display: grid; place-items: center; }
	.meme-card { align-self: start; break-inside: avoid; margin-bottom: 1rem; padding: .65rem; border: 1px solid var(--rule); border-radius: var(--r-md); background: color-mix(in srgb, var(--paper-raised) 60%, transparent); }
	.shot { display: grid; place-items: center; width: 100%; height: 100%; }
	.shot :global(img) { max-width: 100%; max-height: 34rem; object-fit: contain; }
	.shot.sensitive :global(img), .text-meme.sensitive { filter: blur(7px); }
	.text-meme { padding: 1.2rem; text-align: center; font-family: var(--font-display); }
	.tile-acts { display: flex; align-items: center; gap: .35rem; padding-top: .35rem; }
	.quiet-reason { color: var(--faint); font-size: var(--fs-xs); }
	.icon-btn { border: 0; background: transparent; border-radius: var(--r-pill); cursor: pointer; padding: .3rem .5rem; color: var(--ink-soft); }
	.icon-btn[aria-pressed='true'] { background: color-mix(in srgb, var(--accent) 14%, transparent); }
	.sim :global(img) { width: 100%; height: 100%; object-fit: cover; }
	.sim span { font-size: .7rem; padding: .3rem; display: -webkit-box; -webkit-line-clamp: 4; -webkit-box-orient: vertical; overflow: hidden; }
	@media (max-width: 900px) { .drawer { grid-template-columns: 1fr; overflow: auto; } .shot :global(img) { max-height: 50vh; } }
</style>
