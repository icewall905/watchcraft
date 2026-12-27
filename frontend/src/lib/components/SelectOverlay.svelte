<script lang="ts">
	import { selectMenu } from '$lib/nav';
	import OptionsDialog from './form/OptionsDialog.svelte';
</script>

{#if selectMenu.target}
	<OptionsDialog title={selectMenu.label} options={selectMenu.options} onPick={(i) => selectMenu.pick(i)} onClose={() => selectMenu.close()} />
{/if}
