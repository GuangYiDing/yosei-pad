package app.yosei.pad.ui

import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.yosei.pad.input.AppShortcuts
import app.yosei.pad.input.MacKeyMap
import app.yosei.pad.input.TouchInputController

private data class MacKeyDef(
    val label: String,
    val vk: Int,
    val weight: Float = 1f,
    val accent: Boolean = false,
    val icon: ImageVector? = null
)

/**
 * Authentic iPadOS Yosei "Laptop Deck" combining:
 * - Context-aware per-Mac-app shortcut strip + IME text bar
 * - Full QWERTY Mac virtual keyboard with sticky ⌘/⌥/⌃/⇧ modifiers & arrows
 * - Multi-touch Glass Trackpad (2-finger scroll/right-click, 3-finger Spaces/Mission Control) + L/R click buttons
 */
@Composable
fun LaptopSplitDeck(
    frontAppBundleId: String?,
    stickyMods: Long,
    touchController: TouchInputController,
    onToggleStickyMod: (Long) -> Unit,
    onSendKeyTap: (macVk: Int, mods: Long) -> Unit,
    onSendText: (String) -> Unit,
    onInAppTextFocusChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val palette = LocalYoseiPalette.current
    val s = LocalYoseiStrings.current
    var imeText by remember { mutableStateOf("") }
    val (appGroupName, shortcuts) = remember(frontAppBundleId) {
        AppShortcuts.forBundle(frontAppBundleId)
    }

    val row1 = remember {
        listOf(
            MacKeyDef("Esc", MacKeyMap.KVK_ESCAPE, 1.15f, accent = true, icon = YoseiIcons.KeyEscape),
            MacKeyDef("1", MacKeyMap.KVK_1), MacKeyDef("2", MacKeyMap.KVK_2), MacKeyDef("3", MacKeyMap.KVK_3),
            MacKeyDef("4", MacKeyMap.KVK_4), MacKeyDef("5", MacKeyMap.KVK_5), MacKeyDef("6", MacKeyMap.KVK_6),
            MacKeyDef("7", MacKeyMap.KVK_7), MacKeyDef("8", MacKeyMap.KVK_8), MacKeyDef("9", MacKeyMap.KVK_9),
            MacKeyDef("0", MacKeyMap.KVK_0), MacKeyDef("-", MacKeyMap.KVK_MINUS), MacKeyDef("=", MacKeyMap.KVK_EQUALS),
            MacKeyDef("Delete", MacKeyMap.KVK_DELETE, 1.55f, accent = true, icon = YoseiIcons.KeyBackspace)
        )
    }
    val row2 = remember {
        listOf(
            MacKeyDef("Tab", MacKeyMap.KVK_TAB, 1.35f, accent = true, icon = YoseiIcons.KeyTab),
            MacKeyDef("Q", MacKeyMap.KVK_Q), MacKeyDef("W", MacKeyMap.KVK_W), MacKeyDef("E", MacKeyMap.KVK_E),
            MacKeyDef("R", MacKeyMap.KVK_R), MacKeyDef("T", MacKeyMap.KVK_T), MacKeyDef("Y", MacKeyMap.KVK_Y),
            MacKeyDef("U", MacKeyMap.KVK_U), MacKeyDef("I", MacKeyMap.KVK_I), MacKeyDef("O", MacKeyMap.KVK_O),
            MacKeyDef("P", MacKeyMap.KVK_P), MacKeyDef("[", MacKeyMap.KVK_LEFT_BRACKET), MacKeyDef("]", MacKeyMap.KVK_RIGHT_BRACKET),
            MacKeyDef("\\", MacKeyMap.KVK_BACKSLASH, 1.15f)
        )
    }
    val row3 = remember {
        listOf(
            MacKeyDef("A", MacKeyMap.KVK_A), MacKeyDef("S", MacKeyMap.KVK_S), MacKeyDef("D", MacKeyMap.KVK_D),
            MacKeyDef("F", MacKeyMap.KVK_F), MacKeyDef("G", MacKeyMap.KVK_G), MacKeyDef("H", MacKeyMap.KVK_H),
            MacKeyDef("J", MacKeyMap.KVK_J), MacKeyDef("K", MacKeyMap.KVK_K), MacKeyDef("L", MacKeyMap.KVK_L),
            MacKeyDef(";", MacKeyMap.KVK_SEMICOLON), MacKeyDef("'", MacKeyMap.KVK_APOSTROPHE),
            MacKeyDef("Return", MacKeyMap.KVK_RETURN, 2.0f, accent = true, icon = YoseiIcons.KeyReturn)
        )
    }
    val row4 = remember {
        listOf(
            MacKeyDef("Z", MacKeyMap.KVK_Z), MacKeyDef("X", MacKeyMap.KVK_X), MacKeyDef("C", MacKeyMap.KVK_C),
            MacKeyDef("V", MacKeyMap.KVK_V), MacKeyDef("B", MacKeyMap.KVK_B), MacKeyDef("N", MacKeyMap.KVK_N),
            MacKeyDef("M", MacKeyMap.KVK_M), MacKeyDef(",", MacKeyMap.KVK_COMMA), MacKeyDef(".", MacKeyMap.KVK_PERIOD),
            MacKeyDef("/", MacKeyMap.KVK_SLASH),
            MacKeyDef("Up", MacKeyMap.KVK_UP_ARROW, 1.05f, accent = true, icon = YoseiIcons.ArrowUp)
        )
    }

    Surface(
        color = palette.bgBase.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Top strip: Context-aware per-app shortcuts + IME quick send
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = palette.accentSoft,
                    border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = appGroupName,
                        color = palette.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    shortcuts.forEach { sc ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = palette.surfaceElevated,
                            border = BorderStroke(1.dp, palette.borderSubtle),
                            modifier = Modifier.clickable {
                                onSendKeyTap(sc.macVk, sc.mods)
                            }
                        ) {
                            Text(
                                text = sc.label,
                                color = palette.textPrimary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                // IME text send box (for Chinese / system keyboard input)
                Row(
                    modifier = Modifier
                        .width(230.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.surfaceGlass)
                        .border(1.dp, palette.borderSubtle, RoundedCornerShape(9.dp))
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (imeText.isEmpty()) {
                            Text(
                                text = s.textInputPlaceholder,
                                color = palette.textSecondary.copy(alpha = 0.65f),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = imeText,
                            onValueChange = { imeText = it },
                            singleLine = true,
                            textStyle = TextStyle(color = palette.textPrimary, fontSize = 12.sp),
                            cursorBrush = SolidColor(palette.accent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { onInAppTextFocusChanged(it.isFocused) }
                        )
                    }
                    if (imeText.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = s.sendText,
                            color = palette.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable {
                                onSendText(imeText)
                                imeText = ""
                            }
                        )
                    }
                }
            }

            // Main deck split: Left 66% full Mac QWERTY keyboard, Right 34% Glass Trackpad
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Full Mac Keyboard
                Column(
                    modifier = Modifier
                        .weight(0.66f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    KeyRow(row1, stickyMods, onSendKeyTap, Modifier.weight(1f))
                    KeyRow(row2, stickyMods, onSendKeyTap, Modifier.weight(1f))
                    KeyRow(row3, stickyMods, onSendKeyTap, Modifier.weight(1f))
                    KeyRow(row4, stickyMods, onSendKeyTap, Modifier.weight(1f))

                    // Bottom modifier + space + arrows row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        ModKeyCap(YoseiIcons.KeyControl, "Control", MacKeyMap.MOD_CONTROL, stickyMods, onToggleStickyMod, Modifier.weight(1.1f))
                        ModKeyCap(YoseiIcons.KeyOption, "Option", MacKeyMap.MOD_OPTION, stickyMods, onToggleStickyMod, Modifier.weight(1.1f))
                        ModKeyCap(YoseiIcons.KeyShift, "Shift", MacKeyMap.MOD_SHIFT, stickyMods, onToggleStickyMod, Modifier.weight(1.2f))
                        ModKeyCap(YoseiIcons.KeyCommand, "Command", MacKeyMap.MOD_COMMAND, stickyMods, onToggleStickyMod, Modifier.weight(1.3f))
                        KeyCap(
                            label = "Space",
                            accent = false,
                            onClick = { onSendKeyTap(MacKeyMap.KVK_SPACE, stickyMods) },
                            modifier = Modifier.weight(4.2f)
                        )
                        KeyCap(
                            label = "Left",
                            icon = YoseiIcons.ArrowLeft,
                            accent = true,
                            onClick = { onSendKeyTap(MacKeyMap.KVK_LEFT_ARROW, stickyMods) },
                            modifier = Modifier.weight(1f)
                        )
                        KeyCap(
                            label = "Down",
                            icon = YoseiIcons.ArrowDown,
                            accent = true,
                            onClick = { onSendKeyTap(MacKeyMap.KVK_DOWN_ARROW, stickyMods) },
                            modifier = Modifier.weight(1f)
                        )
                        KeyCap(
                            label = "Right",
                            icon = YoseiIcons.ArrowRight,
                            accent = true,
                            onClick = { onSendKeyTap(MacKeyMap.KVK_RIGHT_ARROW, stickyMods) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Multi-touch Glass Trackpad + L/R click buttons
                Column(
                    modifier = Modifier
                        .weight(0.34f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(palette.surfaceElevated.copy(alpha = 0.85f))
                            .border(1.dp, palette.borderSubtle, RoundedCornerShape(16.dp))
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                View(ctx).apply {
                                    setOnTouchListener { v, ev ->
                                        touchController.onTouchEvent(ev, v.width, v.height, forceTrackpad = true)
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                        Text(
                            text = "Trackpad · 2-finger Scroll · 3-finger Spaces",
                            color = palette.textSecondary.copy(alpha = 0.45f),
                            fontSize = 10.sp,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 6.dp)
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = palette.surfaceElevated,
                            border = BorderStroke(1.dp, palette.borderSubtle),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clickable { touchController.triggerClick(0) }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(s.leftClick, color = palette.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = palette.surfaceElevated,
                            border = BorderStroke(1.dp, palette.borderSubtle),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clickable { touchController.triggerClick(1) }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(s.rightClick, color = palette.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyRow(
    keys: List<MacKeyDef>,
    stickyMods: Long,
    onSendKeyTap: (Int, Long) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        keys.forEach { k ->
            KeyCap(
                label = k.label,
                icon = k.icon,
                accent = k.accent,
                onClick = { onSendKeyTap(k.vk, stickyMods) },
                modifier = Modifier.weight(k.weight)
            )
        }
    }
}

@Composable
private fun KeyCap(
    label: String,
    accent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null
) {
    val palette = LocalYoseiPalette.current
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = if (accent) palette.surfaceElevated else palette.surfaceGlass,
        border = BorderStroke(1.dp, if (accent) palette.accent.copy(alpha = 0.28f) else palette.borderSubtle),
        modifier = modifier
            .fillMaxHeight()
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 2.dp)) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (accent) palette.accent else palette.textPrimary,
                    modifier = Modifier.size(16.dp)
                )
            } else {
                Text(
                    text = label,
                    color = if (accent) palette.accent else palette.textPrimary,
                    fontSize = if (label.length > 2) 11.sp else 13.sp,
                    fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ModKeyCap(
    icon: ImageVector,
    contentDesc: String,
    bit: Long,
    stickyMods: Long,
    onToggle: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalYoseiPalette.current
    val active = (stickyMods and bit) != 0L
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = if (active) palette.accent else palette.surfaceElevated,
        border = BorderStroke(1.dp, if (active) palette.accent else palette.borderSubtle),
        modifier = modifier
            .fillMaxHeight()
            .clickable { onToggle(bit) }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDesc,
                tint = if (active) Color(0xFF14110D) else palette.textPrimary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
