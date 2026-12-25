<script lang="ts">
	import type { Snippet } from 'svelte';
	import { onMount } from 'svelte';
	import { focusable } from '$lib/nav';
	import { deviceMode } from '$lib/stores/deviceMode.svelte';

	interface Props {
		title: string;
		emoji?: string;
		color?: string;
		badge?: string;
		href?: string;
		children: Snippet;
		aside?: Snippet;
	}
	let { title, emoji, color, badge, href, children, aside }: Props = $props();

	// A plain mouse wheel cannot scroll sideways and the scrollbar is hidden, so a mouse needs arrows.
	let scroller = $state<HTMLDivElement | null>(null);
	let canLeft = $state(false);
	let canRight = $state(false);

	function measure() {
		if (!scroller) return;
		canLeft = scroller.scrollLeft > 4;
		canRight = scroller.scrollLeft + scroller.clientWidth < scroller.scrollWidth - 4;
	}

	function page(dir: 1 | -1) {
		if (!scroller) return;
		const still = matchMedia('(prefers-reduced-motion: reduce)').matches;
		scroller.scrollBy({ left: dir * scroller.clientWidth * 0.8, behavior: still ? 'auto' : 'smooth' });
	}

	onMount(() => {
		const el = scroller!;
		const resize = new ResizeObserver(measure);
		resize.observe(el);
		const cards = new MutationObserver(measure);
		cards.observe(el, { childList: true });
		measure();
		return () => { resize.disconnect(); cards.disconnect(); };
	});
</script>

<section class="row" style:--cat={color ?? 'var(--ai)'}>
	<header>
		<h2>
			{#if href}
				<a class="t" href={href} use:focusable={{ group: `head-${href}`, id: `head-${href}` }}>
					{#if emoji}<span class="emo">{emoji}</span>{/if}
					<span>{title}</span>
				</a>
			{:else}
				{#if emoji}<span class="emo">{emoji}</span>{/if}
				<span>{title}</span>
			{/if}
		</h2>
		{#if badge}<span class="badge">{badge}</span>{/if}
		<span class="spacer"></span>
		{#if aside}{@render aside()}{/if}
	</header>
	<div class="strip" class:remote={deviceMode.remote}>
		<div class="scroller" data-nav-row bind:this={scroller} onscroll={measure}>
			{@render children()}
		</div>
		<!-- Mouse only: the remote and Tab already scroll by moving focus. -->
		{#if canLeft}<button type="button" class="arrow left" tabindex="-1" aria-label="Scroll {title} left" onclick={() => page(-1)}>‹</button>{/if}
		{#if canRight}<button type="button" class="arrow right" tabindex="-1" aria-label="Scroll {title} right" onclick={() => page(1)}>›</button>{/if}
	</div>
</section>

<style>
	.row {
		display: grid;
		gap: 0.6rem;
		margin-top: clamp(1.25rem, 2.2vw, 2.6rem);
	}
	header {
		display: flex;
		align-items: center;
		gap: 0.8rem;
		padding: 0 var(--gutter);
	}
	h2 {
		display: flex;
		align-items: center;
		gap: 0.6rem;
	}
	h2 .t {
		display: flex;
		align-items: center;
		gap: 0.6rem;
		color: inherit;
		text-decoration: none;
	}
	h2 .t:hover span:not(.emo) {
		text-decoration: underline;
		text-decoration-color: var(--cat);
		text-underline-offset: 0.35rem;
	}
	h2::before {
		content: '';
		width: 0.3rem;
		height: 1.1em;
		border-radius: 1rem;
		background: var(--cat);
		box-shadow: 0 0 14px var(--cat);
	}
	.emo {
		font-size: 0.95em;
	}
	.badge {
		font-size: 0.78rem;
		font-weight: 650;
		padding: 0.2rem 0.65rem;
		border-radius: var(--r-pill);
		color: color-mix(in srgb, var(--cat) 60%, white);
		background: color-mix(in srgb, var(--cat) 16%, transparent);
		border: 1px solid color-mix(in srgb, var(--cat) 40%, transparent);
	}
	.strip {
		position: relative;
		min-width: 0;
		margin: -0.6rem 0 -1rem;
	}
	.arrow {
		position: absolute;
		z-index: 6;
		top: 50%;
		translate: 0 -50%;
		display: grid;
		place-items: center;
		width: 3rem;
		height: 3rem;
		padding: 0 0 0.25rem;
		border: 1px solid var(--line);
		border-radius: 50%;
		background: var(--bg-1);
		color: inherit;
		font-size: 2rem;
		line-height: 1;
		cursor: pointer;
		box-shadow: 0 4px 18px rgba(0, 0, 0, 0.5);
	}
	.arrow:hover {
		border-color: var(--cat);
	}
	.arrow.left {
		left: 0.6rem;
	}
	.arrow.right {
		right: 0.6rem;
	}
	/* With a remote the arrows only appear once a mouse is over the row; touch swipes instead. */
	.strip.remote:not(:hover) .arrow {
		display: none;
	}
	@media (hover: none) {
		.arrow {
			display: none;
		}
	}
	.scroller {
		display: flex;
		gap: clamp(0.9rem, 1.3vw, 1.6rem);
		overflow-x: auto;
		overflow-y: visible;
		padding: 1.1rem var(--gutter) 1.6rem;
		scroll-padding: 0 var(--gutter);
		scrollbar-width: none;
		overscroll-behavior-x: contain;
	}
	.scroller::-webkit-scrollbar {
		display: none;
	}
</style>
