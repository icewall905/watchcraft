// hub-player: gives The Hub's page `window.wcNative`, the mpv under it (see hub-player and The Marquee's play page).
(() => {
	const hub = new RegExp(__HUB_ORIGINS__); // filled in by hub-player from WC_MPV_ORIGINS
	if (window.top !== window || !hub.test(location.origin) || !window.qt?.webChannelTransport || typeof QWebChannel !== 'function') return;
	// A TV app: a fresh profile starts in TV mode (remote keys); the user can still switch in Settings.
	try { if (!localStorage.getItem('wc.deviceMode')) localStorage.setItem('wc.deviceMode', 'tv'); } catch { /* storage off */ }
	const listeners = new Set();
	let last = null;
	const ready = new Promise((resolve) => {
		new QWebChannel(qt.webChannelTransport, (ch) => {
			const p = ch.objects.hubPlayer;
			p.state.connect((s) => { last = s; for (const f of listeners) f(s); });
			resolve(p);
		});
	});
	const call = (name, ...args) => ready.then((p) => new Promise((res) => p[name](...args, res)));
	window.wcNative = Object.freeze({
		version: 1,
		load: (o) => call('load', o),
		pause: (paused) => call('setPaused', !!paused),
		seek: (t) => call('seek', Number(t) || 0),
		setAudio: (aid) => call('setAudio', aid | 0),
		setSub: (v) => call('setSub', v),
		stop: () => call('stop'),
		onState: (f) => { listeners.add(f); if (last) f(last); return () => listeners.delete(f); }
	});
})();
