package app.yosei.pad.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yosei.pad.input.GamepadSnapshot
import kotlin.math.hypot

/**
 * Virtual On-Screen Game Controller (§10 & plate 08-controller.png):
 * - Supports Xbox (A/B/X/Y) & PlayStation (✕/○/□/△) skins
 * - Supports 3 placements: Overlay on Mac screen, Dedicated Controller-Only screen, or Offline Tryout Sandbox
 */
@Composable
fun ScreenGamepadOverlay(
    skin: ControllerSkin,
    isDedicatedScreen: Boolean,
    title: String?,
    onSnapshot: (GamepadSnapshot) -> Unit,
    onHaptic: () -> Unit,
    onClose: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalYoseiPalette.current
    var snap by remember { mutableStateOf(GamepadSnapshot()) }

    fun updateSnap(transform: (GamepadSnapshot) -> GamepadSnapshot) {
        val next = transform(snap)
        if (next != snap) {
            snap = next
            onSnapshot(next)
        }
    }

    fun setBit(bit: Int, down: Boolean) {
        if (down) onHaptic()
        updateSnap { s ->
            val b = if (down) (s.buttons or bit) else (s.buttons and bit.inv())
            s.copy(buttons = b)
        }
    }

    val bgColor = if (isDedicatedScreen) Color(0xFF0A0A0D) else Color.Transparent
    val btnBg = if (isDedicatedScreen) Color(0xFF1F1F26) else Color.Black.copy(alpha = 0.45f)
    val btnBorder = Color.White.copy(alpha = if (isDedicatedScreen) 0.22f else 0.35f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor)
            .then(if (isDedicatedScreen) Modifier.systemBarsPadding() else Modifier)
            .padding(horizontal = 24.dp, vertical = 18.dp)
    ) {
        // Top header for Dedicated Controller-Only or Offline Sandbox mode
        if (isDedicatedScreen) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title ?: "${skin.label} Controller",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "DualSense HID · L(${"%.1f".format(snap.leftX)}, ${"%.1f".format(snap.leftY)}) R(${"%.1f".format(snap.rightX)}, ${"%.1f".format(snap.rightY)}) · BTN 0x${snap.buttons.toString(16)}",
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                if (onClose != null) {
                    Surface(
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.14f),
                        modifier = Modifier
                            .size(38.dp)
                            .clickable(onClick = onClose)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // Shoulder Triggers (L2/L1 & R1/R2)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(top = if (isDedicatedScreen) 64.dp else 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PadShoulderBtn("L2", btnBg, btnBorder, palette.accent) { down ->
                    if (down) onHaptic()
                    updateSnap { it.copy(leftTrigger = if (down) 1f else 0f) }
                }
                PadShoulderBtn("L1", btnBg, btnBorder, palette.accent) { down -> setBit(1 shl 4, down) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PadShoulderBtn("R1", btnBg, btnBorder, palette.accent) { down -> setBit(1 shl 5, down) }
                PadShoulderBtn("R2", btnBg, btnBorder, palette.accent) { down ->
                    if (down) onHaptic()
                    updateSnap { it.copy(rightTrigger = if (down) 1f else 0f) }
                }
            }
        }

        // Bottom Controls: Left Stick + D-Pad | Center Menu | Right Face Buttons + Right Stick
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            // Left cluster: Analog stick + D-Pad
            Row(
                horizontalArrangement = Arrangement.spacedBy(22.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                VirtualThumbStick(
                    label = "L",
                    accent = palette.accent,
                    bg = btnBg,
                    border = btnBorder,
                    onMove = { x, y -> updateSnap { it.copy(leftX = x, leftY = y) } }
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PadIconBtn(YoseiIcons.DpadUp, "Up", btnBg, btnBorder, Color.White, 44) { setBit(1 shl 10, it) }
                    Row(horizontalArrangement = Arrangement.spacedBy(38.dp)) {
                        PadIconBtn(YoseiIcons.DpadLeft, "Left", btnBg, btnBorder, Color.White, 44) { setBit(1 shl 12, it) }
                        PadIconBtn(YoseiIcons.DpadRight, "Right", btnBg, btnBorder, Color.White, 44) { setBit(1 shl 13, it) }
                    }
                    PadIconBtn(YoseiIcons.DpadDown, "Down", btnBg, btnBorder, Color.White, 44) { setBit(1 shl 11, it) }
                }
            }

            // Center Select / Start buttons
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 16.dp)) {
                PadShoulderBtn(if (skin == ControllerSkin.XBOX) "VIEW" else "SHARE", btnBg, btnBorder, palette.accent) {
                    setBit(1 shl 6, it)
                }
                PadShoulderBtn(if (skin == ControllerSkin.XBOX) "MENU" else "OPT", btnBg, btnBorder, palette.accent) {
                    setBit(1 shl 7, it)
                }
            }

            // Right cluster: Right stick + Face buttons (Xbox or PlayStation)
            Row(
                horizontalArrangement = Arrangement.spacedBy(22.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                VirtualThumbStick(
                    label = "R",
                    accent = palette.accent,
                    bg = btnBg,
                    border = btnBorder,
                    onMove = { x, y -> updateSnap { it.copy(rightX = x, rightY = y) } }
                )

                val topCol = if (skin == ControllerSkin.XBOX) Color(0xFFF5C542) else Color(0xFF4CD99B)
                val leftCol = if (skin == ControllerSkin.XBOX) Color(0xFF4CAEE8) else Color(0xFFE684C4)
                val rightCol = if (skin == ControllerSkin.XBOX) Color(0xFFEF5B5B) else Color(0xFFFF6B6B)
                val botCol = if (skin == ControllerSkin.XBOX) Color(0xFF52CC7A) else Color(0xFF7CA7FF)

                if (skin == ControllerSkin.XBOX) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        PadActionBtn("Y", btnBg, btnBorder, topCol, 52) { setBit(1 shl 3, it) }
                        Row(horizontalArrangement = Arrangement.spacedBy(44.dp)) {
                            PadActionBtn("X", btnBg, btnBorder, leftCol, 52) { setBit(1 shl 2, it) }
                            PadActionBtn("B", btnBg, btnBorder, rightCol, 52) { setBit(1 shl 1, it) }
                        }
                        PadActionBtn("A", btnBg, btnBorder, botCol, 52) { setBit(1 shl 0, it) }
                    }
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        PadIconBtn(YoseiIcons.PsTriangle, "Triangle", btnBg, btnBorder, topCol, 52) { setBit(1 shl 3, it) }
                        Row(horizontalArrangement = Arrangement.spacedBy(44.dp)) {
                            PadIconBtn(YoseiIcons.PsSquare, "Square", btnBg, btnBorder, leftCol, 52) { setBit(1 shl 2, it) }
                            PadIconBtn(YoseiIcons.PsCircle, "Circle", btnBg, btnBorder, rightCol, 52) { setBit(1 shl 1, it) }
                        }
                        PadIconBtn(YoseiIcons.PsCross, "Cross", btnBg, btnBorder, botCol, 52) { setBit(1 shl 0, it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PadShoulderBtn(
    label: String,
    bg: Color,
    border: Color,
    accent: Color,
    onPressChanged: (Boolean) -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (pressed) accent else bg)
            .border(1.dp, if (pressed) accent else border, RoundedCornerShape(14.dp))
            .pointerInput(label) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        onPressChanged(true)
                        tryAwaitRelease()
                        pressed = false
                        onPressChanged(false)
                    }
                )
            }
            .padding(horizontal = 20.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PadIconBtn(
    icon: ImageVector,
    contentDesc: String,
    bg: Color,
    border: Color,
    tint: Color,
    sizeDp: Int,
    onPressChanged: (Boolean) -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(if (pressed) tint.copy(alpha = 0.85f) else bg)
            .border(1.5.dp, if (pressed) tint else border, CircleShape)
            .pointerInput(contentDesc) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        onPressChanged(true)
                        tryAwaitRelease()
                        pressed = false
                        onPressChanged(false)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDesc,
            tint = if (pressed) Color.Black else tint,
            modifier = Modifier.size((sizeDp * 0.48f).dp)
        )
    }
}

@Composable
private fun PadActionBtn(
    label: String,
    bg: Color,
    border: Color,
    tint: Color,
    sizeDp: Int,
    onPressChanged: (Boolean) -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(if (pressed) tint.copy(alpha = 0.85f) else bg)
            .border(1.5.dp, if (pressed) tint else border, CircleShape)
            .pointerInput(label) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        onPressChanged(true)
                        tryAwaitRelease()
                        pressed = false
                        onPressChanged(false)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (pressed) Color.Black else tint, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun VirtualThumbStick(
    label: String,
    accent: Color,
    bg: Color,
    border: Color,
    onMove: (x: Float, y: Float) -> Unit
) {
    var knob by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier = Modifier
            .size(136.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.5.dp, border, CircleShape)
            .pointerInput(label) {
                val maxR = size.width * 0.36f
                detectDragGestures(
                    onDragEnd = {
                        knob = Offset.Zero
                        onMove(0f, 0f)
                    },
                    onDragCancel = {
                        knob = Offset.Zero
                        onMove(0f, 0f)
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val raw = knob + dragAmount
                        val dist = hypot(raw.x, raw.y)
                        knob = if (dist > maxR && dist > 0f) {
                            Offset(raw.x / dist * maxR, raw.y / dist * maxR)
                        } else raw
                        onMove((knob.x / maxR).coerceIn(-1f, 1f), (knob.y / maxR).coerceIn(-1f, 1f))
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(
                color = accent.copy(alpha = 0.82f),
                radius = 28.dp.toPx(),
                center = center + knob
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.45f),
                radius = 28.dp.toPx(),
                center = center + knob,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx())
            )
        }
    }
}
