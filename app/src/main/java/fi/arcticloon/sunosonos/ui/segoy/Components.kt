package fi.arcticloon.sunosonos.ui.segoy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

// ---------------------------------------------------------------------------
// Text and glyphs
// ---------------------------------------------------------------------------

@Composable
fun SgText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = Sg.body,
    color: Color = Sg.colors.fg,
    bold: Boolean = false,
    maxLines: Int = Int.MAX_VALUE,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = style.copy(color = color, fontWeight = if (bold) FontWeight.Bold else style.fontWeight),
        maxLines = maxLines,
        overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
    )
}

/** A meaning glyph in its 2ch gutter. Hidden from TalkBack: say the state in words elsewhere. */
@Composable
fun Glyph(glyph: String, color: Color, modifier: Modifier = Modifier, style: TextStyle = Sg.body) {
    BasicText(
        glyph,
        modifier.width(22.dp).clearAndSetSemantics { },
        style = style.copy(color = color, fontWeight = FontWeight.Bold),
    )
}

/** Uppercase section label (text-label). */
@Composable
fun SgLabel(text: String, modifier: Modifier = Modifier, color: Color = Sg.colors.fgMuted) {
    SgText(text.uppercase(), modifier.semantics { heading() }, style = Sg.label, color = color)
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(Sg.colors.line))
}

// ---------------------------------------------------------------------------
// Button: [ Label ]
// ---------------------------------------------------------------------------

enum class SgButtonKind { Primary, Secondary, Danger, Ghost }

@Composable
fun SgButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: SgButtonKind = SgButtonKind.Secondary,
    enabled: Boolean = true,
) {
    val c = Sg.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val (bg, border, fg, bracket) = when (kind) {
        SgButtonKind.Primary -> listOf(c.claude, c.claude, c.onClaude, c.onClaude)
        SgButtonKind.Secondary -> listOf(if (pressed) c.surfaceRaised else Color.Transparent, c.lineStrong, c.fg, c.fgMuted)
        SgButtonKind.Danger -> listOf(if (pressed) c.errTint else Color.Transparent, c.err, c.err, c.fgMuted)
        SgButtonKind.Ghost -> listOf(if (pressed) c.surfaceRaised else Color.Transparent, Color.Transparent, c.fg, c.fgMuted)
    }
    val shape = RoundedCornerShape(Sg.radius.radiusSm)
    Row(
        modifier
            .defaultMinSize(minWidth = Sg.touch, minHeight = Sg.touch)
            .offset(y = if (pressed && enabled) 1.dp else 0.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = Sg.space.space4),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (kind != SgButtonKind.Ghost) SgText("[ ", color = bracket, modifier = Modifier.clearAndSetSemantics { })
        SgText(label, color = fg, bold = true, maxLines = 1, modifier = Modifier.clearAndSetSemantics { })
        if (kind != SgButtonKind.Ghost) SgText(" ]", color = bracket, modifier = Modifier.clearAndSetSemantics { })
    }
}

// ---------------------------------------------------------------------------
// Badge
// ---------------------------------------------------------------------------

enum class SgTone { Neutral, Claude, Tool, Ok, Err, Warn, Think }

@Composable
fun toneColors(tone: SgTone): Pair<Color, Color> {
    val c = Sg.colors
    return when (tone) {
        SgTone.Neutral -> c.fgMuted to c.surface
        SgTone.Claude -> c.claude to c.claudeTint
        SgTone.Tool -> c.tool to c.toolTint
        SgTone.Ok -> c.ok to c.okTint
        SgTone.Err -> c.err to c.errTint
        SgTone.Warn -> c.warn to c.warnTint
        SgTone.Think -> c.think to c.surface
    }
}

@Composable
fun SgBadge(text: String, tone: SgTone = SgTone.Neutral, modifier: Modifier = Modifier) {
    val (fg, bg) = toneColors(tone)
    SgText(
        text.uppercase(),
        modifier.clip(RoundedCornerShape(Sg.radius.radiusSm)).background(bg)
            .padding(horizontal = Sg.space.space2, vertical = 2.dp),
        style = Sg.label, color = fg, maxLines = 1,
    )
}

// ---------------------------------------------------------------------------
// Row: glyph gutter, title, meta line, optional trailing badge. One row, one action.
// ---------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SgRow(
    title: String,
    modifier: Modifier = Modifier,
    glyph: String = "›",
    glyphColor: Color = Sg.colors.fgMuted,
    meta: String? = null,
    selected: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    state: String? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val c = Sg.colors
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Sg.touch)
            .background(if (selected) c.claudeTint else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics(mergeDescendants = true) { state?.let { stateDescription = it } }
            .padding(horizontal = Sg.space.space4, vertical = Sg.space.space3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(glyph, glyphColor)
        leading?.let { it(); Spacer(Modifier.width(Sg.space.space3)) }
        Column(Modifier.weight(1f)) {
            SgText(title, color = c.fgStrong)
            meta?.let { SgText(it, style = Sg.small, color = c.fgMuted) }
        }
        trailing?.let { Spacer(Modifier.width(Sg.space.space2)); it() }
    }
    Hairline()
}

/** Cover art square; a flat surface block when there's none. */
@Composable
fun SgCover(url: String?, size: Dp = 44.dp) {
    val mod = Modifier.size(size).clip(RoundedCornerShape(Sg.radius.radiusSm)).background(Sg.colors.surfaceRaised)
    if (url != null) AsyncImage(url, contentDescription = null, modifier = mod, contentScale = ContentScale.Crop)
    else Box(mod)
}

// ---------------------------------------------------------------------------
// Empty, spinner, notice
// ---------------------------------------------------------------------------

@Composable
fun SgEmpty(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(Sg.space.space4)) {
        Row {
            Glyph("※", Sg.colors.fgMuted)
            SgText(text.lowercase(), color = Sg.colors.fgMuted)
        }
        if (action != null) {
            Spacer(Modifier.height(Sg.space.space3))
            Row { Spacer(Modifier.width(22.dp)); SgButton(action, onAction) }
        }
    }
}

private val SPIN = listOf("·", "✢", "✳", "✶", "✻", "✽")

/** Cycling star with a verb. think = violet (no output yet), work = orange (producing). */
@Composable
fun SgSpinner(verb: String, modifier: Modifier = Modifier, meta: String? = null, work: Boolean = false) {
    val reduce = LocalReduceMotion.current
    var frame by remember { mutableIntStateOf(4) }
    if (!reduce) LaunchedEffect(Unit) { while (true) { delay(120); frame = (frame + 1) % SPIN.size } }
    val color = if (work) Sg.colors.claude else Sg.colors.think
    Row(
        modifier.fillMaxWidth().padding(horizontal = Sg.space.space4, vertical = Sg.space.space2)
            .semantics(mergeDescendants = true) { },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(if (reduce) "✻" else SPIN[frame], color)
        SgText(verb, color = color)
        meta?.let { SgText("  $it", style = Sg.small, color = Sg.colors.fgMuted) }
    }
}

/** One-line outcome: ✓ ok, ✗ err, ! warn. Never colour alone. */
@Composable
fun SgNotice(text: String, tone: SgTone, modifier: Modifier = Modifier, onDismiss: () -> Unit = {}) {
    val (fg, bg) = toneColors(tone)
    val glyph = when (tone) { SgTone.Ok -> "✓"; SgTone.Err -> "✗"; SgTone.Warn -> "!"; else -> "※" }
    Row(
        modifier.fillMaxWidth().background(bg).clickable(onClick = onDismiss)
            .padding(horizontal = Sg.space.space4, vertical = Sg.space.space2),
    ) {
        Glyph(glyph, fg)
        SgText(text, color = Sg.colors.fg, style = Sg.small)
    }
}

// ---------------------------------------------------------------------------
// Field and toggle
// ---------------------------------------------------------------------------

@Composable
fun SgField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    error: String? = null,
    password: Boolean = false,
    number: Boolean = false,
) {
    val c = Sg.colors
    Column(modifier.fillMaxWidth()) {
        SgLabel(label)
        Spacer(Modifier.height(Sg.space.space1))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = Sg.body.copy(color = c.fgStrong, fontSize = 16.sp),
            cursorBrush = SolidColor(c.claude),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = when {
                number -> KeyboardType.Number; password -> KeyboardType.Password; else -> KeyboardType.Uri
            }),
            modifier = Modifier.fillMaxWidth().heightIn(min = Sg.touch)
                .clip(RoundedCornerShape(Sg.radius.radiusSm))
                .background(c.bg)
                .border(1.dp, if (error != null) c.err else c.lineStrong, RoundedCornerShape(Sg.radius.radiusSm))
                .padding(horizontal = Sg.space.space3, vertical = Sg.space.space3)
                .semantics { contentDescription = label },
        )
        val line = error?.let { "✗ $it" } ?: hint
        line?.let {
            Spacer(Modifier.height(Sg.space.space1))
            SgText(it, style = Sg.small, color = if (error != null) c.err else c.fgMuted)
        }
    }
}

/** [x] on / [ ] off — the whole row is the target. */
@Composable
fun SgToggle(title: String, checked: Boolean, onChange: (Boolean) -> Unit, meta: String? = null) {
    val c = Sg.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = Sg.touch)
            .clickable(role = Role.Switch) { onChange(!checked) }
            .semantics(mergeDescendants = true) {
                role = Role.Switch
                stateDescription = if (checked) "on" else "off"
            }
            .padding(horizontal = Sg.space.space4, vertical = Sg.space.space3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            if (checked) "[x]" else "[ ]",
            Modifier.width(44.dp).clearAndSetSemantics { },
            style = Sg.body.copy(color = if (checked) c.claude else c.fgMuted, fontWeight = FontWeight.Bold),
        )
        Column(Modifier.weight(1f)) {
            SgText(title, color = c.fgStrong)
            meta?.let { SgText(it, style = Sg.small, color = c.fgMuted) }
        }
        SgText(if (checked) "on" else "off", color = if (checked) c.fgStrong else c.fgMuted,
            modifier = Modifier.clearAndSetSemantics { })
    }
    Hairline()
}

// ---------------------------------------------------------------------------
// Tabs (docked bottom) and status line
// ---------------------------------------------------------------------------

@Composable
fun SgTabs(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val c = Sg.colors
    Column(Modifier.fillMaxWidth().background(c.bg).navigationBarsPadding()) {
        Hairline()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            labels.forEachIndexed { i, label ->
                if (i > 0) SgText("│", color = c.lineStrong, modifier = Modifier.clearAndSetSemantics { })
                val active = i == selected
                Box(
                    Modifier.weight(label.length + 2f).heightIn(min = Sg.touch)
                        .drawBehind {
                            if (active) drawLine(c.claude, Offset(0f, 1.dp.toPx()), Offset(size.width, 1.dp.toPx()), 2.dp.toPx())
                        }
                        .clickable(role = Role.Tab) { onSelect(i) }
                        .semantics { if (active) stateDescription = "current" },
                    contentAlignment = Alignment.Center,
                ) {
                    SgText(label, color = if (active) c.claude else c.fgMuted, bold = active, maxLines = 1)
                }
            }
        }
    }
}

data class StatusItem(val label: String, val value: String, val color: Color? = null)

@Composable
fun SgStatusLine(items: List<StatusItem>, modifier: Modifier = Modifier) {
    val c = Sg.colors
    Row(
        modifier.fillMaxWidth().padding(horizontal = Sg.space.space4, vertical = Sg.space.space1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { i, item ->
            if (i > 0) SgText(" │ ", style = Sg.small, color = c.lineStrong, modifier = Modifier.clearAndSetSemantics { })
            SgText("${item.label} ", style = Sg.small, color = c.fgMuted, maxLines = 1)
            SgText(item.value, style = Sg.small, color = item.color ?: c.fg, bold = true, maxLines = 1,
                modifier = Modifier.weight(1f, fill = false))
        }
    }
}

// ---------------------------------------------------------------------------
// Sheet: bottom panel over a dimmed page; numbered options
// ---------------------------------------------------------------------------

@Composable
fun BoxScope.SgSheet(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val c = Sg.colors
    BackHandler(onBack = onClose)
    Box(
        Modifier.matchParentSize().background(c.bg.copy(alpha = 0.72f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose)
    )
    Column(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().widthIn(max = 600.dp)
            .clip(RoundedCornerShape(topStart = Sg.radius.radiusMd, topEnd = Sg.radius.radiusMd))
            .background(c.surfaceRaised)
            .drawBehind { drawLine(c.lineStrong, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
            .navigationBarsPadding()
            .padding(bottom = Sg.space.space3),
    ) {
        SgText("────", color = c.lineStrong, modifier = Modifier.align(Alignment.CenterHorizontally)
            .padding(top = Sg.space.space2).clearAndSetSemantics { })
        Row(Modifier.fillMaxWidth().padding(start = Sg.space.space4), verticalAlignment = Alignment.CenterVertically) {
            SgText(title, style = Sg.heading, color = c.fgStrong, modifier = Modifier.weight(1f).semantics { heading() })
            SgButton("Close", onClose, kind = SgButtonKind.Ghost)
        }
        content()
    }
}

/** A numbered option row. Selected: claude-tint ground, claude border, › marker. */
@Composable
fun SgOption(number: Int, label: String, selected: Boolean = false, meta: String? = null, onClick: () -> Unit) {
    val c = Sg.colors
    val shape = RoundedCornerShape(Sg.radius.radiusSm)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Sg.space.space4, vertical = Sg.space.space1)
            .heightIn(min = Sg.touch)
            .clip(shape)
            .background(if (selected) c.claudeTint else Color.Transparent)
            .border(1.dp, if (selected) c.claude else c.line, shape)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { if (selected) stateDescription = "selected" }
            .padding(horizontal = Sg.space.space3, vertical = Sg.space.space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(if (selected) "›" else " ", c.claude)
        SgText("$number ", color = c.fgMuted, modifier = Modifier.clearAndSetSemantics { })
        Column(Modifier.weight(1f)) {
            SgText(label, color = c.fgStrong)
            meta?.let { SgText(it, style = Sg.small, color = c.fgMuted) }
        }
    }
}

/** Full-screen page ground with Segoy background. */
@Composable
fun SgPage(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Sg.colors.bg), content = content)
}
