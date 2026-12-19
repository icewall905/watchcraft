// The projector app (scripts/projector/hub-player): The Hub's page drawn over mpv. The app injects
// `window.wcNative` on The Hub's origins only; The Marquee's player then drives mpv and keeps its own controls.

export type NativeState = {
	active: boolean; position: number; duration: number; paused: boolean; buffering: boolean;
	ended: boolean; error: string; hwdec: string; video: string; audio: string; fps: number;
};
export type NativeLoad = {
	url: string; title: string; start: number; aid?: number; sid?: number | 'no';
	subs?: { url: string; title: string; lang: string; select: boolean }[]; framerate?: number | null;
	/** Open with FFmpeg's demuxer (files with a stray one-frame video track). */
	lavf?: boolean;
};
export type NativePlayer = {
	version: number;
	load(o: NativeLoad): Promise<{ ok: boolean; error?: string }>;
	pause(paused: boolean): Promise<void>;
	seek(t: number): Promise<void>;
	setAudio(aid: number): Promise<void>;
	/** 'no', mpv's in-file subtitle number, or the URL of a subtitle file passed to load(). */
	setSub(v: number | 'no' | string): Promise<void>;
	stop(): Promise<void>;
	onState(f: (s: NativeState) => void): () => void;
};

export function nativePlayer(): NativePlayer | null {
	const n = typeof window !== 'undefined' ? (window as unknown as { wcNative?: NativePlayer }).wcNative : undefined;
	return n && typeof n.load === 'function' ? n : null;
}
