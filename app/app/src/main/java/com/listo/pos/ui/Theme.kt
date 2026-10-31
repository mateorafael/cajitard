package com.listo.pos.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Brand palette: deep teal + warm amber on a soft neutral. Text pairs are WCAG AA or better. */
object C {
    val Ink = Color(0xFF16212B); val Paper = Color(0xFFFFFFFF); val Bg = Color(0xFFF3F4F1)
    val Primary = Color(0xFF0F6E66); val PrimaryDark = Color(0xFF0B524C); val PrimarySoft = Color(0xFFDDF0EC); val OnPrimary = Color.White
    val Accent = Color(0xFFF2A33A); val AccentSoft = Color(0xFFFFF1DC)
    val Ok = Color(0xFF15803D); val Warn = Color(0xFF9A5B00); val WarnBg = Color(0xFFFFF1DC); val Danger = Color(0xFFB42318)
    val Muted = Color(0xFF55606B)         // secondary text / unselected buttons (white text OK)
    fun Cats(i: Int) = cats[i % cats.size]
    val Line = Color(0xFFE6E8E3); val Chip = Color(0xFFEDEFEA)
    val cats = listOf(Color(0xFF0F6E66), Color(0xFF3B5BDB), Color(0xFFC2410C), Color(0xFF7C3AED), Color(0xFFBE185D), Color(0xFF15803D))
}

val Bubble = RoundedCornerShape(22.dp)
val CardShape = RoundedCornerShape(24.dp)
const val TAP = 80 // dp; never below 64

/** Prices: bold with tabular figures so columns of amounts line up. */
val PriceStyle = TextStyle(fontWeight = FontWeight.ExtraBold, fontFeatureSettings = "tnum", letterSpacing = (-0.2).sp)

@Composable
fun ListoTheme(content: @Composable () -> Unit) {
    val base = Typography()
    MaterialTheme(
        colorScheme = lightColorScheme(primary = C.Primary, onPrimary = C.OnPrimary, primaryContainer = C.PrimarySoft, onPrimaryContainer = C.PrimaryDark,
            secondary = C.Accent, onSecondary = C.Ink, secondaryContainer = C.AccentSoft, background = C.Bg, onBackground = C.Ink,
            surface = C.Paper, onSurface = C.Ink, surfaceVariant = C.Chip, onSurfaceVariant = C.Muted, outline = Color(0xFFC9CDC5),
            outlineVariant = C.Line, error = C.Danger, surfaceContainerHigh = C.Paper, surfaceContainerHighest = C.Paper),
        shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp), large = CardShape, extraLarge = RoundedCornerShape(28.dp)),
        typography = base.copy(
            bodyLarge = base.bodyLarge.copy(fontSize = 19.sp, lineHeight = 26.sp),
            bodyMedium = base.bodyMedium.copy(fontSize = 17.sp),
            titleLarge = base.titleLarge.copy(fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
            titleMedium = base.titleMedium.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
            headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp),
            labelLarge = base.labelLarge.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold)),
        content = content)
}

/** Gentle press-scale used by every big tappable surface. */
@Composable
fun pressScale(source: MutableInteractionSource): Float {
    val pressed by source.collectIsPressedAsState()
    return animateFloatAsState(if (pressed) 0.95f else 1f, spring(dampingRatio = 0.55f, stiffness = 600f), label = "press").value
}

/** Big rounded button. [label] doubles as the accessibility description. */
@Composable
fun BubbleButton(label: String, modifier: Modifier = Modifier, color: Color = C.Primary, textColor: Color = Color.White, enabled: Boolean = true,
                 sub: String? = null, minH: Int = TAP, icon: ImageVector? = null, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val s = pressScale(src)
    Button(onClick = onClick, enabled = enabled, shape = Bubble, interactionSource = src,
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = textColor, disabledContainerColor = Color(0xFFDCDFDA), disabledContentColor = Color(0xFF6B7178)),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = if (color == C.Paper) 1.dp else 0.dp, pressedElevation = 0.dp),
        border = if (color == C.Paper) BorderStroke(1.dp, C.Line) else null,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        modifier = modifier.graphicsLayer { scaleX = s; scaleY = s }.heightIn(min = minH.dp).semantics { contentDescription = listOfNotNull(label, sub).joinToString(". "); role = Role.Button }) {
        if (icon != null) { Icon(icon, null, Modifier.size(28.dp)); Spacer(Modifier.width(10.dp)) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, fontSize = 21.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2)
            if (sub != null) Text(sub, fontSize = 17.sp, textAlign = TextAlign.Center, maxLines = 1, style = PriceStyle.copy(fontWeight = FontWeight.SemiBold))
        }
    }
}

@Composable
fun OutlineBubble(label: String, modifier: Modifier = Modifier, icon: ImageVector? = null, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val s = pressScale(src)
    OutlinedButton(onClick = onClick, shape = Bubble, border = BorderStroke(2.dp, C.Primary), interactionSource = src,
        colors = ButtonDefaults.outlinedButtonColors(containerColor = C.Paper),
        modifier = modifier.graphicsLayer { scaleX = s; scaleY = s }.heightIn(min = TAP.dp).semantics { contentDescription = label }) {
        if (icon != null) { Icon(icon, null, Modifier.size(26.dp), tint = C.Primary); Spacer(Modifier.width(8.dp)) }
        Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = C.Primary, textAlign = TextAlign.Center)
    }
}

/** Round icon-only button with an 80dp touch target. */
@Composable
fun RoundIcon(icon: ImageVector, desc: String, modifier: Modifier = Modifier, bg: Color = C.Chip, tint: Color = C.Ink, visual: Int = 56, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val s = pressScale(src)
    Box(modifier.size(TAP.dp).semantics { contentDescription = desc; role = Role.Button }
        .clickable(interactionSource = src, indication = null, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(visual.dp).graphicsLayer { scaleX = s; scaleY = s }.clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint, modifier = Modifier.size((visual * 0.5f).dp))
        }
    }
}

/** Brand mark: rounded teal square with a receipt glyph. */
@Composable
fun Logo(size: Int = 44) = Box(Modifier.size(size.dp).shadow(3.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp))
    .background(Brush.linearGradient(listOf(Color(0xFF14918A), C.PrimaryDark))), contentAlignment = Alignment.Center) {
    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.listo.pos.R.drawable.ic_fg), null, Modifier.size((size * 1.45f).dp))
}

/** Top app bar for inner screens: back arrow + title. */
@Composable
fun BackBar(title: String, back: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Surface(color = C.Paper, shadowElevation = 2.dp) {
        Row(Modifier.fillMaxWidth().heightIn(min = 88.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(Icons.AutoMirrored.Rounded.ArrowBack, back, bg = C.Chip, onClick = onBack)
            Spacer(Modifier.width(8.dp))
            Text(title, style = MaterialTheme.typography.titleLarge, color = C.Ink, modifier = Modifier.weight(1f).semantics { heading() })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { actions() }
            Spacer(Modifier.width(8.dp))
        }
    }
}

/** Calm status chip (used for "DGII: falta configurar"). */
@Composable
fun Banner(text: String, action: String? = null, onClick: (() -> Unit)? = null) {
    Surface(onClick = { onClick?.invoke() }, shape = RoundedCornerShape(50), color = C.AccentSoft, border = BorderStroke(1.dp, Color(0xFFF5D7A8)),
        modifier = Modifier.heightIn(min = 56.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Row(Modifier.padding(start = 12.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(C.Accent))
            Spacer(Modifier.width(10.dp))
            Text(text, color = C.Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            if (action != null) {
                Spacer(Modifier.width(10.dp))
                Box(Modifier.clip(RoundedCornerShape(50)).background(C.Paper).padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Text(action, color = C.Warn, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, numeric: Boolean = false, password: Boolean = false, help: String? = null, error: String? = null, big: Boolean = false) {
    OutlinedTextField(value, onChange, label = { Text(label, fontSize = 18.sp) }, singleLine = true, isError = error != null,
        supportingText = (error ?: help)?.let { { Text(it, fontSize = 16.sp, color = if (error != null) C.Danger else C.Muted) } },
        textStyle = if (big) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.bodyLarge,
        shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = C.Paper, unfocusedContainerColor = C.Paper, unfocusedBorderColor = Color(0xFFD5D9D1)),
        visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = when { numeric -> androidx.compose.ui.text.input.KeyboardType.Decimal; password -> androidx.compose.ui.text.input.KeyboardType.Password; else -> androidx.compose.ui.text.input.KeyboardType.Text }),
        modifier = modifier.fillMaxWidth().heightIn(min = 64.dp))
}

/** Numeric keypad: digits + decimal + delete. */
@Composable
fun Keypad(onKey: (Char) -> Unit, del: String, modifier: Modifier = Modifier) {
    val rows = listOf("123", "456", "789", ".0⌫")
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { r -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            r.forEach { c ->
                val src = remember { MutableInteractionSource() }; val s = pressScale(src)
                Surface(onClick = { onKey(c) }, interactionSource = src, shape = RoundedCornerShape(18.dp), color = if (c == '⌫') C.Chip else C.Paper,
                    border = BorderStroke(1.dp, C.Line), shadowElevation = if (c == '⌫') 0.dp else 1.dp,
                    modifier = Modifier.weight(1f).height(TAP.dp).graphicsLayer { scaleX = s; scaleY = s }.semantics { contentDescription = if (c == '⌫') del else c.toString() }) {
                    Box(contentAlignment = Alignment.Center) {
                        if (c == '⌫') Icon(Icons.AutoMirrored.Rounded.Backspace, null, Modifier.size(30.dp), tint = C.Ink)
                        else Text(c.toString(), fontSize = 30.sp, fontWeight = FontWeight.SemiBold, color = C.Ink)
                    }
                }
            }
        } }
    }
}

/** White rounded card with subtle elevation. */
@Composable
fun CardBox(modifier: Modifier = Modifier, pad: Int = 16, content: @Composable ColumnScope.() -> Unit) =
    Surface(modifier, shape = CardShape, color = C.Paper, shadowElevation = 1.dp, border = BorderStroke(1.dp, C.Line)) { Column(Modifier.padding(pad.dp), content = content) }

@Composable
fun Section(title: String) = Text(title, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp).semantics { heading() })

@Composable
fun Para(text: String, color: Color = C.Ink) = Text(text, fontSize = 18.sp, color = color, lineHeight = 25.sp, modifier = Modifier.padding(vertical = 4.dp))
