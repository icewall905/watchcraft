package org.watchcraft.android.player

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.view.Display
import androidx.core.content.ContextCompat
import org.watchcraft.android.model.JfCaps

/**
 * What this device's own player can decode, for `POST /api/jellyfin/items/{id}/play`.
 *
 * The web player asks the browser (`deviceCaps()` in `jellyfin/api.ts`); here the answer comes from the codecs the
 * device actually has. Getting it right is what decides between a direct play and a transcode on the server, so a
 * codec only counts when a hardware decoder exists for it: a software HEVC decoder on a TV stick plays 4K at a
 * few frames a second.
 */
object JellyfinCaps {
    fun of(context: Context): JfCaps {
        val decoders = runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos }
            .getOrDefault(emptyArray())
            .filter { !it.isEncoder }
        fun hardware(mime: String) = decoders.firstOrNull { info ->
            info.supportedTypes.any { it.equals(mime, ignoreCase = true) } && isHardware(info)
        }
        fun any(mime: String) = decoders.any { info -> info.supportedTypes.any { it.equals(mime, ignoreCase = true) } }

        val hevc = hardware(MediaFormat.MIMETYPE_VIDEO_HEVC)
        val uhd = hevc?.let { supports(it, MediaFormat.MIMETYPE_VIDEO_HEVC, 3840, 2160) } == true
        val display = ContextCompat.getDisplayOrDefault(context)
        return JfCaps(
            hevc = hevc != null,
            av1 = hardware(MediaFormat.MIMETYPE_VIDEO_AV1) != null,
            vp9 = hardware(MediaFormat.MIMETYPE_VIDEO_VP9) != null,
            ac3 = any(MediaFormat.MIMETYPE_AUDIO_AC3) || any(MediaFormat.MIMETYPE_AUDIO_EAC3),
            surround = false,
            hdr = hdr(display),
            // A 4K source plays directly when the decoder takes it, even on a 1080p output: the TV scales it, which
            // costs nothing, where a server transcode costs the server's encoder and the picture's quality.
            max_height = if (uhd) 2160 else 1080,
            native = true,
        )
    }

    private fun isHardware(info: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.isHardwareAccelerated
        } else {
            !info.name.startsWith("OMX.google.") && !info.name.startsWith("c2.android.")
        }

    private fun supports(info: MediaCodecInfo, mime: String, width: Int, height: Int): Boolean =
        runCatching { info.getCapabilitiesForType(mime).videoCapabilities?.isSizeSupported(width, height) == true }
            .getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun hdr(display: Display): Boolean =
        runCatching { display.hdrCapabilities?.supportedHdrTypes?.isNotEmpty() == true }.getOrDefault(false)
}
