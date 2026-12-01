package com.neonboox.ink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

sealed interface ParsedSegment {
    data class Prose(val text: String) : ParsedSegment
    data class CodeBlock(val language: String, val code: String) : ParsedSegment
    data class TableBlock(val lines: List<String>) : ParsedSegment
}

private val FENCE_OPEN_REGEX = Regex("""^(`{3,})(.*)$""")
private val MD_BOLD = Regex("""\*\*(.+?)\*\*|__(.+?)__""")
private val MD_ITALIC = Regex("""(?<![\w*])\*([^*\s](?:[^*\n]*[^*\s])?)\*(?![\w*])""")
private val MD_INLINE_CODE = Regex("""`([^`\n]+)`""")
private val MD_HEADING = Regex("""(?m)^[ \t]{0,3}#{1,6}[ \t]+""")
private val MD_BULLET = Regex("""(?m)^([ \t]*)[-*+][ \t]+""")

/**
 * Handwritten replies are drawn as ink, so Markdown symbols would show up literally
 * ("**Note:**"). Keeps the words and the list structure, drops the markup. Code blocks
 * and tables are separate segments and are left alone.
 */
fun cleanReplyMarkdown(prose: String): String =
    prose
        .replace(MD_BOLD) { it.groupValues[1].ifEmpty { it.groupValues[2] } }
        .replace("**", "") // an unpaired marker, e.g. while a reply is still streaming
        .replace(MD_ITALIC) { it.groupValues[1] }
        .replace(MD_INLINE_CODE) { it.groupValues[1] }
        .replace(MD_HEADING, "")
        .replace(MD_BULLET) { it.groupValues[1] + "• " }

fun parseReplySegments(raw: String): List<ParsedSegment> {
    val segments = mutableListOf<ParsedSegment>()
    val lines = raw.lines()
    var i = 0
    val proseBuf = StringBuilder()

    fun flushProse() {
        val text = cleanReplyMarkdown(proseBuf.toString()).trim()
        if (text.isNotEmpty()) segments.add(ParsedSegment.Prose(text))
        proseBuf.clear()
    }

    while (i < lines.size) {
        val line = lines[i]
        val openMatch = FENCE_OPEN_REGEX.matchEntire(line.trimStart())
        if (openMatch != null) {
            flushProse()
            val fenceLen = openMatch.groupValues[1].length
            val lang = openMatch.groupValues[2].trim()
            val closeRegex = Regex("""^`{$fenceLen,}$""")
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size && !closeRegex.matches(lines[i].trim())) {
                codeLines.add(lines[i])
                i++
            }
            segments.add(ParsedSegment.CodeBlock(lang, codeLines.joinToString("\n")))
            i++
            continue
        }
        if (line.trim().startsWith("|") && line.trim().endsWith("|")) {
            flushProse()
            val tableLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith("|")) {
                tableLines.add(lines[i])
                i++
            }
            segments.add(ParsedSegment.TableBlock(tableLines))
            continue
        }
        proseBuf.appendLine(line)
        i++
    }
    flushProse()
    return segments
}

@Composable
fun HandwrittenReplyBlock(
    text: String,
    styleMode: String, // "cursive" | "print"
    fontSizeSp: Float,
    lineSpacingMult: Float,
    replyInkColor: String = "black",
    isSpeaking: Boolean = false,
    onSpeakToggle: (() -> Unit)? = null,
    onQuickAction: ((action: String, excerpt: String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var exactTextMode by remember { mutableStateOf(false) }
    var showActions by remember { mutableStateOf(false) }
    val segments = remember(text) { parseReplySegments(text) }

    val inkColor = if (replyInkColor == "blue") InkPalette.InkBlue else InkPalette.InkBlack
    val proseFont = when {
        exactTextMode -> InkFonts.Mono
        styleMode == "cursive" -> InkFonts.Cursive
        else -> InkFonts.HandPrint
    }

    Column(modifier = modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        SelectionContainer {
            Column(modifier = Modifier.fillMaxWidth()) {
                for (seg in segments) {
                    when (seg) {
                        is ParsedSegment.Prose -> {
                            Text(
                                text = seg.text,
                                fontFamily = proseFont,
                                fontStyle = FontStyle.Normal,
                                fontSize = (if (exactTextMode) 15f else fontSizeSp).sp,
                                lineHeight = ((if (exactTextMode) 15f else fontSizeSp) * lineSpacingMult).sp,
                                color = if (exactTextMode) InkPalette.InkBlack else inkColor,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                        }
                        is ParsedSegment.CodeBlock -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp)
                                    .background(InkPalette.PaperElevated, RoundedCornerShape(8.dp))
                                    .border(1.dp, InkPalette.InkBlack, RoundedCornerShape(8.dp))
                                    .padding(12.dp)
                                    .horizontalScroll(rememberScrollState())
                            ) {
                                if (seg.language.isNotBlank()) {
                                    Text(
                                        text = seg.language,
                                        fontFamily = InkFonts.Mono,
                                        fontSize = 12.sp,
                                        color = InkPalette.InkMuted
                                    )
                                    Spacer(Modifier.height(4.dp))
                                }
                                Text(
                                    text = seg.code,
                                    fontFamily = InkFonts.Mono,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                    color = InkPalette.InkBlack
                                )
                            }
                        }
                        is ParsedSegment.TableBlock -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp)
                                    .background(InkPalette.PaperElevated, RoundedCornerShape(8.dp))
                                    .border(1.dp, InkPalette.InkBlack, RoundedCornerShape(8.dp))
                                    .padding(12.dp)
                                    .horizontalScroll(rememberScrollState())
                            ) {
                                Text(
                                    text = seg.lines.joinToString("\n"),
                                    fontFamily = InkFonts.Mono,
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    color = InkPalette.InkBlack
                                )
                            }
                        }
                    }
                }
            }
        }

        if (onQuickAction != null || onSpeakToggle != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showActions) {
                    Row(
                        modifier = Modifier
                            .border(1.2.dp, InkPalette.InkBlack, RoundedCornerShape(6.dp))
                            .background(InkPalette.Paper, RoundedCornerShape(6.dp))
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onQuickAction != null) {
                            val actions = listOf("explain", "shorten", "translate", "save")
                            actions.forEachIndexed { idx, act ->
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 40.dp)
                                        .clickable {
                                            showActions = false
                                            onQuickAction(act, text.take(400))
                                        }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = act,
                                        fontFamily = InkFonts.UiSans,
                                        fontSize = 14.sp,
                                        color = InkPalette.InkBlack
                                    )
                                }
                                if (idx < actions.lastIndex) {
                                    VerticalDivider(modifier = Modifier.height(22.dp), thickness = 1.dp, color = InkPalette.InkBlack)
                                }
                            }
                        }
                        if (onSpeakToggle != null) {
                            VerticalDivider(modifier = Modifier.height(22.dp), thickness = 1.dp, color = InkPalette.InkBlack)
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 40.dp)
                                    .clickable { onSpeakToggle() }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (isSpeaking) "stop" else "listen",
                                    fontFamily = InkFonts.UiSans,
                                    fontSize = 14.sp,
                                    fontWeight = if (isSpeaking) FontWeight.Bold else FontWeight.Normal,
                                    color = InkPalette.InkBlack
                                )
                            }
                        }
                        VerticalDivider(modifier = Modifier.height(22.dp), thickness = 1.dp, color = InkPalette.InkBlack)
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minHeight = 40.dp)
                                .clickable { exactTextMode = !exactTextMode }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (exactTextMode) "ink" else "exact",
                                fontFamily = InkFonts.UiSans,
                                fontSize = 14.sp,
                                color = InkPalette.InkSecondary
                            )
                        }
                        VerticalDivider(modifier = Modifier.height(22.dp), thickness = 1.dp, color = InkPalette.InkBlack)
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
                                .clickable { showActions = false }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("×", fontFamily = InkFonts.UiSans, fontSize = 16.sp, color = InkPalette.InkBlack)
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 44.dp, minHeight = 40.dp)
                            .border(1.dp, InkPalette.Hairline, RoundedCornerShape(6.dp))
                            .clickable { showActions = true }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "⋯",
                            fontFamily = InkFonts.UiSans,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = InkPalette.InkSecondary
                        )
                    }
                }
            }
        }
    }
}
