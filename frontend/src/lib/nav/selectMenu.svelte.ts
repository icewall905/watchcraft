// A browser's own <select> menu cannot be opened or driven by a remote, so OK on one opens the app's option
// list instead (SelectOverlay renders it while `target` is set).
import { nav } from './engine';

function labelOf(el: HTMLSelectElement): string {
	const own = el.getAttribute('aria-label');
	if (own) return own;
	const label = el.labels?.[0]?.cloneNode(true) as HTMLElement | undefined;
	label?.querySelectorAll('select').forEach((s) => s.remove());
	return label?.textContent?.trim() || 'Choose';
}

class SelectMenu {
	target = $state.raw<HTMLSelectElement | null>(null);
	label = $state('');
	options = $state.raw<{ option: HTMLOptionElement; value: string; label: string; selected: boolean; disabled: boolean }[]>([]);

	open(el: HTMLSelectElement) {
		this.label = labelOf(el);
		this.options = [...el.options]
			.filter((o) => !o.hidden)
			.map((o) => ({ option: o, value: o.value, label: o.label.trim(), selected: o.selected, disabled: o.disabled }));
		this.target = el;
	}

	pick(i: number) {
		const el = this.target;
		const { option, value } = this.options[i];
		this.close();
		if (!el) return;
		// The page may have redrawn its options while the list was open.
		const index = option.isConnected ? option.index : [...el.options].findIndex((o) => o.value === value);
		if (index < 0 || index === el.selectedIndex) return;
		el.selectedIndex = index;
		el.dispatchEvent(new Event('input', { bubbles: true }));
		el.dispatchEvent(new Event('change', { bubbles: true }));
	}

	close() {
		this.target = null;
	}
}

export const selectMenu = new SelectMenu();
nav.selectOpener = (el) => selectMenu.open(el);
