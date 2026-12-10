package app.yosei.pad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Pure vector icon library for Yosei Pad (SF-Symbols-inspired 24x24 geometry).
 * Zero emoji characters and zero font/Unicode glyphs are used as icons anywhere in the app.
 */
object YoseiIcons {

    private fun strokedIcon(
        name: String,
        strokeWidth: Float = 1.9f,
        block: PathBuilder.() -> Unit
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block
        )
    }.build()

    private fun filledIcon(
        name: String,
        block: PathBuilder.() -> Unit
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            pathBuilder = block
        )
    }.build()

    // --- Top Control Bar & General Actions ---

    /** Dictation waveform (5 crisp vertical bars) */
    val Waveform: ImageVector by lazy {
        strokedIcon("Waveform", 2.0f) {
            moveTo(4f, 10f); lineTo(4f, 14f)
            moveTo(8f, 7f); lineTo(8f, 17f)
            moveTo(12f, 4.5f); lineTo(12f, 19.5f)
            moveTo(16f, 7.5f); lineTo(16f, 16.5f)
            moveTo(20f, 10f); lineTo(20f, 14f)
        }
    }

    /** Direct touch pointer arrow */
    val PointerDirect: ImageVector by lazy {
        strokedIcon("PointerDirect", 1.9f) {
            moveTo(6f, 4.5f)
            lineTo(18.5f, 12.2f)
            lineTo(13.0f, 13.4f)
            lineTo(10.8f, 19.0f)
            close()
            moveTo(13.2f, 13.6f)
            lineTo(17.5f, 18.0f)
        }
    }

    /** Trackpad cursor surface */
    val PointerTrackpad: ImageVector by lazy {
        strokedIcon("PointerTrackpad", 1.85f) {
            // Rounded rectangle trackpad
            moveTo(5f, 5f); lineTo(19f, 5f); quadTo(21f, 5f, 21f, 7f)
            lineTo(21f, 17f); quadTo(21f, 19f, 19f, 19f)
            lineTo(5f, 19f); quadTo(3f, 19f, 3f, 17f)
            lineTo(3f, 7f); quadTo(3f, 5f, 5f, 5f); close()
            // Subtle bottom divider line
            moveTo(3f, 15f); lineTo(21f, 15f)
            moveTo(12f, 15f); lineTo(12f, 19f)
        }
    }

    /** Keyboard outline with keys & spacebar */
    val Keyboard: ImageVector by lazy {
        strokedIcon("Keyboard", 1.8f) {
            moveTo(4.5f, 6f); lineTo(19.5f, 6f); quadTo(21.5f, 6f, 21.5f, 8f)
            lineTo(21.5f, 16f); quadTo(21.5f, 18f, 19.5f, 18f)
            lineTo(4.5f, 18f); quadTo(2.5f, 18f, 2.5f, 16f)
            lineTo(2.5f, 8f); quadTo(2.5f, 6f, 4.5f, 6f); close()
            // Top key row
            moveTo(6f, 9.5f); lineTo(7.2f, 9.5f)
            moveTo(10f, 9.5f); lineTo(11.2f, 9.5f)
            moveTo(13.8f, 9.5f); lineTo(15f, 9.5f)
            moveTo(17.5f, 9.5f); lineTo(18.5f, 9.5f)
            // Middle key row
            moveTo(6.5f, 12.2f); lineTo(7.7f, 12.2f)
            moveTo(10.5f, 12.2f); lineTo(11.7f, 12.2f)
            moveTo(14.3f, 12.2f); lineTo(15.5f, 12.2f)
            moveTo(17.5f, 12.2f); lineTo(18.5f, 12.2f)
            // Spacebar
            moveTo(8f, 15f); lineTo(16f, 15f)
        }
    }

    /** Hide / dismiss keyboard (keyboard + downward chevron) */
    val KeyboardHide: ImageVector by lazy {
        strokedIcon("KeyboardHide", 1.8f) {
            moveTo(4.5f, 4f); lineTo(19.5f, 4f); quadTo(21f, 4f, 21f, 5.5f)
            lineTo(21f, 12.5f); quadTo(21f, 14f, 19.5f, 14f)
            lineTo(4.5f, 14f); quadTo(3f, 14f, 3f, 12.5f)
            lineTo(3f, 5.5f); quadTo(3f, 4f, 4.5f, 4f); close()
            moveTo(7f, 7.5f); lineTo(8.5f, 7.5f)
            moveTo(11.2f, 7.5f); lineTo(12.8f, 7.5f)
            moveTo(15.5f, 7.5f); lineTo(17f, 7.5f)
            moveTo(8.5f, 11f); lineTo(15.5f, 11f)
            // Down chevron
            moveTo(9f, 17.5f); lineTo(12f, 20.5f); lineTo(15f, 17.5f)
        }
    }

    /** Paste clipboard (Mac paste action) */
    val PasteClipboard: ImageVector by lazy {
        strokedIcon("PasteClipboard", 1.8f) {
            // Clip tab
            moveTo(9f, 4f); lineTo(15f, 4f); quadTo(16f, 4f, 16f, 5f)
            lineTo(16f, 6.2f); quadTo(16f, 7.2f, 15f, 7.2f)
            lineTo(9f, 7.2f); quadTo(8f, 7.2f, 8f, 6.2f)
            lineTo(8f, 5f); quadTo(8f, 4f, 9f, 4f); close()
            // Board body
            moveTo(16f, 5.5f); lineTo(17.5f, 5.5f); quadTo(19f, 5.5f, 19f, 7f)
            lineTo(19f, 19f); quadTo(19f, 20.5f, 17.5f, 20.5f)
            lineTo(6.5f, 20.5f); quadTo(5f, 20.5f, 5f, 19f)
            lineTo(5f, 7f); quadTo(5f, 5.5f, 6.5f, 5.5f); lineTo(8f, 5.5f)
            // Text lines
            moveTo(8.5f, 11.5f); lineTo(15.5f, 11.5f)
            moveTo(8.5f, 15.2f); lineTo(13.5f, 15.2f)
        }
    }

    /** macOS Menu Bar edge toggle (screen frame + top bar line) */
    val MenuBarEdge: ImageVector by lazy {
        strokedIcon("MenuBarEdge", 1.8f) {
            moveTo(4.5f, 5f); lineTo(19.5f, 5f); quadTo(21f, 5f, 21f, 6.5f)
            lineTo(21f, 17.5f); quadTo(21f, 19f, 19.5f, 19f)
            lineTo(4.5f, 19f); quadTo(3f, 19f, 3f, 17.5f)
            lineTo(3f, 6.5f); quadTo(3f, 5f, 4.5f, 5f); close()
            moveTo(3.5f, 8.8f); lineTo(20.5f, 8.8f)
        }
    }

    /** Display screen indicator */
    val DisplayScreen: ImageVector by lazy {
        strokedIcon("DisplayScreen", 1.8f) {
            moveTo(4.5f, 5f); lineTo(19.5f, 5f); quadTo(21f, 5f, 21f, 6.5f)
            lineTo(21f, 15.5f); quadTo(21f, 17f, 19.5f, 17f)
            lineTo(4.5f, 17f); quadTo(3f, 17f, 3f, 15.5f)
            lineTo(3f, 6.5f); quadTo(3f, 5f, 4.5f, 5f); close()
            moveTo(9f, 20f); lineTo(15f, 20f)
            moveTo(12f, 17f); lineTo(12f, 20f)
        }
    }

    /** Disconnect remote screen (screen with diagonal slash, matching iOS Yosei) */
    val DisconnectScreen: ImageVector by lazy {
        strokedIcon("DisconnectScreen", 1.8f) {
            moveTo(7.5f, 5.5f); lineTo(19f, 5.5f); quadTo(20.5f, 5.5f, 20.5f, 7f)
            lineTo(20.5f, 15.5f)
            moveTo(16.5f, 17.5f); lineTo(5f, 17.5f); quadTo(3.5f, 17.5f, 3.5f, 16f)
            lineTo(3.5f, 7f); quadTo(3.5f, 6.2f, 4.1f, 5.8f)
            moveTo(4.2f, 4.2f); lineTo(19.8f, 19.8f)
        }
    }

    /** macOS Dock edge toggle (screen frame + bottom floating dock bar) */
    val DockEdge: ImageVector by lazy {
        strokedIcon("DockEdge", 1.8f) {
            moveTo(4.5f, 5f); lineTo(19.5f, 5f); quadTo(21f, 5f, 21f, 6.5f)
            lineTo(21f, 17.5f); quadTo(21f, 19f, 19.5f, 19f)
            lineTo(4.5f, 19f); quadTo(3f, 19f, 3f, 17.5f)
            lineTo(3f, 6.5f); quadTo(3f, 5f, 4.5f, 5f); close()
            // Floating Dock pill inside bottom of display
            moveTo(7.5f, 15.8f); lineTo(16.5f, 15.8f)
        }
    }

    /** Three horizontal dots (More / Session Panel) */
    val MoreHoriz: ImageVector by lazy {
        filledIcon("MoreHoriz") {
            // Left dot (6, 12) r=1.8
            moveTo(7.8f, 12f)
            arcTo(1.8f, 1.8f, 0f, true, true, 4.2f, 12f)
            arcTo(1.8f, 1.8f, 0f, true, true, 7.8f, 12f)
            // Center dot (12, 12) r=1.8
            moveTo(13.8f, 12f)
            arcTo(1.8f, 1.8f, 0f, true, true, 10.2f, 12f)
            arcTo(1.8f, 1.8f, 0f, true, true, 13.8f, 12f)
            // Right dot (18, 12) r=1.8
            moveTo(19.8f, 12f)
            arcTo(1.8f, 1.8f, 0f, true, true, 16.2f, 12f)
            arcTo(1.8f, 1.8f, 0f, true, true, 19.8f, 12f)
        }
    }

    /** Microphone active */
    val MicOn: ImageVector by lazy {
        strokedIcon("MicOn", 1.85f) {
            // Capsule
            moveTo(9.2f, 6.5f)
            arcTo(2.8f, 2.8f, 0f, false, true, 14.8f, 6.5f)
            lineTo(14.8f, 11.5f)
            arcTo(2.8f, 2.8f, 0f, false, true, 9.2f, 11.5f)
            close()
            // U-arc
            moveTo(6.2f, 11.2f)
            arcTo(5.8f, 5.8f, 0f, false, false, 17.8f, 11.2f)
            // Stem & base
            moveTo(12f, 17f); lineTo(12f, 20.5f)
            moveTo(8.8f, 20.5f); lineTo(15.2f, 20.5f)
        }
    }

    /** Microphone muted */
    val MicOff: ImageVector by lazy {
        strokedIcon("MicOff", 1.85f) {
            moveTo(9.2f, 6.5f)
            arcTo(2.8f, 2.8f, 0f, false, true, 14.8f, 6.5f)
            lineTo(14.8f, 11.2f)
            moveTo(9.2f, 9.2f)
            lineTo(9.2f, 11.5f)
            arcTo(2.8f, 2.8f, 0f, false, false, 13.6f, 13.8f)
            moveTo(6.2f, 11.2f)
            arcTo(5.8f, 5.8f, 0f, false, false, 16.0f, 15.4f)
            moveTo(12f, 17f); lineTo(12f, 20.5f)
            moveTo(8.8f, 20.5f); lineTo(15.2f, 20.5f)
            // Slash
            moveTo(4.5f, 4.5f); lineTo(19.5f, 19.5f)
        }
    }

    // --- Bottom 6-Button Mac Bar ---

    /** Spotlight magnifying glass */
    val SpotlightSearch: ImageVector by lazy {
        strokedIcon("SpotlightSearch", 2.0f) {
            moveTo(16.2f, 10.6f)
            arcTo(5.6f, 5.6f, 0f, true, true, 5f, 10.6f)
            arcTo(5.6f, 5.6f, 0f, true, true, 16.2f, 10.6f)
            moveTo(15.2f, 15.2f); lineTo(19.8f, 19.8f)
        }
    }

    /** macOS Mission Control (3 staggered windows) */
    val MissionControl: ImageVector by lazy {
        strokedIcon("MissionControl", 1.75f) {
            // Top-left window
            moveTo(3.5f, 5.5f); lineTo(10.5f, 5.5f); lineTo(10.5f, 10.5f); lineTo(3.5f, 10.5f); close()
            // Top-right window
            moveTo(13.5f, 5.5f); lineTo(20.5f, 5.5f); lineTo(20.5f, 10.5f); lineTo(13.5f, 10.5f); close()
            // Bottom-center window
            moveTo(7.5f, 13.5f); lineTo(16.5f, 13.5f); lineTo(16.5f, 18.8f); lineTo(7.5f, 18.8f); close()
        }
    }

    /** macOS App Windows / Exposé (overlapping windows) */
    val AppWindows: ImageVector by lazy {
        strokedIcon("AppWindows", 1.8f) {
            // Front window
            moveTo(5f, 8.5f); lineTo(15.5f, 8.5f); quadTo(16.5f, 8.5f, 16.5f, 9.5f)
            lineTo(16.5f, 18f); quadTo(16.5f, 19f, 15.5f, 19f)
            lineTo(5f, 19f); quadTo(4f, 19f, 4f, 18f)
            lineTo(4f, 9.5f); quadTo(4f, 8.5f, 5f, 8.5f); close()
            // Back offset window
            moveTo(8.5f, 8.5f); lineTo(8.5f, 6f); quadTo(8.5f, 5f, 9.5f, 5f)
            lineTo(19f, 5f); quadTo(20f, 5f, 20f, 6f)
            lineTo(20f, 14.5f); quadTo(20f, 15.5f, 19f, 15.5f); lineTo(16.5f, 15.5f)
        }
    }

    /** Bring Windows Here (window frame + inward-pointing arrow) */
    val BringWindows: ImageVector by lazy {
        strokedIcon("BringWindows", 1.8f) {
            moveTo(5f, 5f); lineTo(19f, 5f); quadTo(20.5f, 5f, 20.5f, 6.5f)
            lineTo(20.5f, 17.5f); quadTo(20.5f, 19f, 19f, 19f)
            lineTo(5f, 19f); quadTo(3.5f, 19f, 3.5f, 17.5f)
            lineTo(3.5f, 6.5f); quadTo(3.5f, 5f, 5f, 5f); close()
            moveTo(12f, 8.5f); lineTo(12f, 15.5f)
            moveTo(9f, 12.5f); lineTo(12f, 15.5f); lineTo(15f, 12.5f)
        }
    }

    /** Undo counter-clockwise curved arrow */
    val Undo: ImageVector by lazy {
        strokedIcon("Undo", 1.95f) {
            moveTo(8.5f, 6.5f); lineTo(4.5f, 10.2f); lineTo(8.5f, 14f)
            moveTo(5.2f, 10.2f); lineTo(14.2f, 10.2f)
            arcTo(4.8f, 4.8f, 0f, false, true, 14.2f, 19.5f)
            lineTo(10f, 19.5f)
        }
    }

    // --- Mac Keyboard Modifier & Special Key Vectors ---

    /** Geometric macOS Command (⌘) looped square */
    val KeyCommand: ImageVector by lazy {
        strokedIcon("KeyCommand", 1.8f) {
            // Top-left loop
            moveTo(9f, 9f); lineTo(6.8f, 9f)
            arcTo(2.2f, 2.2f, 0f, true, true, 9f, 6.8f)
            lineTo(9f, 17.2f)
            // Bottom-left loop
            arcTo(2.2f, 2.2f, 0f, true, true, 6.8f, 15f)
            lineTo(17.2f, 15f)
            // Bottom-right loop
            arcTo(2.2f, 2.2f, 0f, true, true, 15f, 17.2f)
            lineTo(15f, 6.8f)
            // Top-right loop
            arcTo(2.2f, 2.2f, 0f, true, true, 17.2f, 9f)
            lineTo(9f, 9f)
        }
    }

    /** macOS Option (⌥) */
    val KeyOption: ImageVector by lazy {
        strokedIcon("KeyOption", 1.9f) {
            moveTo(4.5f, 7.5f); lineTo(8.8f, 7.5f); lineTo(15.2f, 16.5f); lineTo(19.5f, 16.5f)
            moveTo(14.5f, 7.5f); lineTo(19.5f, 7.5f)
        }
    }

    /** macOS Control (⌃) */
    val KeyControl: ImageVector by lazy {
        strokedIcon("KeyControl", 2.0f) {
            moveTo(6.5f, 14.5f); lineTo(12f, 8.5f); lineTo(17.5f, 14.5f)
        }
    }

    /** macOS Shift (⇧) */
    val KeyShift: ImageVector by lazy {
        strokedIcon("KeyShift", 1.85f) {
            moveTo(12f, 5f)
            lineTo(19f, 12.5f)
            lineTo(15f, 12.5f)
            lineTo(15f, 18.5f)
            lineTo(9f, 18.5f)
            lineTo(9f, 12.5f)
            lineTo(5f, 12.5f)
            close()
        }
    }

    /** Tab (⇥) */
    val KeyTab: ImageVector by lazy {
        strokedIcon("KeyTab", 1.9f) {
            moveTo(4.5f, 12f); lineTo(15.5f, 12f)
            moveTo(11.5f, 8f); lineTo(15.5f, 12f); lineTo(11.5f, 16f)
            moveTo(19f, 7f); lineTo(19f, 17f)
        }
    }

    /** Escape (⎋) */
    val KeyEscape: ImageVector by lazy {
        strokedIcon("KeyEscape", 1.85f) {
            // Open circle with arrow exiting top-left
            moveTo(12f, 12f); lineTo(5.5f, 5.5f)
            moveTo(5.5f, 10.5f); lineTo(5.5f, 5.5f); lineTo(10.5f, 5.5f)
            moveTo(13.8f, 6.2f)
            arcTo(6.2f, 6.2f, 0f, true, true, 6.2f, 13.8f)
        }
    }

    /** Backspace / Delete (⌫) */
    val KeyBackspace: ImageVector by lazy {
        strokedIcon("KeyBackspace", 1.85f) {
            moveTo(9f, 6.5f); lineTo(19.5f, 6.5f); quadTo(21f, 6.5f, 21f, 8f)
            lineTo(21f, 16f); quadTo(21f, 17.5f, 19.5f, 17.5f)
            lineTo(9f, 17.5f); lineTo(3.5f, 12f); close()
            moveTo(12f, 9.8f); lineTo(16.4f, 14.2f)
            moveTo(16.4f, 9.8f); lineTo(12f, 14.2f)
        }
    }

    /** Return / Enter (⏎) */
    val KeyReturn: ImageVector by lazy {
        strokedIcon("KeyReturn", 1.9f) {
            moveTo(18.5f, 6.5f); lineTo(18.5f, 13.5f); lineTo(6f, 13.5f)
            moveTo(10f, 9.5f); lineTo(6f, 13.5f); lineTo(10f, 17.5f)
        }
    }

    /** Arrow keys */
    val ArrowUp: ImageVector by lazy {
        strokedIcon("ArrowUp", 2.0f) {
            moveTo(12f, 18.5f); lineTo(12f, 6f)
            moveTo(7.5f, 10.5f); lineTo(12f, 6f); lineTo(16.5f, 10.5f)
        }
    }

    val ArrowDown: ImageVector by lazy {
        strokedIcon("ArrowDown", 2.0f) {
            moveTo(12f, 5.5f); lineTo(12f, 18f)
            moveTo(7.5f, 13.5f); lineTo(12f, 18f); lineTo(16.5f, 13.5f)
        }
    }

    val ArrowLeft: ImageVector by lazy {
        strokedIcon("ArrowLeft", 2.0f) {
            moveTo(18.5f, 12f); lineTo(6f, 12f)
            moveTo(10.5f, 7.5f); lineTo(6f, 12f); lineTo(10.5f, 16.5f)
        }
    }

    val ArrowRight: ImageVector by lazy {
        strokedIcon("ArrowRight", 2.0f) {
            moveTo(5.5f, 12f); lineTo(18f, 12f)
            moveTo(13.5f, 7.5f); lineTo(18f, 12f); lineTo(13.5f, 16.5f)
        }
    }

    // --- Media Volume Vectors ---

    val VolumeDown: ImageVector by lazy {
        strokedIcon("VolumeDown", 1.85f) {
            moveTo(4.5f, 9.5f); lineTo(8.5f, 9.5f); lineTo(13f, 5.8f)
            lineTo(13f, 18.2f); lineTo(8.5f, 14.5f); lineTo(4.5f, 14.5f); close()
            moveTo(16.2f, 9.5f); quadTo(18.2f, 12f, 16.2f, 14.5f)
        }
    }

    val VolumeUp: ImageVector by lazy {
        strokedIcon("VolumeUp", 1.85f) {
            moveTo(3.5f, 9.5f); lineTo(7.2f, 9.5f); lineTo(11.5f, 5.8f)
            lineTo(11.5f, 18.2f); lineTo(7.2f, 14.5f); lineTo(3.5f, 14.5f); close()
            moveTo(14.8f, 9.5f); quadTo(16.8f, 12f, 14.8f, 14.5f)
            moveTo(17.5f, 7.2f); quadTo(20.8f, 12f, 17.5f, 16.8f)
        }
    }

    val VolumeMute: ImageVector by lazy {
        strokedIcon("VolumeMute", 1.85f) {
            moveTo(3.5f, 9.5f); lineTo(7.2f, 9.5f); lineTo(11.5f, 5.8f)
            lineTo(11.5f, 18.2f); lineTo(7.2f, 14.5f); lineTo(3.5f, 14.5f); close()
            moveTo(15.5f, 9.5f); lineTo(20.5f, 14.5f)
            moveTo(20.5f, 9.5f); lineTo(15.5f, 14.5f)
        }
    }

    // --- Home, Session Panel & Settings Vectors ---

    /** Wi-Fi / Local network signal arcs */
    val WifiSignal: ImageVector by lazy {
        strokedIcon("WifiSignal", 1.9f) {
            moveTo(3.8f, 9.5f); quadTo(12f, 3.2f, 20.2f, 9.5f)
            moveTo(6.8f, 13f); quadTo(12f, 8.8f, 17.2f, 13f)
            moveTo(9.8f, 16.3f); quadTo(12f, 14.5f, 14.2f, 16.3f)
            moveTo(12f, 19.2f); lineTo(12.01f, 19.2f)
        }
    }

    /** Game controller silhouette */
    val Gamepad: ImageVector by lazy {
        strokedIcon("Gamepad", 1.8f) {
            moveTo(6.5f, 8f); lineTo(17.5f, 8f)
            quadTo(20.8f, 8f, 21.2f, 11.8f)
            lineTo(21.6f, 15.8f)
            quadTo(21.8f, 18.5f, 19.2f, 18.5f)
            quadTo(17.8f, 18.5f, 16.8f, 17.2f)
            lineTo(15.2f, 15.2f); lineTo(8.8f, 15.2f)
            lineTo(7.2f, 17.2f)
            quadTo(6.2f, 18.5f, 4.8f, 18.5f)
            quadTo(2.2f, 18.5f, 2.4f, 15.8f)
            lineTo(2.8f, 11.8f)
            quadTo(3.2f, 8f, 6.5f, 8f); close()
            // Left D-pad cross
            moveTo(7.5f, 10.6f); lineTo(7.5f, 13.4f)
            moveTo(6.1f, 12f); lineTo(8.9f, 12f)
            // Right buttons
            moveTo(15.6f, 11.2f); lineTo(15.65f, 11.2f)
            moveTo(17.8f, 12.8f); lineTo(17.85f, 12.8f)
        }
    }

    /** SF-Symbols-style outlined Settings Gear (uniform thin stroke, matching Mic/Keyboard/Disconnect) */
    val SettingsGear: ImageVector by lazy {
        strokedIcon("SettingsGear", 1.75f) {
            // Inner ring (cx=12, cy=12, r=3.1)
            moveTo(15.1f, 12f)
            arcTo(3.1f, 3.1f, 0f, true, true, 8.9f, 12f)
            arcTo(3.1f, 3.1f, 0f, true, true, 15.1f, 12f)
            // Outer scalloped 8-tooth gear outline
            moveTo(10.6f, 3.8f); lineTo(13.4f, 3.8f); lineTo(14.0f, 5.9f)
            lineTo(15.7f, 6.6f); lineTo(17.5f, 5.4f); lineTo(19.4f, 7.3f)
            lineTo(18.2f, 9.1f); lineTo(18.9f, 10.8f); lineTo(20.9f, 11.4f)
            lineTo(20.9f, 14.0f); lineTo(18.9f, 14.6f); lineTo(18.2f, 16.3f)
            lineTo(19.4f, 18.1f); lineTo(17.5f, 20.0f); lineTo(15.7f, 18.8f)
            lineTo(14.0f, 19.5f); lineTo(13.4f, 21.2f); lineTo(10.6f, 21.2f)
            lineTo(10.0f, 19.5f); lineTo(8.3f, 18.8f); lineTo(6.5f, 20.0f)
            lineTo(4.6f, 18.1f); lineTo(5.8f, 16.3f); lineTo(5.1f, 14.6f)
            lineTo(3.1f, 14.0f); lineTo(3.1f, 11.4f); lineTo(5.1f, 10.8f)
            lineTo(5.8f, 9.1f); lineTo(4.6f, 7.3f); lineTo(6.5f, 5.4f)
            lineTo(8.3f, 6.6f); lineTo(10.0f, 5.9f); close()
        }
    }

    /** Globe (Away from Home / Remote access) */
    val Globe: ImageVector by lazy {
        strokedIcon("Globe", 1.8f) {
            moveTo(20.5f, 12f)
            arcTo(8.5f, 8.5f, 0f, true, true, 3.5f, 12f)
            arcTo(8.5f, 8.5f, 0f, true, true, 20.5f, 12f)
            moveTo(3.8f, 12f); lineTo(20.2f, 12f)
            moveTo(12f, 3.5f); quadTo(16.2f, 12f, 12f, 20.5f)
            moveTo(12f, 3.5f); quadTo(7.8f, 12f, 12f, 20.5f)
        }
    }

    /** SF-style Chevron Right */
    val ChevronRight: ImageVector by lazy {
        strokedIcon("ChevronRight", 2.0f) {
            moveTo(9.5f, 6.5f); lineTo(15f, 12f); lineTo(9.5f, 17.5f)
        }
    }

    /** Slow speed gauge (pointer left — replaces turtle emoji) */
    val SpeedSlow: ImageVector by lazy {
        strokedIcon("SpeedSlow", 1.85f) {
            moveTo(4.5f, 16.5f)
            arcTo(8.2f, 8.2f, 0f, true, true, 19.5f, 16.5f)
            moveTo(12f, 15.5f); lineTo(7.6f, 11.8f)
            moveTo(12f, 15.5f); lineTo(12.01f, 15.5f)
        }
    }

    /** Fast speed gauge (pointer right — replaces rabbit emoji) */
    val SpeedFast: ImageVector by lazy {
        strokedIcon("SpeedFast", 1.85f) {
            moveTo(4.5f, 16.5f)
            arcTo(8.2f, 8.2f, 0f, true, true, 19.5f, 16.5f)
            moveTo(12f, 15.5f); lineTo(16.8f, 10.8f)
            moveTo(12f, 15.5f); lineTo(12.01f, 15.5f)
        }
    }

    // --- On-Screen Game Controller Vectors (D-Pad & PlayStation Shapes) ---

    val DpadUp: ImageVector by lazy {
        filledIcon("DpadUp") {
            moveTo(12f, 6.5f); lineTo(18.5f, 16.5f); lineTo(5.5f, 16.5f); close()
        }
    }

    val DpadDown: ImageVector by lazy {
        filledIcon("DpadDown") {
            moveTo(12f, 17.5f); lineTo(5.5f, 7.5f); lineTo(18.5f, 7.5f); close()
        }
    }

    val DpadLeft: ImageVector by lazy {
        filledIcon("DpadLeft") {
            moveTo(6.5f, 12f); lineTo(16.5f, 5.5f); lineTo(16.5f, 18.5f); close()
        }
    }

    val DpadRight: ImageVector by lazy {
        filledIcon("DpadRight") {
            moveTo(17.5f, 12f); lineTo(7.5f, 18.5f); lineTo(7.5f, 5.5f); close()
        }
    }

    val PsTriangle: ImageVector by lazy {
        strokedIcon("PsTriangle", 2.1f) {
            moveTo(12f, 5.5f); lineTo(19f, 17.8f); lineTo(5f, 17.8f); close()
        }
    }

    val PsSquare: ImageVector by lazy {
        strokedIcon("PsSquare", 2.1f) {
            moveTo(6.2f, 6.2f); lineTo(17.8f, 6.2f); lineTo(17.8f, 17.8f); lineTo(6.2f, 17.8f); close()
        }
    }

    val PsCircle: ImageVector by lazy {
        strokedIcon("PsCircle", 2.1f) {
            moveTo(18.5f, 12f)
            arcTo(6.5f, 6.5f, 0f, true, true, 5.5f, 12f)
            arcTo(6.5f, 6.5f, 0f, true, true, 18.5f, 12f)
        }
    }

    val PsCross: ImageVector by lazy {
        strokedIcon("PsCross", 2.2f) {
            moveTo(6.5f, 6.5f); lineTo(17.5f, 17.5f)
            moveTo(17.5f, 6.5f); lineTo(6.5f, 17.5f)
        }
    }

    /** App Switcher / macOS Apps grid (2x2 clean rounded tiles, SF-Symbols square.grid.2x2) */
    val AppSwitcher: ImageVector by lazy {
        strokedIcon("AppSwitcher", 1.85f) {
            // Top-left rounded square
            moveTo(5.2f, 3.8f); lineTo(9.0f, 3.8f); quadTo(10.4f, 3.8f, 10.4f, 5.2f)
            lineTo(10.4f, 9.0f); quadTo(10.4f, 10.4f, 9.0f, 10.4f)
            lineTo(5.2f, 10.4f); quadTo(3.8f, 10.4f, 3.8f, 9.0f)
            lineTo(3.8f, 5.2f); quadTo(3.8f, 3.8f, 5.2f, 3.8f); close()
            // Top-right rounded square
            moveTo(15.0f, 3.8f); lineTo(18.8f, 3.8f); quadTo(20.2f, 3.8f, 20.2f, 5.2f)
            lineTo(20.2f, 9.0f); quadTo(20.2f, 10.4f, 18.8f, 10.4f)
            lineTo(15.0f, 10.4f); quadTo(13.6f, 10.4f, 13.6f, 9.0f)
            lineTo(13.6f, 5.2f); quadTo(13.6f, 3.8f, 15.0f, 3.8f); close()
            // Bottom-left rounded square
            moveTo(5.2f, 13.6f); lineTo(9.0f, 13.6f); quadTo(10.4f, 13.6f, 10.4f, 15.0f)
            lineTo(10.4f, 18.8f); quadTo(10.4f, 20.2f, 9.0f, 20.2f)
            lineTo(5.2f, 20.2f); quadTo(3.8f, 20.2f, 3.8f, 18.8f)
            lineTo(3.8f, 15.0f); quadTo(3.8f, 13.6f, 5.2f, 13.6f); close()
            // Bottom-right rounded square
            moveTo(15.0f, 13.6f); lineTo(18.8f, 13.6f); quadTo(20.2f, 13.6f, 20.2f, 15.0f)
            lineTo(20.2f, 18.8f); quadTo(20.2f, 20.2f, 18.8f, 20.2f)
            lineTo(15.0f, 20.2f); quadTo(13.6f, 20.2f, 13.6f, 18.8f)
            lineTo(13.6f, 15.0f); quadTo(13.6f, 13.6f, 15.0f, 13.6f); close()
        }
    }

    /** Official GitHub Invertocat mark (24x24 filled silhouette) */
    val GitHub: ImageVector by lazy {
        filledIcon("GitHub") {
            moveTo(12f, 2f)
            curveTo(6.477f, 2f, 2f, 6.484f, 2f, 12.017f)
            curveTo(2f, 16.442f, 4.865f, 20.197f, 8.839f, 21.522f)
            curveTo(9.339f, 21.614f, 9.521f, 21.305f, 9.521f, 21.039f)
            curveTo(9.521f, 20.801f, 9.512f, 20.171f, 9.508f, 19.335f)
            curveTo(6.726f, 19.941f, 6.139f, 17.992f, 6.139f, 17.992f)
            curveTo(5.684f, 16.834f, 5.029f, 16.526f, 5.029f, 16.526f)
            curveTo(4.121f, 15.905f, 5.098f, 15.918f, 5.098f, 15.918f)
            curveTo(6.101f, 15.988f, 6.629f, 16.95f, 6.629f, 16.95f)
            curveTo(7.521f, 18.481f, 8.97f, 18.039f, 9.541f, 17.783f)
            curveTo(9.631f, 17.136f, 9.889f, 16.695f, 10.175f, 16.445f)
            curveTo(7.954f, 16.192f, 5.62f, 15.332f, 5.62f, 11.495f)
            curveTo(5.62f, 10.402f, 6.01f, 9.508f, 6.649f, 8.808f)
            curveTo(6.546f, 8.555f, 6.203f, 7.537f, 6.747f, 6.16f)
            curveTo(6.747f, 6.16f, 7.587f, 5.891f, 9.497f, 7.186f)
            curveTo(10.295f, 6.964f, 11.15f, 6.853f, 12f, 6.849f)
            curveTo(12.85f, 6.853f, 13.705f, 6.964f, 14.505f, 7.186f)
            curveTo(16.413f, 5.891f, 17.251f, 6.16f, 17.251f, 6.16f)
            curveTo(17.797f, 7.537f, 17.454f, 8.555f, 17.351f, 8.808f)
            curveTo(17.991f, 9.508f, 18.379f, 10.402f, 18.379f, 11.495f)
            curveTo(18.379f, 15.342f, 16.041f, 16.189f, 13.813f, 16.437f)
            curveTo(14.172f, 16.747f, 14.492f, 17.36f, 14.492f, 18.296f)
            curveTo(14.492f, 19.638f, 14.48f, 20.72f, 14.48f, 21.039f)
            curveTo(14.48f, 21.307f, 14.66f, 21.619f, 15.167f, 21.521f)
            curveTo(19.138f, 20.193f, 22f, 16.44f, 22f, 12.017f)
            curveTo(22f, 6.484f, 17.523f, 2f, 12f, 2f)
            close()
        }
    }
}
