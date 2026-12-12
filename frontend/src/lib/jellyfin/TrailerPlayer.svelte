<script lang="ts">
	import { onMount, tick } from 'svelte';
	import { focusable, navScope } from '$lib/nav';
	import Icon from '$lib/components/Icon.svelte';
	import { jellyfin, type TrailerState } from './api';

	// The trailer is fetched to the server when the film's page opens; this waits for the copy and
	// plays it here, so nothing opens YouTube in another tab (no ads, no player to escape).
	let { videoId, name, onClose }: { videoId: string; name: string; onClose: () => void } = $props();

	let status = $state<TrailerState>({ status: 'none', progress: 0, error: '', url: '' });
	let failed = $state('');
	let needsPlay = $state(false);
	let video = $state<HTMLVideoElement | null>(null);

	let stopped = false;
	let timer: ReturnType<typeof setTimeout> | undefined;

	async function play() {
		await tick();
		// Browsers block sound once the click gesture has lapsed: offer a button instead of muting.
		needsPlay = await Promise.resolve(video?.play()).then(() => false).catch(() => true);
	}

	async function wait() {
		clearTimeout(timer);
		try {
			const st = await jellyfin.trailerState(videoId);
			if (stopped) return;
			status = st;
			if (st.status === 'ready') return void play();
			if (st.status === 'error') { failed = st.error || 'The trailer could not be downloaded.'; return; }
			if (st.status === 'none') { failed = 'This trailer is not available.'; return; }
			failed = '';
			timer = setTimeout(() => void wait(), 1000);
		} catch (e) {
			if (!stopped) failed = (e as Error).message || 'The trailer is unavailable.';
		}
	}

	onMount(() => {
		void wait();
		return () => {
			stopped = true;
			clearTimeout(timer);
		};
	});

	async function again() {
		failed = '';
		status = { status: 'queued', progress: 0, error: '', url: '' };
		try {
			await jellyfin.trailerRetry(videoId);
			await wait();
		} catch (e) {
			failed = (e as Error).message || 'The trailer could not be downloaded.';
		}
	}
</script>

<div class="scrim" role="dialog" aria-modal="true" aria-label="{name} trailer" use:navScope={{ onBack: onClose }}>
	<div class="stage">
		{#if status.status === 'ready'}
			<!-- svelte-ignore a11y_media_has_caption: studio trailers ship without caption tracks -->
			<video bind:this={video} src={status.url} controls playsinline preload="auto" onplay={() => (needsPlay = false)}></video>
			{#if needsPlay}
				<button class="btn primary resume" use:focusable={{ autofocus: true, group: 'tr-acts', onSelect: () => void play() }}>
					<Icon name="play" /> Play trailer
				</button>
			{/if}
		{:else if failed}
			<p class="note" role="alert">{failed}</p>
			<button class="btn primary" use:focusable={{ autofocus: true, group: 'tr-acts', onSelect: again }}>Try again</button>
		{:else}
			<p class="note" role="status">
				Preparing the trailer{status.progress ? ` · ${Math.round(status.progress * 100)}%` : ''}…
			</p>
			<p class="small muted">Downloading the full-quality version so it plays here without ads.</p>
		{/if}
		<button class="btn ghost close" use:focusable={{ group: 'tr-acts', onSelect: onClose }} aria-label="Close trailer">
			<Icon name="x" />
		</button>
	</div>
</div>

<style>
	.scrim {
		position: fixed; inset: 0; z-index: 520; display: grid; place-items: center; gap: 1rem;
		padding: clamp(0.75rem, 3vw, 2.5rem); background: rgba(2, 2, 8, 0.92); animation: fade 0.2s var(--ease);
	}
	.stage { position: relative; display: grid; place-items: center; gap: 0.8rem; width: min(100%, 1400px); }
	video { width: 100%; aspect-ratio: 16 / 9; max-height: 82vh; background: #000; border-radius: var(--r-md); }
	.note { margin: 0; text-align: center; }
	.stage > .btn { justify-self: center; }
	.resume { position: absolute; inset: 50% auto auto 50%; transform: translate(-50%, -50%); }
	.close { position: absolute; top: -0.25rem; right: -0.25rem; }
	@media (max-width: 640px) { .close { top: 0.25rem; right: 0.25rem; } }
</style>
