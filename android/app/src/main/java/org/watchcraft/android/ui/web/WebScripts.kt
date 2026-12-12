package org.watchcraft.android.ui.web

import org.json.JSONObject

/**
 * Every piece of JavaScript the shell evaluates, in one place and byte-for-byte what v0.1.29 runs.
 *
 * The CSS and the TV-mode probe are tuned to what the server serves *today*: the CSS hides only the web
 * navigation the native shell duplicates, and the probe is what puts a D-pad-driven install into the TV
 * layout on a Hub that has never been opened on a TV. An "improvement" to either string is a visual
 * regression on somebody's television, so both are constants here and are asserted by
 * `WebScriptsTest` — the quoting (`JSONObject.quote`) is the runtime's, the strings are ours.
 */
internal object WebScripts {

    /**
     * `MainActivity.java:83-86`. No JavaScript interface is exposed to the page; this only removes the
     * duplicated web navigation and keeps the mobile input zoom behaviour.
     */
    const val SHELL_CSS =
        ".sidebar,.bar[aria-label=Primary],.menu-toggle{display:none!important}" +
            ".desktop{margin-left:0!important;padding-bottom:0!important}" +
            "html{font-size:16px!important}body{overscroll-behavior-y:contain}" +
            "input,textarea,select{font-size:max(16px,1em)}"

    /** `MainActivity.java:633-637`. Driven by a remote or a finger, never a pointer: every install is TV. */
    const val TV_MODE_PROBE =
        "(()=>{try{" +
            "if(localStorage.getItem('wc.deviceMode')==='tv')return 'kept';" +
            "localStorage.setItem('wc.deviceMode','tv');return 'applied';" +
            "}catch(e){return 'kept';}})()"

    /** `MainActivity.java:926`. True when the open page consumed Back itself (article, dialog, overlay). */
    const val BACK_PROBE =
        "(()=>typeof window.watchcraftBack==='function'&&window.watchcraftBack()===true)()"

    /** The `<style id="wc-android-shell">` injection, created once and then rewritten (`MainActivity.java:496`). */
    fun injectShellCss(): String =
        "(()=>{let s=document.getElementById('wc-android-shell');if(!s){s=document.createElement('style');" +
            "s.id='wc-android-shell';document.head.append(s)}s.textContent=" + JSONObject.quote(SHELL_CSS) + ";})()"

    /**
     * Tab navigation through a real anchor click, so SvelteKit keeps the session and the page shell instead
     * of reloading (`MainActivity.java:389-390`).
     */
    fun anchorNavigation(server: String, path: String): String =
        "(()=>{const a=document.createElement('a');a.href=" + JSONObject.quote(server + path) +
            ";a.hidden=true;document.body.append(a);a.click();a.remove();})()"

    /**
     * `MainActivity.java:857-859`: fetch a `blob:` URL the page owns and read it as a Base64 data URL. Returns
     * an empty string when the blob is over [MAX_EXPORT_BYTES] or the read fails.
     */
    fun exportFetch(url: String): String =
        "(async()=>{try{const b=await(await fetch(" + JSONObject.quote(url) + ")).blob();if(b.size>" +
            MAX_EXPORT_BYTES + ")return '';return await new Promise(r=>{let f=new FileReader();" +
            "f.onload=()=>r(f.result);f.onerror=()=>r('');f.readAsDataURL(b)})}catch(e){return ''}})()"

    /**
     * `evaluateJavascript` does not await promises, so the result is parked on a one-off window property and
     * polled for — no JavaScript bridge (`MainActivity.java:861-862`).
     */
    fun startExport(token: String, url: String): String =
        "window[" + JSONObject.quote(token) + "]=null;" + exportFetch(url) +
            ".then(v=>window[" + JSONObject.quote(token) + "]=v)"

    fun readExport(token: String): String = "window[" + JSONObject.quote(token) + "]"

    fun dropExport(token: String): String = "delete window[" + JSONObject.quote(token) + "]"

    /** 16 MB: the export cap, also passed to the page so oversized blobs are never transferred (`MAX_EXPORT_BYTES`). */
    const val MAX_EXPORT_BYTES: Int = 16 * 1024 * 1024

    /** `pollExport` waits 50 × 200 ms before giving up (`MainActivity.java:870`). */
    const val EXPORT_POLL_MS: Long = 200
    const val EXPORT_POLL_ATTEMPTS: Int = 50
}
