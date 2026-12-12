package org.watchcraft.android.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/**
 * The Hub's icon set: the same twenty-four glyphs as the Java `LineIcon` (`org/watchcraft/android/LineIcon.java`),
 * drawn with the same coordinates in the same 24 × 24 box, under the same names.
 *
 * [id] is the string the Java class switches on, so `LineIcon.Drawable` call sites and this enum line up
 * one-for-one (`"library"` is [LIBRARY], and its `"book"` alias resolves there through [byName]).
 *
 * ### Why a `Canvas` and not `ImageVector`s
 *
 * `LineIcon` is a stroked drawing — round caps and joins at 1.7 units on a 24-unit grid — and an
 * `ImageVector` would have to express it as filled outlines, which is where the two would drift apart. Drawing
 * the same primitives with the same numbers keeps the port honest and lets the stroke width scale with the
 * icon the way the Java `Canvas.scale` does it.
 *
 * ### What it costs
 *
 * An icon is static: its draw runs when the node is invalidated, not per frame. The only objects involved are
 * the shared [Stroke]s and the cached polylines in [GlyphPaths]; `Offset`, `Size` and `CornerRadius` are value
 * classes, so a draw allocates nothing.
 */
enum class HubGlyph(
    /** The name `LineIcon` switches on. */
    val id: String,
) {
    /** A television: the app's own mark. */
    TV("tv"),

    /** A calendar page: today's picks. */
    TODAY("today"),

    /** Books on a shelf; also the Java class's `"book"` alias. */
    LIBRARY("library"),

    /** A bell with its clapper. */
    BELL("bell"),

    /** A magnifier. */
    SEARCH("search"),

    /** Three dots. */
    MORE("more"),

    /** A right chevron. */
    ARROW("arrow"),

    /** A left chevron. */
    BACK("back"),

    /** A triangle. */
    PLAY("play"),

    /** A screen on a stand: the WebView fallback. */
    SCREEN("screen"),

    /** A tick. */
    CHECK("check"),

    /** Three lines with bullets. */
    LIST("list"),

    /** Quavers. */
    MUSIC("music"),

    /** A compass rose. */
    COMPASS("compass"),

    /** A globe. */
    GLOBE("globe"),

    /** A pulse. */
    ACTIVITY("activity"),

    /** A four-point star: the AI made this. */
    SPARK("spark"),

    /** A smiling face. */
    SMILE("smile"),

    /** A cog. */
    SETTINGS("settings"),

    /** Three linked nodes. */
    SHARE("share"),

    /** A circular arrow: refresh, retry. */
    REFRESH("refresh"),

    /** Two stacked racks: the server. */
    SERVER("server"),

    /** A zigzag: the curator's mark. */
    MARK("mark"),

    /** The Java class's `default:` branch — a page with three lines. Also what [byName] falls back to. */
    DOCUMENT("document"),
    ;

    companion object {
        /**
         * The glyph [name] names, or [DOCUMENT] — the Java class's `default:` branch — for anything else.
         *
         * `"book"` is not an enum entry because the Java class draws it as `library`; it is accepted here so a
         * screen ported from that class does not have to edit the name it passes.
         */
        fun byName(name: String): HubGlyph = when (name) {
            "book" -> LIBRARY
            else -> entries.firstOrNull { it.id == name } ?: DOCUMENT
        }
    }
}

/**
 * Draws [glyph] at [tint], filling the size this composable is given.
 *
 * `ui/common` sizes every icon explicitly (`Modifier.size(24.dp)` or a token); there is no default size,
 * because an icon that guesses is how two sizes of the same glyph end up on one screen.
 *
 * [contentDescription] is for an icon that is the only thing saying what a control does. An icon next to a
 * label passes `null`: the label is the description, and TalkBack would otherwise read both.
 */
@Composable
fun HubIcon(
    glyph: HubGlyph,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    contentDescription: String? = null,
) {
    Canvas(
        modifier = if (contentDescription == null) {
            modifier
        } else {
            modifier.semantics { this.contentDescription = contentDescription }
        },
    ) {
        val unit = minOf(size.width, size.height) / GLYPH_BOX
        translate(left = (size.width - unit * GLYPH_BOX) / 2f, top = (size.height - unit * GLYPH_BOX) / 2f) {
            scale(scaleX = unit, scaleY = unit, pivot = Offset.Zero) {
                paint(glyph, tint)
            }
        }
    }
}

/** The grid every glyph is drawn on, in the Java class's own units. */
private const val GLYPH_BOX = 24f

/** `LineIcon`'s stroke: `p.setStrokeWidth(1.7f)` with round caps and joins. */
private val GlyphStroke = Stroke(
    width = 1.7f,
    cap = StrokeCap.Round,
    join = StrokeJoin.Round,
)

/** `"mark"` thickens its own stroke to `2.7f` before drawing. */
private val MarkStroke = Stroke(
    width = 2.7f,
    cap = StrokeCap.Round,
    join = StrokeJoin.Round,
)

/**
 * One pass of `LineIcon.draw`, in the same 24-unit space. Reads like the Java `switch` on purpose: a reviewer
 * can put the two side by side.
 */
private fun DrawScope.paint(glyph: HubGlyph, tint: Color) {
    when (glyph) {
        HubGlyph.TV -> {
            box(3f, 5f, 21f, 18f, 3f, tint)
            line(8f, 22f, 16f, 22f, tint)
            line(12f, 18f, 12f, 22f, tint)
        }

        HubGlyph.TODAY -> {
            box(4f, 4f, 20f, 21f, 3f, tint)
            line(4f, 9f, 20f, 9f, tint)
            line(8f, 2f, 8f, 6f, tint)
            line(16f, 2f, 16f, 6f, tint)
            line(8f, 13f, 16f, 13f, tint)
            line(8f, 17f, 13f, 17f, tint)
        }

        HubGlyph.LIBRARY -> {
            box(3f, 4f, 9f, 21f, 1f, tint)
            box(11f, 4f, 16f, 21f, 1f, tint)
            line(18f, 5f, 22f, 20f, tint)
        }

        HubGlyph.BELL -> {
            drawPath(GlyphPaths.bell, tint, style = GlyphStroke)
            arc(9f, 18f, 15f, 23f, 0f, 180f, tint)
        }

        HubGlyph.SEARCH -> {
            circle(10.5f, 10.5f, 6.5f, tint)
            line(16f, 16f, 21f, 21f, tint)
        }

        HubGlyph.MORE -> {
            var x = 5f
            while (x < 22f) {
                circle(x, 12f, 1f, tint)
                x += 7f
            }
        }

        HubGlyph.ARROW -> drawPath(GlyphPaths.arrow, tint, style = GlyphStroke)

        HubGlyph.BACK -> drawPath(GlyphPaths.back, tint, style = GlyphStroke)

        HubGlyph.PLAY -> drawPath(GlyphPaths.play, tint, style = GlyphStroke)

        HubGlyph.SCREEN -> {
            line(2f, 4f, 22f, 4f, tint)
            drawPath(GlyphPaths.screenTop, tint, style = GlyphStroke)
            line(12f, 15f, 12f, 19f, tint)
            drawPath(GlyphPaths.screenStand, tint, style = GlyphStroke)
        }

        HubGlyph.CHECK -> drawPath(GlyphPaths.check, tint, style = GlyphStroke)

        HubGlyph.LIST -> {
            line(9f, 6f, 20f, 6f, tint)
            line(9f, 12f, 20f, 12f, tint)
            line(9f, 18f, 20f, 18f, tint)
            dot(4.5f, 6f, tint)
            dot(4.5f, 12f, tint)
            dot(4.5f, 18f, tint)
        }

        HubGlyph.MUSIC -> {
            drawPath(GlyphPaths.music, tint, style = GlyphStroke)
            oval(3f, 16f, 9f, 21f, tint)
            oval(15f, 14f, 21f, 19f, tint)
        }

        HubGlyph.COMPASS -> {
            circle(12f, 12f, 9f, tint)
            drawPath(GlyphPaths.compass, tint, style = GlyphStroke)
        }

        HubGlyph.GLOBE -> {
            circle(12f, 12f, 9f, tint)
            oval(8f, 3f, 16f, 21f, tint)
            line(3f, 12f, 21f, 12f, tint)
        }

        HubGlyph.ACTIVITY -> drawPath(GlyphPaths.activity, tint, style = GlyphStroke)

        HubGlyph.SPARK -> drawPath(GlyphPaths.spark, tint, style = GlyphStroke)

        HubGlyph.SMILE -> {
            circle(12f, 12f, 9f, tint)
            dot(9f, 9f, tint)
            dot(15f, 9f, tint)
            arc(7f, 10f, 17f, 17f, 0f, 180f, tint)
        }

        HubGlyph.SETTINGS -> {
            circle(12f, 12f, 7f, tint)
            circle(12f, 12f, 2f, tint)
            for (step in 0 until 8) {
                rotate(step * 45f, Offset(12f, 12f)) { line(12f, 2f, 12f, 5f, tint) }
            }
        }

        HubGlyph.SHARE -> {
            circle(18f, 5f, 3f, tint)
            circle(5f, 12f, 3f, tint)
            circle(18f, 19f, 3f, tint)
            line(8f, 11f, 15f, 6f, tint)
            line(8f, 13f, 15f, 18f, tint)
        }

        HubGlyph.REFRESH -> {
            arc(4f, 4f, 20f, 20f, 35f, 290f, tint)
            drawPath(GlyphPaths.refresh, tint, style = GlyphStroke)
        }

        HubGlyph.SERVER -> {
            box(3f, 3f, 21f, 10f, 2f, tint)
            box(3f, 14f, 21f, 21f, 2f, tint)
            dot(7f, 6.5f, tint)
            dot(7f, 17.5f, tint)
            line(13f, 6.5f, 17f, 6.5f, tint)
            line(13f, 17.5f, 17f, 17.5f, tint)
        }

        HubGlyph.MARK -> drawPath(GlyphPaths.mark, tint, style = MarkStroke)

        HubGlyph.DOCUMENT -> {
            box(4f, 4f, 20f, 20f, 3f, tint)
            line(8f, 9f, 16f, 9f, tint)
            line(8f, 13f, 16f, 13f, tint)
            line(8f, 17f, 13f, 17f, tint)
        }
    }
}

/** `rect(...)`: `Canvas.drawRoundRect`. */
private fun DrawScope.box(l: Float, t: Float, r: Float, b: Float, radius: Float, tint: Color) {
    drawRoundRect(
        color = tint,
        topLeft = Offset(l, t),
        size = Size(r - l, b - t),
        cornerRadius = CornerRadius(radius, radius),
        style = GlyphStroke,
    )
}

/** `line(...)`: `Canvas.drawLine` with the stroke's round cap. */
private fun DrawScope.line(x1: Float, y1: Float, x2: Float, y2: Float, tint: Color) {
    drawLine(tint, Offset(x1, y1), Offset(x2, y2), strokeWidth = GlyphStroke.width, cap = StrokeCap.Round)
}

/** `drawCircle(...)` as an outline, like the stroke-only `Paint` the Java class uses. */
private fun DrawScope.circle(cx: Float, cy: Float, radius: Float, tint: Color) {
    drawCircle(tint, radius, Offset(cx, cy), style = GlyphStroke)
}

/** `drawOval(l, t, r, b, p)`. */
private fun DrawScope.oval(l: Float, t: Float, r: Float, b: Float, tint: Color) {
    drawOval(tint, Offset(l, t), Size(r - l, b - t), style = GlyphStroke)
}

/** `drawArc(l, t, r, b, start, sweep, false, p)`: the oval inscribed in the box, no centre lines. */
private fun DrawScope.arc(
    l: Float,
    t: Float,
    r: Float,
    b: Float,
    start: Float,
    sweep: Float,
    tint: Color,
) {
    drawArc(
        color = tint,
        startAngle = start,
        sweepAngle = sweep,
        useCenter = false,
        topLeft = Offset(l, t),
        size = Size(r - l, b - t),
        style = GlyphStroke,
    )
}

/** `Canvas.drawPoint(x, y, p)`: a zero-length line with a round cap, i.e. a filled dot a stroke wide. */
private fun DrawScope.dot(x: Float, y: Float, tint: Color) {
    drawCircle(tint, GlyphStroke.width / 2f, Offset(x, y))
}

/**
 * The glyphs made of polylines, built once. `Path` is mutable, so these are built here and only ever drawn —
 * never appended to at draw time.
 */
private object GlyphPaths {
    val bell: Path = polyline(5f, 17f, 6f, 14f, 6f, 9f, 8f, 5f, 12f, 3f, 16f, 5f, 18f, 9f, 18f, 14f, 20f, 17f, 5f, 17f)
    val arrow: Path = polyline(10f, 5f, 17f, 12f, 10f, 19f)
    val back: Path = polyline(15f, 5f, 8f, 12f, 15f, 19f)
    val play: Path = polyline(8f, 4f, 21f, 12f, 8f, 20f, 8f, 4f)
    val screenTop: Path = polyline(4f, 4f, 4f, 15f, 20f, 15f, 20f, 4f)
    val screenStand: Path = polyline(8f, 21f, 12f, 19f, 16f, 21f)
    val check: Path = polyline(5f, 12.5f, 10f, 17.5f, 19f, 7f)
    val music: Path = polyline(9f, 18f, 9f, 5f, 21f, 3f, 21f, 16f)
    val compass: Path = polyline(16f, 8f, 14f, 14f, 8f, 16f, 10f, 10f, 16f, 8f)
    val activity: Path = polyline(2f, 13f, 7f, 13f, 10f, 5f, 14f, 20f, 17f, 10f, 22f, 10f)
    val spark: Path = polyline(12f, 2f, 15f, 9f, 22f, 12f, 15f, 15f, 12f, 22f, 9f, 15f, 2f, 12f, 9f, 9f, 12f, 2f)
    val refresh: Path = polyline(20f, 3f, 20f, 9f, 14f, 9f)
    val mark: Path = polyline(2f, 5f, 6f, 19f, 12f, 8f, 18f, 19f, 22f, 5f)

    private fun polyline(vararg points: Float): Path = Path().apply {
        moveTo(points[0], points[1])
        var index = 2
        while (index < points.size) {
            lineTo(points[index], points[index + 1])
            index += 2
        }
    }
}
