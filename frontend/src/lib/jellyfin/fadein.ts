/** Fades a poster in once it has decoded, instead of popping in line by line. */
export function fadein(img: HTMLImageElement) {
	const done = () => img.classList.add('in');
	if (img.complete && img.naturalWidth) done();
	else {
		img.addEventListener('load', () => (img.decode ? img.decode().catch(() => {}).then(done) : done()), { once: true });
		img.addEventListener('error', done, { once: true });
	}
}
