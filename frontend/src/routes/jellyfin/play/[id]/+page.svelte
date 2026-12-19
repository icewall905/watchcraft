<script lang="ts">
	import { onDestroy, onMount, tick, untrack } from 'svelte';
	import { goto } from '$app/navigation';
	import { page } from '$app/state';
	import { focusable, navScope, nav, type NavKey } from '$lib/nav';
	import Icon from '$lib/components/Icon.svelte';
	import { loadShakaHls } from '$lib/player/shaka';
	import { QUALITIES, deviceCaps, fmtTime, jellyfin, setCastGrant, type Play, type Playing } from '$lib/jellyfin/api';
	import { playback } from '$lib/stores/playback.svelte';
	import { externalCaps, externalWanted, mpv, type ExternalStatus } from '$lib/jellyfin/external';
	import { nativePlayer, type NativeState } from '$lib/jellyfin/native';

	const id = $derived(page.params.id ?? '');

	/** Hand this title to another screen at the current position; this one pauses. */
	function playOn() {
		video?.pause();
		if (native && !paused) togglePlay();
		void playback.castJellyfin(id, current);
	}

	let video = $state<HTMLVideoElement | null>(null);
	let shakaPlayer: any = null; // shaka.Player for HLS; direct play uses video.src
	let info = $state<Play | null>(null);
	let failed = $state('');
	let loading = $state(true);
	let paused = $state(true);
	let current = $state(0);
	let duration = $state(0);
	let buffering = $state(false);
	let controls = $state(true);
	let menu = $state<null | 'audio' | 'subs' | 'quality' | 'info'>(null);
	let quality = $state(0);
	let textIndex = $state<number | null>(null); // client-side text subtitle shown
	let serverInfo = $state<Playing | null>(null);
	let upNext = $state<number | null>(null); // countdown seconds
	let loadSeq = 0;
	let hideTimer: ReturnType<typeof setTimeout> | undefined;
	let progressTimer: ReturnType<typeof setInterval> | undefined;
	let infoTimer: ReturnType<typeof setInterval> | undefined;
	let nextTimer: ReturnType<typeof setInterval> | undefined;
	// Playing in mpv on this device (lib/jellyfin/external.ts): the page stays under it and reports progress.
	let ext = $state<ExternalStatus | null>(null);
	let extTimer: ReturnType<typeof setInterval> | undefined;
	let extReported = 0;
	// Inside the projector app (lib/jellyfin/native.ts): mpv draws the film under this page, which keeps its controls.
	const native = nativePlayer();
	let nat = $state<NativeState | null>(null);
	let natEnded = false;
	let offNative: (() => void) | null = null;

	async function teardown(position?: number) {
		const s = info?.session;
		if (native) {
			clearInterval(progressTimer);
			natEnded = true;
			void native.stop();
			if (s) void jellyfin.progress(s, position ?? current, true, 'stopped', true).catch(() => {});
			return;
		}
		if (ext) {
			clearInterval(extTimer);
			if (ext.state !== 'ended') void mpv.stop();
			if (s) void jellyfin.progress(s, position ?? ext.position, true, 'stopped', true).catch(() => {});
			ext = null;
			return;
		}
		if (s) void jellyfin.progress(s, position ?? video?.currentTime ?? 0, true, 'stopped', true).catch(() => {});
		clearInterval(progressTimer);
		if (shakaPlayer) {
			const p = shakaPlayer;
			shakaPlayer = null;
			await p.destroy().catch(() => {});
		}
		if (video) {
			video.removeAttribute('src');
			video.load();
		}
	}

	async function load(itemId: string, opts: { start?: number; audio?: number | null; subtitle?: number | null } = {}) {
		const mine = ++loadSeq;
		loading = true;
		failed = '';
		upNext = null;
		clearInterval(nextTimer);
		const q = QUALITIES[quality];
		const startParam = page.url.searchParams.get('start');
		try {
			const r = await jellyfin.play(itemId, {
				caps: deviceCaps(), max_bitrate: q.bitrate, force_transcode: q.force,
				start_s: opts.start ?? (startParam != null ? Number(startParam) || 0 : undefined),
				audio_index: opts.audio, subtitle_index: opts.subtitle
			});
			if (mine !== loadSeq || !video) return;
			info = r;
			duration = r.duration_s;
			const text = r.subtitles.find((s) => s.index === r.subtitle_index && s.url && !s.burned);
			textIndex = text ? text.index : null;
			if (r.kind === 'hls') {
				const shaka = await loadShakaHls();
				if (mine !== loadSeq) return;
				shakaPlayer = new shaka.Player();
				await shakaPlayer.attach(video);
				shakaPlayer.configure({
					streaming: { bufferingGoal: 30, rebufferingGoal: 2 },
					// Looking for embedded captions fetches the middle and last segments before playback starts, and
					// Jellyfin restarts its transcode for each jump. Subtitles come from Jellyfin as separate VTT.
					manifest: { hls: { disableClosedCaptionsDetection: true } }
				});
				shakaPlayer.addEventListener('error', (ev: any) => { console.warn('jellyfin shaka error', ev.detail); failed = `Playback error ${ev.detail?.code ?? ''}`.trim(); });
				await shakaPlayer.load(r.url, r.start_s || undefined);
			} else {
				video.src = r.url;
				if (r.start_s) video.addEventListener('loadedmetadata', () => { if (video) video.currentTime = r.start_s; }, { once: true });
			}
			if (mine !== loadSeq) return;
			await tick();
			applyText();
			await video.play().catch(() => {});
			clearInterval(progressTimer);
			progressTimer = setInterval(report, 10_000);
		} catch (e) {
			if (mine === loadSeq) failed = (e as Error).message || 'Jellyfin could not start this.';
		} finally {
			if (mine === loadSeq) loading = false;
		}
	}

	/** Play in the projector app's mpv, under this page. Audio and subtitles switch in mpv without a reload. */
	async function loadNative(itemId: string, opts: { start?: number; audio?: number | null; subtitle?: number | null } = {}) {
		if (!native) return;
		const mine = ++loadSeq;
		loading = true;
		failed = '';
		upNext = null;
		clearInterval(nextTimer);
		const startParam = page.url.searchParams.get('start');
		try {
			const r = await jellyfin.play(itemId, {
				caps: externalCaps(), max_bitrate: QUALITIES[0].bitrate, external: true,
				start_s: opts.start ?? (startParam != null ? Number(startParam) || 0 : undefined),
				audio_index: opts.audio, subtitle_index: opts.subtitle
			});
			if (mine !== loadSeq) return;
			info = r;
			duration = r.duration_s;
			current = r.start_s;
			paused = false;
			const sub = r.subtitles.find((t) => t.index === r.subtitle_index);
			textIndex = sub ? sub.index : null;
			const aid = r.audio.findIndex((a) => a.index === r.audio_index) + 1;
			const subs = r.subtitles.filter((t) => t.external && t.url).map((t) => ({
				url: new URL(t.url!, location.origin).href, title: t.label, lang: t.lang ?? '', select: t.index === sub?.index
			}));
			const sid = !sub || sub.external ? 'no' as const : nativeSid(sub.index);
			natEnded = false;
			const res = await native.load({
				url: new URL(r.url, location.origin).href, title, start: r.start_s,
				aid: aid > 0 ? aid : undefined, sid, subs, framerate: r.video?.framerate ?? null, lavf: !!r.stray_video
			});
			if (mine !== loadSeq) return;
			if (!res.ok) throw new Error(res.error || 'The player could not start this.');
			clearInterval(progressTimer);
			progressTimer = setInterval(report, 10_000);
		} catch (e) {
			if (mine === loadSeq) failed = (e as Error).message || 'Jellyfin could not start this.';
		} finally {
			if (mine === loadSeq) loading = false;
		}
	}

	/** mpv numbers each kind of in-file track from 1 in file order, which is Jellyfin's order for in-file streams. */
	function nativeSid(index: number): number | 'no' {
		const n = (info?.subtitles.filter((t) => !t.external) ?? []).findIndex((t) => t.index === index) + 1;
		return n > 0 ? n : 'no';
	}

	function onNativeState(st: NativeState) {
		nat = st;
		if (!info || natEnded) return;
		if (st.active || st.position) current = st.position;
		if (st.duration) duration = st.duration;
		paused = st.paused;
		buffering = st.buffering || (!st.active && !st.ended);
		if (st.ended) {
			natEnded = true;
			buffering = false;
			if (st.error) { failed = st.error; return; }
			onEnded();
		}
	}

	/** Hand the title to mpv; false when the bridge is missing or mpv would not start (the page plays it then). */
	async function loadExternal(itemId: string): Promise<boolean> {
		const mine = ++loadSeq;
		if (!(await mpv.available()) || mine !== loadSeq) return false;
		loading = true;
		failed = '';
		const startParam = page.url.searchParams.get('start');
		let r: Play;
		try {
			r = await jellyfin.play(itemId, {
				caps: externalCaps(), max_bitrate: QUALITIES[0].bitrate, external: true,
				start_s: startParam != null ? Number(startParam) || 0 : undefined
			});
		} catch (e) {
			if (mine === loadSeq) { failed = (e as Error).message || 'Jellyfin could not start this.'; loading = false; }
			return true;
		}
		if (mine !== loadSeq) return true;
		info = r;
		duration = r.duration_s;
		current = r.start_s;
		// mpv numbers each kind of track from 1 in file order, which is Jellyfin's order for in-file streams.
		const inFile = r.subtitles.filter((t) => !t.external);
		const sub = r.subtitles.find((t) => t.index === r.subtitle_index);
		const aid = r.audio.findIndex((a) => a.index === r.audio_index) + 1;
		// Jellyfin's own subtitle files go in by name, so mpv's menus list them; the chosen one is selected there.
		const subFiles = r.subtitles.filter((t) => t.external && t.url).map((t) => ({
			url: new URL(t.url!, location.origin).href, title: t.label, lang: t.lang ?? '', select: t.index === sub?.index
		}));
		const sid = !sub || sub.external ? 'no' as const : inFile.findIndex((t) => t.index === sub.index) + 1;
		const t = r.item.type === 'Episode' ? `${r.item.series_name} · S${r.item.season ?? '?'}E${r.item.episode ?? '?'} · ${r.item.name}` : r.item.name;
		try {
			await mpv.play({
				url: new URL(r.url, location.origin).href, title: t, start_s: r.start_s, duration_s: r.duration_s,
				aid: aid > 0 ? aid : undefined, sid: sid === 'no' || sid > 0 ? sid : undefined,
				sub_files: subFiles.length ? subFiles : undefined, framerate: r.video?.framerate ?? null, lavf: !!r.stray_video
			});
		} catch (e) {
			console.warn('mpv handoff failed, playing here', e);
			void jellyfin.progress(r.session, r.start_s, true, 'stopped', true).catch(() => {});
			info = null;
			return false;
		}
		if (mine !== loadSeq) return true;
		loading = false;
		ext = { state: 'starting', position: r.start_s, duration: r.duration_s, paused: false, title: t, error: '' };
		extReported = Date.now();
		clearInterval(extTimer);
		extTimer = setInterval(() => void pollExternal(mine), 2000);
		return true;
	}

	async function pollExternal(mine: number) {
		const st = await mpv.status().catch(() => null);
		if (mine !== loadSeq || !ext || !info) return;
		if (!st) return; // bridge restarting; keep the last known position
		ext = st;
		if (st.position) current = st.position;
		if (st.duration) duration = st.duration;
		if (st.state === 'ended') {
			clearInterval(extTimer);
			const finished = duration > 0 && current >= duration - 90;
			void jellyfin.progress(info.session, finished ? duration : current, true, 'stopped', true).catch(() => {});
			if (st.error) { failed = st.error; ext = null; info = null; return; }
			ext = null;
			if (finished && info.next) return void goto(`/jellyfin/play/${info.next.id}?start=0`, { replaceState: true });
			exit();
			return;
		}
		if (Date.now() - extReported >= 10_000) {
			extReported = Date.now();
			void jellyfin.progress(info.session, current, st.paused).catch(() => {});
		}
	}

	async function playHere() {
		const at = current;
		await teardown(at);
		await load(id, { start: at });
	}

	function applyText() {
		if (!video) return;
		for (const t of Array.from(video.textTracks)) {
			const idx = Number((t as TextTrack & { id: string }).id?.replace('jf-sub-', ''));
			t.mode = t.kind === 'subtitles' && (t as TextTrack & { id: string }).id?.startsWith('jf-sub-') && idx === textIndex ? 'showing' : 'disabled';
		}
	}

	function report() {
		if (ext) return; // pollExternal reports for mpv
		if (native) { if (info) void jellyfin.progress(info.session, current, paused).catch(() => {}); return; }
		if (info && video) void jellyfin.progress(info.session, video.currentTime, video.paused).catch(() => {});
	}

	async function reload(opts: { audio?: number | null; subtitle?: number | null }) {
		if (native && info && opts.audio != null && opts.subtitle === undefined) {
			// mpv switches audio in the file it already has open.
			const aid = info.audio.findIndex((a) => a.index === opts.audio) + 1;
			if (aid > 0) void native.setAudio(aid);
			info.audio_index = opts.audio;
			menu = null;
			return;
		}
		const at = native ? current : video?.currentTime ?? 0;
		const audio = opts.audio !== undefined ? opts.audio : info?.audio_index;
		const subtitle = opts.subtitle !== undefined ? opts.subtitle : info?.subtitle_index;
		menu = null;
		await teardown(at);
		if (native) return void loadNative(id, { start: at, audio, subtitle });
		await load(id, { start: at, audio, subtitle });
	}

	function pickSub(index: number) {
		const s = info?.subtitles.find((x) => x.index === index);
		if (native && info) {
			// Every subtitle is already in mpv: in-file tracks by number, Jellyfin's files by their link.
			void native.setSub(index === -1 || !s ? 'no' : s.external && s.url ? new URL(s.url, location.origin).href : nativeSid(index));
			textIndex = index === -1 ? null : index;
			info.subtitle_index = index;
			menu = null;
			return;
		}
		if (index === -1 || (s && s.url && !s.burned)) {
			// Text subtitles switch on this device; a burned-in one was baked into the old stream.
			const wasBurned = info?.subtitles.find((x) => x.index === info?.subtitle_index)?.burned;
			textIndex = index === -1 ? null : index;
			if (wasBurned) return void reload({ subtitle: index });
			if (info) info.subtitle_index = index;
			applyText();
			menu = null;
			return;
		}
		void reload({ subtitle: index }); // image subtitles: Jellyfin burns them in
	}

	function pickQuality(i: number) {
		quality = i;
		void reload({});
	}

	function togglePlay() {
		if (native) {
			if (!info) return;
			paused = !paused;
			void native.pause(paused);
			if (paused) report();
			return poke();
		}
		if (!video) return;
		if (video.paused) void video.play(); else video.pause();
		poke();
	}
	function seekTo(t: number) {
		if (native) {
			if (!info) return;
			current = Math.max(0, Math.min(t, (duration || 0) - 1));
			void native.seek(current);
			return poke();
		}
		if (!video) return;
		video.currentTime = Math.max(0, Math.min(t, (duration || video.duration || 0) - 1));
		poke();
	}
	const seekBy = (d: number) => seekTo((native ? current : video?.currentTime ?? 0) + d);

	function poke() {
		controls = true;
		clearTimeout(hideTimer);
		hideTimer = setTimeout(() => { if (!paused && !menu) controls = false; }, 3500);
	}

	function exit() {
		nav.backFallback();
	}

	function onEnded() {
		report();
		if (!info?.next) return void (info && jellyfin.progress(info.session, duration, true, 'stopped').catch(() => {}), exit());
		upNext = 10;
		clearInterval(nextTimer);
		nextTimer = setInterval(() => {
			if (upNext == null) return clearInterval(nextTimer);
			upNext -= 1;
			if (upNext <= 0) playNext();
		}, 1000);
	}

	function playNext() {
		clearInterval(nextTimer);
		upNext = null;
		if (info?.next) goto(`/jellyfin/play/${info.next.id}?start=0`, { replaceState: true });
	}

	$effect(() => {
		const s = info?.session;
		if (menu !== 'info' || !s) { clearInterval(infoTimer); return; }
		const fetchInfo = () => jellyfin.playing(s).then((r) => (serverInfo = r)).catch(() => {});
		void fetchInfo();
		infoTimer = setInterval(fetchInfo, 4000);
		return () => clearInterval(infoTimer);
	});

	function onKey(key: NavKey, e: KeyboardEvent): boolean {
		if (ext) {
			if (key === 'back') { void mpv.stop(); return true; }
			return false; // the overlay's buttons take the rest
		}
		switch (key) {
			case 'playpause':
				if (e.key === ' ' || e.key.startsWith('Media')) return togglePlay(), true;
				return false;
			case 'ff': return seekBy(30), true;
			case 'rw': return seekBy(-30), true;
			case 'next': if (info?.next) { playNext(); return true; } return false;
			case 'back':
				if (menu) { menu = null; return true; }
				exit();
				return true;
		}
		if (!controls && !menu) {
			if (key === 'select') togglePlay();
			else if (key === 'left') seekBy(-10);
			else if (key === 'right') seekBy(10);
			poke();
			tick().then(() => { const b = document.querySelector<HTMLElement>('#jf-seek'); if (b) nav.focus(b, { scroll: false }); });
			return true;
		}
		poke();
		return false;
	}
	const seekKey = (key: NavKey) => {
		if (key === 'left') return seekBy(-10), true;
		if (key === 'right') return seekBy(10), true;
		if (key === 'select') return togglePlay(), true;
		return false;
	};
	function onBarPointer(e: PointerEvent) {
		const r = (e.currentTarget as HTMLElement).getBoundingClientRect();
		seekTo(((e.clientX - r.left) / r.width) * duration);
	}

	let offKeys: (() => void) | null = null;
	const onHide = () => { if (document.visibilityState === 'hidden') report(); };
	const onPageHide = () => { if (ext) return; if (info && (video || native)) void jellyfin.progress(info.session, native ? current : video?.currentTime ?? current, true, 'stopped', true).catch(() => {}); };
	onMount(() => {
		offKeys = nav.handleKeys(onKey);
		if (native) {
			offNative = native.onState(onNativeState);
			document.documentElement.classList.add('wc-native-video');
		}
		document.addEventListener('visibilitychange', onHide);
		window.addEventListener('pagehide', onPageHide);
	});
	$effect(() => {
		const v = id;
		if (v && (video || native)) untrack(() => {
			void teardown().then(async () => {
				if (native) return void loadNative(v);
				if (externalWanted() && await loadExternal(v)) return;
				await load(v);
			});
		});
	});
	onDestroy(() => {
		loadSeq++;
		clearInterval(extTimer);
		offKeys?.();
		offNative?.();
		document.documentElement.classList.remove('wc-native-video');
		clearTimeout(hideTimer);
		clearInterval(nextTimer);
		clearInterval(infoTimer);
		document.removeEventListener('visibilitychange', onHide);
		window.removeEventListener('pagehide', onPageHide);
		void teardown(); // reports the stop with the cast grant still set
		setCastGrant(null);
	});

	const title = $derived(info?.item.type === 'Episode'
		? `${info.item.series_name} · S${info.item.season ?? '?'}E${info.item.episode ?? '?'} · ${info.item.name}`
		: info?.item.name ?? '');
	const methodLabel = (m?: string | null) => (m === 'DirectPlay' ? 'Direct play' : m === 'DirectStream' ? 'Direct stream (remux)' : m === 'Transcode' ? 'Transcoding' : m ?? '…');
</script>

<svelte:head><title>{info?.item.name ?? 'Playing'} · The Marquee</title></svelte:head>

<!-- svelte-ignore a11y_no_static_element_interactions -->
<div class="player" class:hide={!controls && !menu && !paused} class:external={!!ext} class:native={!!native} onpointermove={poke}>
	{#if native}
		<!-- svelte-ignore a11y_click_events_have_key_events -->
		<div class="native-surface" onclick={togglePlay}></div>
	{:else}
	<video
		bind:this={video}
		bind:paused
		bind:currentTime={current}
		playsinline
		onclick={togglePlay}
		onwaiting={() => (buffering = true)}
		onplaying={() => (buffering = false)}
		onpause={report}
		onended={onEnded}
		ondurationchange={() => { if (video && isFinite(video.duration) && video.duration > 0 && !duration) duration = video.duration; }}
	>
		{#each info?.subtitles.filter((s) => s.url && !s.burned) ?? [] as s (s.index)}
			<track id="jf-sub-{s.index}" kind="subtitles" src={s.url} srclang={s.lang ?? undefined} label={s.label} onload={applyText} />
		{/each}
	</video>
	{/if}

	{#if loading || buffering}<div class="spin" aria-label="Loading"></div>{/if}

	{#if ext}
		<div class="ext">
			<p class="where">Playing in mpv</p>
			<h1>{ext.title || title}</h1>
			<div class="bar"><i style:width="{duration ? (current / duration) * 100 : 0}%"></i></div>
			<p class="time">{ext.state === 'starting' ? 'Starting…' : ext.paused ? 'Paused' : ''} {fmtTime(current)} / {fmtTime(duration)}</p>
			<div class="row">
				<button class="btn primary" use:focusable={{ group: 'jf-ext', autofocus: true, onSelect: () => void mpv.stop() }}>Stop</button>
				<button class="btn" use:focusable={{ group: 'jf-ext', onSelect: () => void playHere() }}>Play in this window instead</button>
			</div>
		</div>
	{/if}

	{#if failed}
		<div class="fail" use:navScope={{ onBack: exit }}>
			<p>{failed}</p>
			<div class="row">
				<button class="btn primary" use:focusable={{ autofocus: true, onSelect: () => load(id) }}>Try again</button>
				{#if quality === 0}<button class="btn" use:focusable={{ onSelect: () => pickQuality(3) }}>Try a lower quality</button>{/if}
				<button class="btn" use:focusable={{ onSelect: exit }}>Go back</button>
			</div>
		</div>
	{/if}

	{#if upNext != null && info?.next}
		<div class="upnext">
			<span>Next: <strong>{info.next.name}</strong> in {upNext}s</span>
			<button class="btn primary" use:focusable={{ group: 'jf-next', autofocus: true, onSelect: playNext }}>Play now</button>
			<button class="btn" use:focusable={{ group: 'jf-next', onSelect: () => { upNext = null; clearInterval(nextTimer); } }}>Cancel</button>
		</div>
	{/if}

	<div class="top">
		<button class="btn icon round" aria-label="Back" use:focusable={{ group: 'jf-top', scroll: 'none', onSelect: exit }}><Icon name="back" /></button>
		<h1>{title}</h1>
	</div>

	<div class="bottom">
		<div id="jf-seek" class="bar" role="slider" tabindex="0" aria-label="Seek" aria-valuemin={0} aria-valuemax={Math.round(duration)} aria-valuenow={Math.round(current)}
			onpointerdown={onBarPointer} use:focusable={{ group: 'jf-bar', autofocus: true, scroll: 'none', onKey: seekKey }}>
			<i style:width="{duration ? (current / duration) * 100 : 0}%"></i>
		</div>
		<div class="btns">
			<button class="btn icon round big" aria-label={paused ? 'Play' : 'Pause'} use:focusable={{ group: 'jf-btns', scroll: 'none', onSelect: togglePlay }}><Icon name={paused ? 'play' : 'pause'} /></button>
			<button class="btn icon round" aria-label="Back 10 seconds" use:focusable={{ group: 'jf-btns', scroll: 'none', onSelect: () => seekBy(-10) }}><Icon name="rewind" /></button>
			<button class="btn icon round" aria-label="Forward 10 seconds" use:focusable={{ group: 'jf-btns', scroll: 'none', onSelect: () => seekBy(10) }}><Icon name="forward" /></button>
			{#if info?.next}<button class="btn icon round" aria-label="Next episode" use:focusable={{ group: 'jf-btns', scroll: 'none', onSelect: playNext }}><Icon name="next" /></button>{/if}
			<span class="time">{fmtTime(current)} / {fmtTime(duration)}</span>
			<span class="spacer"></span>
			{#if (info?.audio.length ?? 0) > 1}
				<button class="btn" use:focusable={{ group: 'jf-btns', scroll: 'none', onSelect: () => (menu = 'audio') }}>Audio</button>
			{/if}
			{#if info?.subtitles.length}
				<button class="btn icon round" aria-label="Subtitles" use:focusable={{ group: 'jf-btns', scroll: 'none', onSelect: () => (menu = 'subs') }}><Icon name="cc" /></button>
			{/if}
			{#if !native}<button class="btn icon round" aria-label="Quality" use:focusable={{ group: 'jf-btns', scroll: 'none', onSelect: () => (menu = 'quality') }}><Icon name="quality" /></button>{/if}
			<button class="btn icon round" aria-label="Playback info" use:focusable={{ group: 'jf-btns', scroll: 'none', onSelect: () => (menu = 'info') }}><Icon name="info" /></button>
			<button class="btn" use:focusable={{ group: 'jf-btns', scroll: 'none', onSelect: playOn }}>Play on…</button>
		</div>
	</div>

	{#if menu}
		<div class="menu" role="dialog" aria-label="Player options" use:navScope={{ onBack: () => (menu = null) }}>
			{#if menu === 'audio' && info}
				<h2>Audio</h2>
				{#each info.audio as a (a.index)}
					<button class="opt" class:on={a.index === info.audio_index} use:focusable={{ group: 'jf-menu', autofocus: a.index === info.audio_index, onSelect: () => reload({ audio: a.index }) }}>{a.label}</button>
				{/each}
			{:else if menu === 'subs' && info}
				<h2>Subtitles</h2>
				<button class="opt" class:on={textIndex == null && !info.subtitles.find((s) => s.index === info?.subtitle_index)?.burned} use:focusable={{ group: 'jf-menu', autofocus: true, onSelect: () => pickSub(-1) }}>Off</button>
				{#each info.subtitles as s (s.index)}
					<button class="opt" class:on={s.index === textIndex || (s.burned && s.index === info.subtitle_index)}
						use:focusable={{ group: 'jf-menu', onSelect: () => pickSub(s.index) }}>{s.label}{s.forced ? ' (forced)' : ''}{s.burned ? ' · burned in' : ''}</button>
				{/each}
			{:else if menu === 'quality'}
				<h2>Quality</h2>
				{#each QUALITIES as q, i}
					<button class="opt" class:on={i === quality} use:focusable={{ group: 'jf-menu', autofocus: i === quality, onSelect: () => pickQuality(i) }}>
						{q.label}{i === 0 ? ' (direct play when possible)' : ' · transcode'}
					</button>
				{/each}
			{:else if menu === 'info' && info}
				<h2>Playback</h2>
				<dl>
					<dt>Method</dt><dd>{methodLabel(serverInfo?.method ?? info.method)}</dd>
					{#if native && nat}
						<dt>Decoding</dt><dd>{nat.hwdec ? `Graphics card (${nat.hwdec})` : 'Processor'}</dd>
						{#if nat.video}<dt>Video</dt><dd>{nat.video}{nat.fps ? ` · ${Math.round(nat.fps * 100) / 100} fps` : ''}</dd>{/if}
						{#if nat.audio}<dt>Audio</dt><dd>{nat.audio}</dd>{/if}
					{/if}
					{#if serverInfo?.transcode}
						{@const t = serverInfo.transcode}
						<dt>Hardware</dt><dd>{t.video_direct ? 'Not needed (video copied)' : t.hardware ? t.hardware.toUpperCase() : 'None (software encoding)'}</dd>
						<dt>Video</dt><dd>{t.video_direct ? 'copy' : t.video_codec}{t.width && t.height ? ` · ${t.width}×${t.height}` : ''}</dd>
						<dt>Audio</dt><dd>{t.audio_direct ? 'copy' : t.audio_codec}</dd>
						{#if t.framerate}<dt>Encoder</dt><dd>{Math.round(t.framerate)} fps{t.progress != null ? ` · ${Math.round(t.progress)}% ready` : ''}</dd>{/if}
						{#if t.bitrate}<dt>Bitrate</dt><dd>{(t.bitrate / 1e6).toFixed(1)} Mbps</dd>{/if}
						{#if t.reasons.length}<dt>Why</dt><dd>{t.reasons.join(', ')}</dd>{/if}
					{:else if info.transcode_reasons.length}
						<dt>Why</dt><dd>{info.transcode_reasons.join(', ')}</dd>
					{/if}
				</dl>
			{/if}
			<button class="btn" use:focusable={{ group: 'jf-menu-close', onSelect: () => (menu = null) }}>Close</button>
		</div>
	{/if}
</div>

<style>
	.player { position: fixed; inset: 0; z-index: 50; background: #000; color: #fff; }
	video { width: 100%; height: 100%; object-fit: contain; }
	.player.hide { cursor: none; }
	/* The projector app draws the film under the page: everything but the player is see-through and hidden. */
	.player.native { background: transparent; }
	.native-surface { position: absolute; inset: 0; }
	:global(html.wc-native-video), :global(html.wc-native-video body) { background: transparent !important; }
	:global(html.wc-native-video body) { visibility: hidden; }
	:global(html.wc-native-video .player) { visibility: visible; }
	.player.external video, .player.external .top, .player.external .bottom { display: none; }
	.ext { position: absolute; inset: 0; display: grid; place-content: center; gap: 1rem; padding: 2rem; text-align: center; max-width: 48rem; margin: auto; }
	.ext h1 { margin: 0; font-size: var(--fs-xl, 2rem); }
	.ext .where { margin: 0; color: #fffa; text-transform: uppercase; letter-spacing: 0.08em; font-size: var(--fs-sm); }
	.ext .row { justify-content: center; }
	.player.hide .top, .player.hide .bottom { opacity: 0; pointer-events: none; }
	.top, .bottom { position: absolute; left: 0; right: 0; padding: 1rem var(--gutter, 1.5rem); transition: opacity var(--dur-calm) var(--ease-calm); }
	.top { top: 0; display: flex; gap: 1rem; align-items: center; background: linear-gradient(#000c, transparent); }
	.top h1 { margin: 0; font-size: var(--fs-lg); font-weight: 600; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
	.bottom { bottom: 0; display: grid; gap: 0.8rem; background: linear-gradient(transparent, #000d); }
	.bar { height: 0.45rem; background: #fff3; border-radius: 1rem; cursor: pointer; }
	.bar:focus-visible { outline: 3px solid var(--accent); outline-offset: 4px; }
	.bar i { display: block; height: 100%; background: var(--accent); border-radius: 1rem; }
	.btns { display: flex; align-items: center; gap: 0.6rem; flex-wrap: wrap; }
	.time { font-variant-numeric: tabular-nums; }
	.spacer { flex: 1; }
	.spin {
		position: absolute; top: 50%; left: 50%; width: 3rem; height: 3rem; margin: -1.5rem; border-radius: 50%;
		border: 4px solid #fff3; border-top-color: var(--accent); animation: spin 0.9s linear infinite; pointer-events: none;
	}
	@keyframes spin { to { transform: rotate(360deg); } }
	.fail, .upnext {
		position: absolute; left: 50%; transform: translateX(-50%); background: #000d; border-radius: var(--r-md);
		padding: 1.2rem 1.5rem; display: grid; gap: 0.8rem; max-width: min(36rem, 90vw);
	}
	.fail { top: 40%; }
	.upnext { bottom: 8rem; display: flex; align-items: center; gap: 1rem; flex-wrap: wrap; }
	.row { display: flex; gap: 0.6rem; flex-wrap: wrap; }
	.menu {
		position: absolute; right: var(--gutter, 1.5rem); bottom: 7rem; width: min(24rem, 90vw); max-height: 70vh; overflow: auto;
		background: #111e; border-radius: var(--r-md); padding: 1rem; display: grid; gap: 0.4rem;
	}
	.menu h2 { margin: 0 0 0.4rem; font-size: var(--fs-md); }
	.opt { text-align: left; padding: 0.6rem 0.8rem; border-radius: 0.6rem; background: transparent; color: inherit; border: 1px solid transparent; cursor: pointer; }
	.opt.on { border-color: var(--accent); }
	.opt.on::before { content: '✓ '; }
	.opt:focus-visible, .opt:hover { background: #fff2; }
	dl { display: grid; grid-template-columns: auto 1fr; gap: 0.3rem 1rem; margin: 0 0 0.6rem; }
	dt { color: #fffa; }
	dd { margin: 0; }
</style>
