<script lang="ts">
	import { focusable } from '$lib/nav';
	import { toast } from '$lib/stores/toast.svelte';
	import { forget, seerr, WANT_LABEL, type WantStatus } from './api';

	let { mediaType, tmdbId, status = $bindable('none'), seasons, group = 'd-acts', label }: {
		mediaType: 'movie' | 'tv'; tmdbId: number; status?: WantStatus; seasons?: number[]; group?: string; label?: string;
	} = $props();
	let busy = $state(false);
	const done = $derived(status === 'requested' || status === 'processing' || status === 'available');

	async function want() {
		if (busy || done) return;
		busy = true;
		try {
			const r = await seerr.want(mediaType, tmdbId, seasons);
			status = r.status;
			forget('seerr:');
			toast.success('Added to wanted. Jellyseerr will fetch it.');
		} catch { /* request() shows the error */ } finally {
			busy = false;
		}
	}
</script>

<button class="btn" class:primary={!done} disabled={busy} aria-disabled={done}
	use:focusable={{ group, onSelect: want }}>
	{busy ? 'Adding…' : done ? `★ ${WANT_LABEL[status]}` : `＋ ${label ?? 'Add to wanted'}`}
</button>
