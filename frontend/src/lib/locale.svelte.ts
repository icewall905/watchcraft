// Display locale for the active profile (profile prefs.locale, Settings → Appearance → Language and region).
// Danish ('da-DK') formats dates, times, numbers and durations the Danish way and makes The Marquee show
// Danish metadata and Medierådet age ratings (backend/bt/jellyfin/locale.py). The app's own UI text stays
// English: there is no translation mechanism.
//
// Every `toLocale…String()` call in the app passes no locale (or `[]`), meaning "the browser's". While a
// profile chooses Danish, that default becomes da-DK, so existing call sites follow without each one
// importing this module. Calls that name a locale explicitly are left alone.
export const DANISH = 'da-DK';
export type DisplayLocale = '' | typeof DANISH;

export const displayLocale = $state<{ tag: DisplayLocale }>({ tag: '' });

/** The locale to hand to Intl APIs: da-DK while Danish is on, otherwise undefined (the browser's). */
export const uiLocale = (): string | undefined => displayLocale.tag || undefined;
export const isDanish = () => displayLocale.tag === DANISH;

type LocaleArg = string | string[] | undefined;
const resolve = (l: LocaleArg): LocaleArg =>
	displayLocale.tag && (l === undefined || (Array.isArray(l) && l.length === 0)) ? displayLocale.tag : l;

let installed = false;
function install() {
	if (installed) return;
	installed = true;
	const wrap = <T extends object>(proto: T, name: keyof T) => {
		const original = proto[name] as unknown as (this: unknown, l?: LocaleArg, o?: object) => string;
		Object.defineProperty(proto, name, {
			configurable: true, writable: true,
			value: function (this: unknown, l?: LocaleArg, o?: object) { return original.call(this, resolve(l), o); }
		});
	};
	wrap(Date.prototype, 'toLocaleString');
	wrap(Date.prototype, 'toLocaleDateString');
	wrap(Date.prototype, 'toLocaleTimeString');
	wrap(Number.prototype, 'toLocaleString');
}

/** Apply the active profile's preference (called from the root layout). */
export function setDisplayLocale(value: unknown) {
	const tag: DisplayLocale = value === DANISH ? DANISH : '';
	if (tag) install();
	displayLocale.tag = tag;
	if (typeof document !== 'undefined') document.documentElement.lang = tag ? 'da' : 'en';
}

/** A calendar date from an ISO day ('2022-03-10'): unchanged by default, '10. marts 2022' in Danish. */
export function fmtDay(iso: string | null | undefined): string {
	if (!iso) return '';
	if (!isDanish()) return iso;
	const d = new Date(`${iso.slice(0, 10)}T12:00:00`);
	return Number.isNaN(d.getTime()) ? iso : d.toLocaleDateString(DANISH, { day: 'numeric', month: 'long', year: 'numeric' });
}

/** Minutes as '1 h 30 min' ('1 t. 30 min.' in Danish). */
export function fmtMinutes(total: number): string {
	if (!total) return '';
	const h = Math.floor(total / 60), m = total % 60;
	if (isDanish()) return h ? `${h} t. ${m} min.` : `${m} min.`;
	return h ? `${h} h ${m} min` : `${m} min`;
}

export type DkRating = { label: string; estimated: boolean } | null | undefined;

/** The age rating to show: Medierådet's (A, 7, 11, 15) in Danish when known, else the library's own. */
export function ratingText(official: string | null | undefined, dk: DkRating): string {
	if (isDanish() && dk) return dk.estimated ? `≈ ${dk.label}` : dk.label;
	return official ?? '';
}

/** Longer form for a Details list: says where an estimate came from. */
export function ratingDetail(official: string | null | undefined, dk: DkRating): string {
	if (isDanish() && dk) {
		return dk.estimated ? `${dk.label} (Medierådet estimate from ${official ?? 'another country'})` : `${dk.label} (Medierådet)`;
	}
	return official ?? '';
}
