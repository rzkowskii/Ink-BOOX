package com.neonboox.ink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.neonboox.ink.R
import com.neonboox.ink.ai.SettingsStore
import com.neonboox.ink.epd.BooxEpdController
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val PRESS_OUTLINE_DELAY_MS = 180L

data class PaperColors(
    val paper: Color,
    val paperElevated: Color,
    val paperArgb: Int,
    val diaryPaperArgb: Int,
    val diaryBorderArgb: Int,
    val inkBlack: Color,
    val inkBlackArgb: Int,
    val inkBlue: Color,
    val inkBlueArgb: Int,
    val inkSecondary: Color,
    val inkMuted: Color,
    val hairline: Color,
    val ruleLine: Color,
    val ruledLineArgb: Int,
    val dotArgb: Int,
    val marginGuideArgb: Int,
)

object InkPalette {
    /** Minimum rendered ink stroke width (px at 300 dpi) for crisp Kaleido 3 Pure White strokes. */
    const val KALEIDO_PURE_WHITE_MIN_INK_PX: Float = 3.2f
    const val KALEIDO_PURE_WHITE_DEFAULT_PEN_PX: Float = 3.8f

    val WarmColors = PaperColors(
        paper = Color(0xFFF7F5EE),          // Warm cream archival paper
        paperElevated = Color(0xFFF0EDE3),  // Subtle raised sheet
        paperArgb = 0xFFF7F5EE.toInt(),
        diaryPaperArgb = 0xFFF6F2E7.toInt(),
        diaryBorderArgb = 0xFFCFC7B4.toInt(),
        inkBlack = Color(0xFF181818),       // Charcoal user ink & headings
        inkBlackArgb = 0xFF181818.toInt(),
        inkBlue = Color(0xFF1B3B6F),        // Classic fountain-pen blue for AI replies
        inkBlueArgb = 0xFF1D3557.toInt(),
        inkSecondary = Color(0xFF3A3936),
        inkMuted = Color(0xFF5C5B57),
        hairline = Color(0xFFD5D0C3),
        ruleLine = Color(0xFFE4E0D4),
        ruledLineArgb = 0xFFA8A396.toInt(),
        dotArgb = 0xFF8E897C.toInt(),
        marginGuideArgb = 0xFF9A9587.toInt(),
    )

    /**
     * High-contrast Pure White (#FFFFFF) palette for Kaleido 3 color E-Ink panels.
     * Avoids whole-page RGB Color Filter Array dithering, maximizing reflectance and
     * 300 PPI Carta 1200 sharpness — especially without frontlight.
     */
    val PureWhiteColors = PaperColors(
        paper = Color(0xFFFFFFFF),
        paperElevated = Color(0xFFF5F5F5),
        paperArgb = 0xFFFFFFFF.toInt(),
        diaryPaperArgb = 0xFFFFFFFF.toInt(),
        diaryBorderArgb = 0xFFCCCCCC.toInt(),
        inkBlack = Color(0xFF000000),
        inkBlackArgb = 0xFF000000.toInt(),
        inkBlue = Color(0xFF102A54),
        inkBlueArgb = 0xFF102A54.toInt(),
        inkSecondary = Color(0xFF262626),
        inkMuted = Color(0xFF525252),
        hairline = Color(0xFFCCCCCC),
        ruleLine = Color(0xFFD9D9D9),
        ruledLineArgb = 0xFFB0B0B0.toInt(),
        dotArgb = 0xFF8C8C8C.toInt(),
        marginGuideArgb = 0xFF969696.toInt(),
    )

    var paperColorMode: String by mutableStateOf(SettingsStore.PAPER_MODE_WARM)
        private set

    fun setPaperMode(mode: String) {
        paperColorMode = if (mode == SettingsStore.PAPER_MODE_PURE_WHITE) {
            SettingsStore.PAPER_MODE_PURE_WHITE
        } else {
            SettingsStore.PAPER_MODE_WARM
        }
    }

    fun isPureWhite(mode: String = paperColorMode): Boolean =
        mode == SettingsStore.PAPER_MODE_PURE_WHITE

    fun colorsFor(mode: String = paperColorMode): PaperColors =
        if (isPureWhite(mode)) PureWhiteColors else WarmColors

    fun minInkWidthPx(mode: String = paperColorMode): Float =
        if (isPureWhite(mode)) KALEIDO_PURE_WHITE_MIN_INK_PX else 0f

    fun effectivePenStrokeWidth(baseWidth: Float, mode: String = paperColorMode): Float =
        if (isPureWhite(mode)) baseWidth.coerceAtLeast(KALEIDO_PURE_WHITE_DEFAULT_PEN_PX) else baseWidth

    fun effectiveSynthesizedStrokeWidth(baseWidth: Float, mode: String = paperColorMode): Float =
        if (isPureWhite(mode)) baseWidth.coerceAtLeast(KALEIDO_PURE_WHITE_MIN_INK_PX) else baseWidth

    val current: PaperColors get() = colorsFor(paperColorMode)

    val Paper: Color get() = current.paper
    val PaperElevated: Color get() = current.paperElevated
    val InkBlack: Color get() = current.inkBlack
    val InkBlue: Color get() = current.inkBlue
    val InkSecondary: Color get() = current.inkSecondary
    val InkMuted: Color get() = current.inkMuted
    val Hairline: Color get() = current.hairline
    val RuleLine: Color get() = current.ruleLine
}

@OptIn(ExperimentalTextApi::class)
object InkFonts {
    val Cursive: FontFamily = FontFamily(
        Font(
            resId = R.font.dancing_script,
            weight = FontWeight.Normal,
            variationSettings = FontVariation.Settings(FontVariation.weight(550))
        ),
        Font(
            resId = R.font.dancing_script,
            weight = FontWeight.Medium,
            variationSettings = FontVariation.Settings(FontVariation.weight(600))
        ),
        Font(
            resId = R.font.dancing_script,
            weight = FontWeight.SemiBold,
            variationSettings = FontVariation.Settings(FontVariation.weight(650))
        ),
        Font(
            resId = R.font.dancing_script,
            weight = FontWeight.Bold,
            variationSettings = FontVariation.Settings(FontVariation.weight(700))
        ),
    )

    val HandPrint: FontFamily = FontFamily(
        Font(
            resId = R.font.caveat,
            weight = FontWeight.Normal,
            variationSettings = FontVariation.Settings(FontVariation.weight(500))
        ),
        Font(
            resId = R.font.caveat,
            weight = FontWeight.Medium,
            variationSettings = FontVariation.Settings(FontVariation.weight(600))
        ),
        Font(
            resId = R.font.caveat,
            weight = FontWeight.SemiBold,
            variationSettings = FontVariation.Settings(FontVariation.weight(650))
        ),
        Font(
            resId = R.font.caveat,
            weight = FontWeight.Bold,
            variationSettings = FontVariation.Settings(FontVariation.weight(700))
        ),
    )

    val Mono: FontFamily = FontFamily.Monospace
    val UiSans: FontFamily = FontFamily.SansSerif
}

/**
 * E-ink press feedback: while a control is pressed it gets a bold black outline, drawn in the same
 * frame and removed on release. No ripple, fade or animation (those ghost on e-paper).
 */
object EinkPressIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        EinkPressNode(interactionSource)

    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = System.identityHashCode(this)
}

private class EinkPressNode(private val interactionSource: InteractionSource) : Modifier.Node(), DrawModifierNode {
    private var pressed = false
    private var showJob: Job? = null

    override fun onAttach() {
        coroutineScope.launch {
            val active = HashSet<PressInteraction.Press>()
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> active.add(interaction)
                    is PressInteraction.Release -> active.remove(interaction.press)
                    is PressInteraction.Cancel -> active.remove(interaction.press)
                }
                if (active.isNotEmpty()) {
                    // Every outline drawn and removed is two extra panel updates queued in front of the
                    // tap's own result, which made quick taps feel frozen. A quick tap's result is its
                    // feedback; the outline only appears when a press is held.
                    if (showJob == null && !pressed) {
                        showJob = coroutineScope.launch {
                            delay(PRESS_OUTLINE_DELAY_MS)
                            pressed = true
                            invalidateDraw()
                        }
                    }
                } else {
                    showJob?.cancel()
                    showJob = null
                    if (pressed) {
                        pressed = false
                        invalidateDraw()
                    }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (pressed) {
            val stroke = 3.dp.toPx()
            drawRoundRect(
                color = Color.Black,
                topLeft = Offset(stroke / 2f, stroke / 2f),
                size = Size(size.width - stroke, size.height - stroke),
                cornerRadius = CornerRadius(minOf(size.width, size.height) / 2f),
                style = Stroke(width = stroke),
            )
        }
    }
}

/**
 * No-op Indication to eliminate grey Material ripple animations that cause ghosting on EPD.
 */
object NoOpIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = object : Modifier.Node(), DrawModifierNode {
        override fun ContentDrawScope.draw() {
            drawContent()
        }
    }

    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = System.identityHashCode(this)
}

private fun eInkColorScheme(colors: PaperColors) = lightColorScheme(
    primary = colors.inkBlack,
    onPrimary = colors.paper,
    secondary = colors.inkBlue,
    onSecondary = colors.paper,
    background = colors.paper,
    onBackground = colors.inkBlack,
    surface = colors.paper,
    onSurface = colors.inkBlack,
    surfaceVariant = colors.paperElevated,
    onSurfaceVariant = colors.inkSecondary,
    outline = colors.inkSecondary,
    outlineVariant = colors.inkMuted,
    tertiary = colors.inkBlue,
    onTertiary = colors.paper,
    primaryContainer = colors.paperElevated,
    onPrimaryContainer = colors.inkBlack,
    secondaryContainer = colors.paperElevated,
    onSecondaryContainer = colors.inkBlack,
    tertiaryContainer = colors.paperElevated,
    onTertiaryContainer = colors.inkBlack,
    surfaceTint = colors.paper,
    surfaceBright = colors.paper,
    surfaceDim = colors.paperElevated,
    surfaceContainerLowest = colors.paper,
    surfaceContainerLow = colors.paper,
    surfaceContainer = colors.paper,
    surfaceContainerHigh = colors.paperElevated,
    surfaceContainerHighest = colors.paperElevated,
    inverseSurface = colors.inkBlack,
    inverseOnSurface = colors.paper,
    inversePrimary = colors.paper,
    error = colors.inkBlack,
    onError = colors.paper,
    errorContainer = colors.paperElevated,
    onErrorContainer = colors.inkBlack,
    scrim = colors.inkBlack,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun InkTheme(
    paperColorMode: String = InkPalette.paperColorMode,
    content: @Composable () -> Unit,
) {
    if (InkPalette.paperColorMode != paperColorMode) {
        InkPalette.setPaperMode(paperColorMode)
    }
    CompositionLocalProvider(
        LocalRippleConfiguration provides null,
        LocalIndication provides EinkPressIndication,
        LocalOverscrollConfiguration provides null,
    ) {
        MaterialTheme(
            colorScheme = eInkColorScheme(InkPalette.colorsFor(paperColorMode)),
            content = content
        )
    }
}

/**
 * Applies ONYX BOOX UpdateMode.REGAL to the hosting Compose view while a reading pane
 * (AI replies, research output, coding explanation, memory list) is active, reducing
 * ghosting on Kaleido 3 while native SurfaceViews keep partial drawing mode (GU).
 */
@Composable
fun RegalReadingModeEffect(enabled: Boolean = true) {
    if (!enabled) return
    val view = LocalView.current
    DisposableEffect(view) {
        BooxEpdController.setRegalReadingMode(view)
        onDispose { }
    }
}

@Composable
fun DottedDivider(modifier: Modifier = Modifier, color: Color = InkPalette.InkMuted) {
    Canvas(modifier = modifier.fillMaxWidth().height(1.dp)) {
        drawLine(
            color = color.copy(alpha = 0.55f),
            start = Offset(0f, 0f),
            end = Offset(size.width, 0f),
            strokeWidth = 2f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f), 0f)
        )
    }
}
