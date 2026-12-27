<script lang="ts">
	import { focusable } from '$lib/nav';
	import Modal from '../Modal.svelte';

	interface Props {
		title: string;
		options: { label: string; hint?: string; selected?: boolean; disabled?: boolean }[];
		onPick: (index: number) => void;
		onClose: () => void;
	}
	let { title, options, onPick, onClose }: Props = $props();
</script>

<Modal {title} size="sm" portal {onClose}>
	<div class="opts" role="listbox" aria-label={title}>
		{#each options as o, i}
			<button
				type="button"
				class="opt"
				role="option"
				aria-selected={!!o.selected}
				class:sel={o.selected}
				disabled={o.disabled}
				use:focusable={{ autofocus: o.selected, onSelect: () => onPick(i) }}
			>
				<span>{o.label}</span>
				{#if o.hint}<span class="hint">{o.hint}</span>{/if}
			</button>
		{/each}
	</div>
</Modal>

<style>
	.opts {
		display: grid;
		gap: 0.4rem;
	}
	.opt {
		--focus-scale: 1.03;
		display: grid;
		text-align: left;
		gap: 0.1rem;
		padding: 0.75rem 1rem;
		border-radius: var(--r-md);
		border: 1px solid var(--line);
		background: rgba(255, 255, 255, 0.04);
		cursor: pointer;
		font-weight: 600;
	}
	.opt.sel {
		border-color: var(--accent);
	}
	.opt:hover {
		background: rgba(255, 255, 255, 0.09);
	}
	.opt:disabled {
		opacity: 0.5;
		cursor: default;
	}
	.hint {
		font-size: 0.8rem;
		color: var(--faint);
	}
</style>
