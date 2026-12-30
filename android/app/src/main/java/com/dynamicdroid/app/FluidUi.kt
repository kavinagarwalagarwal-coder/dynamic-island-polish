package com.dynamicdroid.app

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.isSystemInDarkTheme
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

import com.dynamicdroid.app.DesignTokens

/**
 * The phone's own Material 3 look: Material You colours taken from the wallpaper on Android 12+
 * (the baseline scheme on older phones), the system font and the standard Material shapes. It
 * follows the phone's light/dark setting, so the app looks like a page of the phone's Settings.
 */
@Composable
fun DynamicDroidTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = remember(dark) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else if (dark) darkColorScheme() else lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, typography = Typography(), content = content)
}

/** Colours, type and the springs every settings control moves on, read from the Material scheme. */
object Fluid {
    val background: Color @Composable get() = MaterialTheme.colorScheme.background
    val surface: Color @Composable get() = MaterialTheme.colorScheme.surfaceContainerLow
    val foreground: Color @Composable get() = MaterialTheme.colorScheme.onSurface
    val muted: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val red: Color @Composable get() = MaterialTheme.colorScheme.error
    val aqua: Color @Composable get() = MaterialTheme.colorScheme.primary
    val sheen: Color @Composable get() = MaterialTheme.colorScheme.primaryContainer
    val line: Color @Composable get() = MaterialTheme.colorScheme.outlineVariant
    val good: Color @Composable get() = MaterialTheme.colorScheme.primary
    val backdrop: Color @Composable get() = MaterialTheme.colorScheme.background
    val glass: Color @Composable get() = MaterialTheme.colorScheme.surfaceContainerLow
    val onAqua: Color @Composable get() = MaterialTheme.colorScheme.onPrimary
    /** The phone's own font: Roboto on Pixel, One UI Sans on Samsung, and so on. */
    val body = FontFamily.Default
    val mono = FontFamily.Default

    /** A press: stiff, lands on the first frame, slight overshoot. */
    fun <T> snappy() = spring<T>(dampingRatio = MotionSpecs.press.dampingRatio(), stiffness = MotionSpecs.press.stiffness())
    /** Soft and liquid: sections and content flowing in, trails the shape. */
    fun <T> liquid() = spring<T>(dampingRatio = MotionSpecs.contentIn.dampingRatio(), stiffness = MotionSpecs.contentIn.stiffness())
    /** Chip swap: an activity trades places, quick cross-fade under a move. */
    fun <T> chipSwap() = spring<T>(dampingRatio = MotionSpecs.chipSwap.dampingRatio(), stiffness = MotionSpecs.chipSwap.stiffness())
    /** Stack open: rows rise and fade in one after another. */
    fun <T> stackOpen() = spring<T>(dampingRatio = MotionSpecs.stackOpen.dampingRatio(), stiffness = MotionSpecs.stackOpen.stiffness())
    /** Bar fade: fast, no bounce, visible at once. */
    fun <T> barFade() = spring<T>(dampingRatio = MotionSpecs.barFade.dampingRatio(), stiffness = MotionSpecs.barFade.stiffness())
    /** Content trails the shell: fades in after a short beat. */
    fun <T> contentIn() = spring<T>(dampingRatio = MotionSpecs.contentIn.dampingRatio(), stiffness = MotionSpecs.contentIn.stiffness())
    /** Content leaves first, faster than the shell shrinks. */
    fun <T> contentOut() = spring<T>(dampingRatio = MotionSpecs.contentOut.dampingRatio(), stiffness = MotionSpecs.contentOut.stiffness())
    /** Shape rest: calm settle between gestures. */
    fun <T> shapeRest() = spring<T>(dampingRatio = MotionSpecs.shapeRest.dampingRatio(), stiffness = MotionSpecs.shapeRest.stiffness())

    /** Settings-style search field and chips. */
    val pill = RoundedCornerShape(28.dp)
    /** Settings-style grouped surface. */
    val card = RoundedCornerShape(20.dp)
}

/** Squashes a little under the finger and springs back with a liquid overshoot when let go. */
fun Modifier.liquidPress(source: MutableInteractionSource, pressed: Float = 0.92f): Modifier = composed {
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) pressed else 1f, Fluid.snappy(), label = "liquidPress")
    graphicsLayer { scaleX = scale; scaleY = scale }
}

/** Flows in: rises a few dp, unblurs from a slight squash and fades up, [index] steps after the
 * first item, every time [key] changes (a new page). Content trails the shape: shape lands first,
 * content fades in a beat later. Off under tests and reduced motion. */
fun Modifier.riseIn(index: Int, key: Any?, enabled: Boolean): Modifier = composed {
    val progress = remember(key) { Animatable(if (enabled) 0f else 1f) }
    LaunchedEffect(key, enabled) {
        if (!enabled) { progress.snapTo(1f); return@LaunchedEffect }
        delay((index.coerceAtMost(12) * 35L).coerceAtLeast(0L))
        progress.animateTo(1f, Fluid.stackOpen())
    }
    graphicsLayer {
        val p = progress.value
        alpha = p.coerceIn(0f, 1f)
        translationY = (1f - p) * 10.dp.toPx()
        val squash = 1f + (0.04f * p * (1f - p))
        scaleX = squash; scaleY = 1f / squash.coerceAtLeast(0.01f)
    }
}

/** A chip that lifts and glows when selected, on a chip-swap spring. */
@Composable
fun RowScope.LiquidChip(text: String, selected: Boolean = false, onClick: () -> Unit) {
    val container by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        Fluid.chipSwap(), label = "chip")
    val ink by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        Fluid.chipSwap(), label = "chipInk")
    val lifted by animateFloatAsState(if (selected) -2f else 0f, Fluid.snappy(), label = "chipLift")
    Surface(
        selected = selected,
        onClick = onClick,
        shape = Fluid.pill,
        color = container,
        contentColor = ink,
        modifier = Modifier.weight(1f).padding(horizontal = 3.dp, vertical = 3.dp).heightIn(min = 44.dp)
            .graphicsLayer { translationY = lifted }
            .semantics { contentDescription = text },
    ) {
        Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.labelLarge, color = ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A row of [LiquidChip]s. */
@Composable
fun LiquidChipRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().padding(top = DesignTokens.gapMd.dp), horizontalArrangement = Arrangement.spacedBy(DesignTokens.gapXs.dp), content = content)

/** Section header, like the phone's Settings app: small primary-coloured title. */
@Composable
fun Heading(text: String, modifier: Modifier = Modifier, top: Dp = 22.dp) = Text(
    text, modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = top, bottom = 2.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
)

@Composable
fun Note(
    text: String,
    modifier: Modifier = Modifier,
    size: Int = 13,
    color: Color? = null,
) = Text(
    text, modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp),
    style = MaterialTheme.typography.bodyMedium,
    color = color ?: MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
fun Label(text: String, modifier: Modifier = Modifier) = Text(
    text, modifier.fillMaxWidth().padding(start = 4.dp, top = 16.dp, bottom = 2.dp),
    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
)

/** A Settings-style row: title, optional supporting line, and the standard Material switch. */
@Composable
fun SettingSwitch(title: String, checked: Boolean, note: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    ListItem(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .toggleable(checked, source, ripple(), enabled, Role.Switch, onChange),
        headlineContent = { Text(title, style = MaterialTheme.typography.bodyLarge) },
        supportingContent = note?.let { { Text(it, style = MaterialTheme.typography.bodyMedium) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** A full-width Material button. */
@Composable
fun ActionButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) 0.95f else 1f, Fluid.snappy(), label = "actionPress")
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().padding(top = DesignTokens.gapSm.dp).heightIn(min = DesignTokens.touchControl.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(source, ripple(), enabled, role = Role.Button, onClick = onClick),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 2,
            textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
    }
}

/** A Material filter chip that fills its share of a row. */
@Composable
fun RowScope.Chip(text: String, selected: Boolean = false, description: String? = null, onClick: () -> Unit) {
    val container by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        Fluid.chipSwap(), label = "chip")
    val ink by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        Fluid.chipSwap(), label = "chipInk")
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) 0.95f else 1f, Fluid.snappy(), label = "chipPress")
    Surface(
        selected = selected,
        onClick = onClick,
        shape = CircleShape,
        color = container,
        contentColor = ink,
        modifier = Modifier.weight(1f).padding(horizontal = 3.dp, vertical = 3.dp).heightIn(min = 44.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(source, ripple(), role = Role.Button, onClick = onClick)
            .semantics { description?.let { contentDescription = it } },
    ) {
        Box(Modifier.padding(horizontal = 10.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.labelLarge, color = ink,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A row of [Chip]s with liquid spacing. */
@Composable
fun ChipRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().padding(top = DesignTokens.gapSm.dp), horizontalArrangement = Arrangement.spacedBy(DesignTokens.gapXs.dp), content = content)

/**
 * A titled slider over whole-number steps. The thumb follows the finger smoothly; [onChange] runs
 * each time the whole-number value changes while dragging, [onDone] when the finger lifts.
 *
 * The thumb's position lives here and is never reset while a finger is on it: [onChange] changes
 * [value] at every step, and resetting from it (or rebuilding the slider) used to cancel the drag
 * after one step, so the slider only jumped to where it was tapped. Changes from outside (a
 * profile loaded, a reset) still move it once the finger is up.
 */
@Composable
fun SliderSetting(
    title: @Composable (Int) -> String,
    value: Int,
    range: IntRange,
    spoken: @Composable (Int) -> String,
    onDone: (Int) -> Unit = {},
    onChange: (Int) -> Unit = {},
) {
    var live by remember { mutableFloatStateOf(value.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(value) { if (!dragging) live = value.toFloat() }
    val current = live.roundToInt()
    val said = spoken(current)
    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Text(title(current), Modifier.padding(start = 4.dp),
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        Slider(
            value = live,
            onValueChange = { v ->
                dragging = true
                val step = v.roundToInt()
                if (step != live.roundToInt()) onChange(step)
                live = v
            },
            onValueChangeFinished = {
                dragging = false
                live = live.roundToInt().toFloat()
                onDone(live.roundToInt())
            },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                .semantics { stateDescription = said },
        )
    }
}

/** Mutually exclusive choices, stacked or side by side, with standard Material radio buttons. */
@Composable
fun <T> Choices(options: List<Pair<T, String>>, selected: T, horizontal: Boolean = false, onSelect: (T) -> Unit) {
    val item: @Composable (Modifier, Pair<T, String>) -> Unit = { mod, (value, name) ->
        Row(
            mod.defaultMinSize(minHeight = 52.dp)
                .selectable(value == selected, role = Role.RadioButton) { onSelect(value) }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(value == selected, null)
            Spacer(Modifier.width(12.dp))
            Text(name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        }
    }
    if (horizontal) Row(Modifier.fillMaxWidth()) { options.forEach { item(Modifier.weight(1f), it) } }
    else Column(Modifier.fillMaxWidth()) { options.forEach { item(Modifier.fillMaxWidth(), it) } }
}

/** A round colour sample. */
@Composable
fun Swatch(color: Color, description: String) = Box(
    Modifier.padding(end = 10.dp).size(28.dp).background(color, CircleShape)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
        .semantics { contentDescription = description },
)

/**
 * A Settings-style group: a section header that folds its rows open on a liquid spring, then the
 * rows on a Material surface. Folded, the page stays short and calm.
 */
@Composable
fun SettingsCard(
    title: String,
    summary: String? = null,
    modifier: Modifier = Modifier,
    startOpen: Boolean = false,
    checked: Boolean? = null,
    onChecked: (Boolean) -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    var open by rememberSaveable(title) { mutableStateOf(startOpen) }
    val source = remember { MutableInteractionSource() }
    val turn by animateFloatAsState(if (open) 180f else 0f, Fluid.shapeRest(), label = "chevron")
    Column(modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .clickable(source, ripple(), role = Role.Button) { open = !open }
                .defaultMinSize(minHeight = 48.dp)
                .padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                if (summary != null) Text(summary, Modifier.padding(top = 2.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (checked != null) Switch(checked, onChecked, Modifier.padding(start = 8.dp))
            Icon(
                Icons.Filled.ExpandMore, contentDescription = null,
                modifier = Modifier.padding(start = 4.dp).size(24.dp).graphicsLayer { rotationZ = turn },
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(
            open,
            enter = expandVertically(Fluid.contentIn()) + fadeIn(Fluid.barFade()),
            exit = shrinkVertically(Fluid.contentOut()) + fadeOut(Fluid.barFade()),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 10.dp), content = content)
            }
        }
    }
}

/** Side-by-side choices, the standard Material segmented buttons. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    val index = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth().padding(top = 10.dp)) {
        options.forEachIndexed { i, (value, name) ->
            SegmentedButton(
                selected = i == index,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
                icon = {},
            ) {
                Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A chip that sizes to its text, for horizontally scrolling rows. */
@Composable
fun PillChip(text: String, selected: Boolean = false, onClick: () -> Unit) {
    val container by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        Fluid.chipSwap(), label = "pill")
    val ink by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        Fluid.chipSwap(), label = "pillInk")
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) 0.95f else 1f, Fluid.snappy(), label = "pillPress")
    Surface(
        selected = selected,
        onClick = onClick,
        shape = CircleShape,
        color = container,
        contentColor = ink,
        modifier = Modifier.padding(end = 8.dp).heightIn(min = 44.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(source, ripple(), role = Role.Button, onClick = onClick),
    ) {
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1)
        }
    }
}

/** A horizontally scrolling row of [PillChip]s with liquid spacing. */
@Composable
fun ScrollChips(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Row(modifier.fillMaxWidth().padding(top = DesignTokens.gapSm.dp).horizontalScroll(rememberScrollState()), content = content)

/** The phone's standard Material bottom navigation bar. */
@Composable
fun NavBar(items: List<Pair<String, String>>, selected: String, modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    NavigationBar(modifier = modifier) {
        items.forEach { (key, label) ->
            val icon = when (key) {
                "Home" -> Icons.Filled.Home
                "Islands" -> Icons.Filled.Widgets
                "Look" -> Icons.Filled.Palette
                else -> Icons.Filled.MoreHoriz
            }
            NavigationBarItem(
                selected = key == selected,
                onClick = { onSelect(key) },
                icon = { Icon(icon, contentDescription = null) },
                label = { Text(label, maxLines = 1) },
            )
        }
    }
}
