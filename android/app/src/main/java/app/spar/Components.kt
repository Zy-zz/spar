package app.spar

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 纯热区：44 点击区，无底色。 */
@Composable
internal fun LedgerIcon(label: String, action: () -> Unit, icon: @Composable () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).clickable(onClick = action, role = Role.Button).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { icon() }
}

/** IconButton：44 热区，36 可见圆。普通为 field 底；地图上为 card 底 + 阴影。 */
@Composable
internal fun LedgerIconButton(label: String, action: () -> Unit, map: Boolean = false, icon: @Composable () -> Unit) {
    val c = Ledger.colors
    Box(Modifier.size(44.dp).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(36.dp)
                .then(if (map) Modifier.floatingShadow(c.shadow, 18.dp) else Modifier)
                .clip(CircleShape).background(if (map) c.card else c.field)
                .clickable(onClick = action, role = Role.Button),
            contentAlignment = Alignment.Center,
        ) { icon() }
    }
}

/** FAB：50 圆，ink 底，onInk 加号。 */
@Composable
internal fun LedgerFab(label: String, action: () -> Unit, modifier: Modifier = Modifier) {
    val c = Ledger.colors
    Box(
        modifier.size(50.dp).floatingShadow(c.shadow, 25.dp).clip(CircleShape).background(c.ink)
            .clickable(onClick = action, role = Role.Button).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Outlined.Add, null, tint = c.onInk, modifier = Modifier.size(22.dp)) }
}

/** ink 底胶囊主按钮。 */
@Composable
internal fun InkPill(text: String, action: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = Ledger.colors
    Box(
        modifier.heightIn(min = 36.dp).alpha(if (enabled) 1f else .38f).clip(Radius.Pill).background(c.ink)
            .clickable(enabled = enabled, onClick = action, role = Role.Button)
            .padding(horizontal = Space.l, vertical = Space.s),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = LedgerType.callout.copy(fontWeight = FontWeight.SemiBold), color = c.onInk, maxLines = 1) }
}

/** field 底胶囊次级按钮。 */
@Composable
internal fun FieldPill(
    text: String, action: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    color: Color = Ledger.colors.ink, glyph: String? = null,
) {
    val c = Ledger.colors
    Row(
        modifier.heightIn(min = 36.dp).alpha(if (enabled) 1f else .38f).clip(Radius.Pill).background(c.field)
            .clickable(enabled = enabled, onClick = action, role = Role.Button)
            .padding(horizontal = Space.l, vertical = Space.s),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        glyph?.let { LedgerGlyph(it, color, 15.dp); Box(Modifier.width(Space.s)) }
        Text(text, style = LedgerType.callout, color = color, maxLines = 1)
    }
}

/** 文字按钮（取消、清除等），默认 muted。 */
@Composable
internal fun QuietButton(text: String, action: () -> Unit, modifier: Modifier = Modifier, color: Color = Ledger.colors.muted) {
    Box(
        modifier.heightIn(min = 44.dp).clip(Radius.Small).clickable(onClick = action, role = Role.Button).padding(horizontal = Space.s),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = LedgerType.callout, color = color, maxLines = 1) }
}

/** SheetHeader：左 muted 取消，中 heading，右 ink 胶囊主操作。 */
@Composable
internal fun SheetHeader(
    title: String, close: () -> Unit, cancel: String = "取消",
    action: String? = null, submit: (() -> Unit)? = null, enabled: Boolean = true,
) {
    Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = Space.s)) {
        QuietButton(cancel, close, Modifier.align(Alignment.CenterStart))
        Text(
            title, Modifier.align(Alignment.Center).padding(horizontal = 96.dp), style = LedgerType.heading, color = Ledger.colors.ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
        if (action != null && submit != null) InkPill(action, submit, Modifier.align(Alignment.CenterEnd).padding(end = Space.s), enabled)
    }
}

/** Chip：胶囊 field 底 + 图标 + 文字，单行省略。有值为 ink，空值为 muted。 */
@Composable
internal fun LedgerChip(text: String, glyph: String?, filled: Boolean, action: () -> Unit, modifier: Modifier = Modifier) {
    val c = Ledger.colors
    val tint = if (filled) c.ink else c.muted
    Row(
        modifier.widthIn(max = 240.dp).height(36.dp).clip(Radius.Pill).background(c.field)
            .clickable(onClick = action, role = Role.Button).padding(horizontal = Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        glyph?.let { LedgerGlyph(it, tint, 15.dp); Box(Modifier.width(6.dp)) }
        Text(text, style = LedgerType.callout, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** SealTag：展签红印章，方角 3dp，sealSoft 底 + 细描边。可选 × 清除。 */
@Composable
internal fun SealTag(text: String, modifier: Modifier = Modifier, clear: (() -> Unit)? = null) {
    val c = Ledger.colors
    Row(
        modifier.widthIn(max = 200.dp).clip(Radius.Chop).background(c.sealSoft)
            .border(LedgerStroke.hairline, c.seal.copy(alpha = .35f), Radius.Chop)
            .then(if (clear != null) Modifier.clickable(onClick = clear, role = Role.Button).semantics { contentDescription = "清除筛选 $text" } else Modifier)
            .padding(start = 6.dp, end = if (clear != null) 4.dp else 6.dp, top = 1.5.dp, bottom = 1.5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = LedgerType.label.copy(fontSize = 10.sp, letterSpacing = .5.sp), color = c.seal,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (clear != null) Icon(Icons.Outlined.Close, null, tint = c.seal, modifier = Modifier.padding(start = Space.xs).size(12.dp))
    }
}

/** 评分小星（seal）。 */
@Composable
internal fun Stars(score: Int, size: Dp = 10.dp, modifier: Modifier = Modifier) {
    val c = Ledger.colors
    Row(modifier.semantics { contentDescription = "$score 分" }, horizontalArrangement = Arrangement.spacedBy(1.dp)) {
        for (i in 1..5) Icon(Icons.Filled.Star, null, tint = if (i <= score) c.seal else c.seal.copy(alpha = .22f), modifier = Modifier.size(size))
    }
}

/** Toast：ink 胶囊、onInk 文字，操作为 inkAccent。 */
@Composable
internal fun LedgerToast(message: String, action: String, perform: () -> Unit, modifier: Modifier = Modifier) {
    val c = Ledger.colors
    Row(
        modifier.height(48.dp).floatingShadow(c.shadow, 24.dp).clip(Radius.Pill).background(c.ink).padding(start = Space.l + Space.xs, end = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, Modifier.weight(1f, fill = false), style = LedgerType.callout, color = c.onInk, maxLines = 1)
        Box(Modifier.width(Space.m))
        Box(
            Modifier.height(40.dp).clip(Radius.Pill).clickable(onClick = perform, role = Role.Button).padding(horizontal = Space.m),
            contentAlignment = Alignment.Center,
        ) { Text(action, style = LedgerType.callout.copy(fontWeight = FontWeight.SemiBold), color = c.inkAccent) }
    }
}

/** ChoiceGroup：card 圆角组，内部 0.5px 分隔。 */
@Composable
internal fun ChoiceGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = Ledger.colors
    Column(
        modifier.fillMaxWidth().padding(horizontal = Space.page).clip(Radius.Card).background(c.card)
            .border(LedgerStroke.card, c.rule, Radius.Card),
        content = content,
    )
}

@Composable
internal fun ChoiceRow(
    label: String, active: Boolean, divider: Boolean, action: () -> Unit,
    trailing: String? = null, color: Color = Ledger.colors.ink,
) {
    val c = Ledger.colors
    if (divider) HorizontalDivider(Modifier.padding(start = Space.l), LedgerStroke.hairline, c.rule)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = action).padding(horizontal = Space.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = LedgerType.body, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing?.let { Text(it, Modifier.padding(start = Space.s), style = LedgerType.mono, color = c.faint) }
        if (active) Icon(Icons.Outlined.Check, "已选", tint = c.accent, modifier = Modifier.padding(start = Space.m).size(18.dp))
    }
}

/** 段落小标题（label token）。 */
@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = LedgerType.label, color = Ledger.colors.faint)
}

/** 卡片容器：card 底、md 圆角、rule 描边。 */
@Composable
internal fun LedgerCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = Ledger.colors
    Column(
        modifier.clip(Radius.Card).background(c.card).border(LedgerStroke.card, c.rule, Radius.Card).padding(Space.l),
        verticalArrangement = Arrangement.spacedBy(Space.m), content = content,
    )
}

/** 输入框：field 底、md 圆角。 */
@Composable
internal fun LedgerField(
    value: String, change: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    single: Boolean = true, readOnly: Boolean = false, style: TextStyle = LedgerType.body, minLines: Int = 1,
) {
    val c = Ledger.colors
    BasicTextField(
        value, change, modifier.semantics { contentDescription = placeholder }, readOnly = readOnly, singleLine = single,
        minLines = minLines, maxLines = if (single) 1 else 6,
        textStyle = style.copy(color = if (readOnly) c.muted else c.ink), cursorBrush = SolidColor(c.accent),
    ) { text ->
        Box(Modifier.fillMaxWidth().clip(Radius.Card).background(c.field).padding(horizontal = Space.m, vertical = Space.m)) {
            if (value.isEmpty()) Text(placeholder, style = style, color = c.faint, maxLines = 1)
            text()
        }
    }
}

@Composable
internal fun ErrorText(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = LedgerType.caption, color = Ledger.colors.seal)
}

/** Spår 品牌字标：衬线文字搭配 a 上方象征猫爪的樱粉圆圈。 */
@Composable
internal fun SparWordmark(fontSize: TextUnit = 23.sp) {
    val c = Ledger.colors
    val style = LedgerType.title.copy(fontSize = fontSize, lineHeight = fontSize * 1.15f, fontWeight = FontWeight.SemiBold)
    val density = LocalDensity.current
    val ringSizeDp = with(density) { (fontSize.toPx() * 0.25f).toDp() }
    val ringStrokePx = with(density) { (fontSize.toPx() * 0.068f).coerceAtLeast(1.3f.dp.toPx()) }
    val topOffsetDp = with(density) { (fontSize.toPx() * 0.07f).toDp() }
    val pawColor = c.paw
    Row(
        Modifier.semantics(mergeDescendants = true) { contentDescription = "Spår" },
        verticalAlignment = Alignment.Bottom,
    ) {
        Text("Sp", style = style, color = c.ink, letterSpacing = (-0.3).sp)
        Box(contentAlignment = Alignment.TopCenter) {
            Text("a", style = style, color = c.ink)
            Canvas(Modifier.padding(top = topOffsetDp).size(ringSizeDp)) {
                drawCircle(
                    color = pawColor,
                    radius = (size.minDimension - ringStrokePx) / 2f,
                    style = Stroke(width = ringStrokePx),
                )
            }
        }
        Text("r", style = style, color = c.ink)
    }
}
