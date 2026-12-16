package com.ghadd.app.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The line icons of the design (`docs/ux/final-design.html`), drawn on a 24 by 24 grid with a
 * 1.8 stroke. No people anywhere (decision 0026). [Back] and [Chevron] mirror in right-to-left.
 */
object GhaddIcons {
    private fun icon(
        name: String,
        vararg paths: String,
        autoMirror: Boolean = false,
        stroke: Float = 1.8f,
    ): ImageVector =
        ImageVector
            .Builder(name, 24.dp, 24.dp, 24f, 24f, autoMirror = autoMirror)
            .apply {
                paths.forEach {
                    addPath(
                        pathData = addPathNodes(it),
                        fill = null,
                        stroke = SolidColor(Color.Black),
                        strokeLineWidth = stroke,
                        strokeLineCap = StrokeCap.Round,
                        strokeLineJoin = StrokeJoin.Round,
                    )
                }
            }.build()

    /** A circle as path data. */
    private fun circle(
        cx: Float,
        cy: Float,
        r: Float,
    ) = "M${cx - r},${cy}a$r,$r 0 1,0 ${2 * r},0a$r,$r 0 1,0 ${-2 * r},0"

    private const val SHIELD_OUTLINE = "M12 3l7 3v5.2c0 4.4-3 8.2-7 9.8-4-1.6-7-5.4-7-9.8V6l7-3z"

    val Shield = icon("shield", SHIELD_OUTLINE, "M8.6 12.2l2.4 2.4 4.4-4.6")
    val ShieldAlert = icon("shield-alert", SHIELD_OUTLINE, "M12 8v4.6", "M12 15.8v.2")
    val ShieldPause = icon("shield-pause", SHIELD_OUTLINE, "M10 9.2v5.4M14 9.2v5.4")

    /** The closed eye of the launcher icon. */
    val Eye =
        icon(
            "eye",
            "M3.5 10.5c2.4 3 5.2 4.5 8.5 4.5s6.1-1.5 8.5-4.5",
            "M6.4 13.6l-1.5 2.1M10.1 14.8l-.5 2.5M13.9 14.8l.5 2.5M17.6 13.6l1.5 2.1",
            stroke = 2f,
        )
    val Globe =
        icon(
            "globe",
            circle(12f, 12f, 8.5f),
            "M3.5 12h17",
            "M12 3.5c2.4 2.4 3.6 5.2 3.6 8.5s-1.2 6.1-3.6 8.5c-2.4-2.4-3.6-5.2-3.6-8.5S9.6 5.9 12 3.5z",
        )
    val Screen =
        icon(
            "screen",
            "M8.7 2.8h6.6a2.2 2.2 0 0 1 2.2 2.2v14a2.2 2.2 0 0 1-2.2 2.2H8.7a2.2 2.2 0 0 1-2.2-2.2V5a2.2 2.2 0 0 1 2.2-2.2z",
            "M10.5 18h3",
            "M9.5 8.5l2 2 3-3.2",
        )
    val Gear =
        icon(
            "gear",
            circle(12f, 12f, 3.2f),
            "M12 2.8v2.6M12 18.6v2.6M2.8 12h2.6M18.6 12h2.6M5.5 5.5l1.8 1.8M16.7 16.7l1.8 1.8M5.5 18.5l1.8-1.8M16.7 7.3l1.8-1.8",
        )
    val Chevron = icon("chevron", "M9.5 6l6 6-6 6", autoMirror = true)
    val Back = icon("back", "M14.5 6l-6 6 6 6", autoMirror = true)
    val Pause = icon("pause", "M9 6.5v11M15 6.5v11")
    val Play = icon("play", "M8 6l10 6-10 6z")
    val Check = icon("check", "M5.5 12.5l4 4 9-9.5", stroke = 3f)
    val Search = icon("search", circle(11f, 11f, 6.5f), "M16 16l4.5 4.5")
    val Clock = icon("clock", circle(12f, 12f, 8.5f), "M12 7.5V12l3 2")
    val Dial = icon("dial", circle(12f, 12f, 8.5f), "M12 7.5V12h4", "M7 3.8l-2 1.6M17 3.8l2 1.6")
    val List = icon("list", "M9 7h11M9 12h11M9 17h11", "M4.5 7h.01M4.5 12h.01M4.5 17h.01")
    val Apps =
        icon(
            "apps",
            "M5.6 4h3.3a1.6 1.6 0 0 1 1.6 1.6v3.3a1.6 1.6 0 0 1-1.6 1.6H5.6A1.6 1.6 0 0 1 4 8.9V5.6A1.6 1.6 0 0 1 5.6 4z",
            "M15.1 4h3.3A1.6 1.6 0 0 1 20 5.6v3.3a1.6 1.6 0 0 1-1.6 1.6h-3.3a1.6 1.6 0 0 1-1.6-1.6V5.6A1.6 1.6 0 0 1 15.1 4z",
            "M5.6 13.5h3.3a1.6 1.6 0 0 1 1.6 1.6v3.3A1.6 1.6 0 0 1 8.9 20H5.6A1.6 1.6 0 0 1 4 18.4v-3.3a1.6 1.6 0 0 1 1.6-1.6z",
            "M15.1 13.5h3.3a1.6 1.6 0 0 1 1.6 1.6v3.3a1.6 1.6 0 0 1-1.6 1.6h-3.3a1.6 1.6 0 0 1-1.6-1.6v-3.3a1.6 1.6 0 0 1 1.6-1.6z",
        )
}
