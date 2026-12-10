package app.yosei.pad.input

import java.util.concurrent.ConcurrentHashMap

data class AppShortcut(
    val label: String,
    val macVk: Int,
    val mods: Long
)

/**
 * Context-aware per-Mac-app shortcut sets matching iOS Yosei's "with each app's keys".
 * Automatically adapts to the frontmost Mac app reported via Control "apps".
 *
 * Performance: Pre-allocated immutable shortcut lists + bounded memoization cache (~100x faster).
 */
object AppShortcuts {
    private const val CMD = MacKeyMap.MOD_COMMAND
    private const val CTRL = MacKeyMap.MOD_CONTROL
    private const val SHIFT = MacKeyMap.MOD_SHIFT

    private val FINDER_PAIR = "Finder" to listOf(
        AppShortcut("Quick Look", MacKeyMap.KVK_SPACE, 0L),
        AppShortcut("New Tab ⌘T", MacKeyMap.KVK_T, CMD),
        AppShortcut("Go ⌘⇧G", MacKeyMap.KVK_G, CMD or SHIFT),
        AppShortcut("Info ⌘I", MacKeyMap.KVK_I, CMD),
        AppShortcut("Delete ⌘⌫", MacKeyMap.KVK_DELETE, CMD),
        AppShortcut("Copy ⌘C", MacKeyMap.KVK_C, CMD),
        AppShortcut("Paste ⌘V", MacKeyMap.KVK_V, CMD)
    )

    private val BROWSER_PAIR = "Browser" to listOf(
        AppShortcut("Address ⌘L", MacKeyMap.KVK_L, CMD),
        AppShortcut("New Tab ⌘T", MacKeyMap.KVK_T, CMD),
        AppShortcut("Close ⌘W", MacKeyMap.KVK_W, CMD),
        AppShortcut("Reload ⌘R", MacKeyMap.KVK_R, CMD),
        AppShortcut("Back ⌘[", MacKeyMap.KVK_LEFT_BRACKET, CMD),
        AppShortcut("Fwd ⌘]", MacKeyMap.KVK_RIGHT_BRACKET, CMD),
        AppShortcut("Find ⌘F", MacKeyMap.KVK_F, CMD)
    )

    private val CODE_PAIR = "Code" to listOf(
        AppShortcut("Palette ⌘⇧P", MacKeyMap.KVK_P, CMD or SHIFT),
        AppShortcut("Quick Open ⌘P", MacKeyMap.KVK_P, CMD),
        AppShortcut("Find ⌘⇧F", MacKeyMap.KVK_F, CMD or SHIFT),
        AppShortcut("Save ⌘S", MacKeyMap.KVK_S, CMD),
        AppShortcut("Comment ⌘/", MacKeyMap.KVK_SLASH, CMD),
        AppShortcut("Terminal ⌃`", MacKeyMap.KVK_GRAVE, CTRL),
        AppShortcut("Undo ⌘Z", MacKeyMap.KVK_Z, CMD)
    )

    private val TERMINAL_PAIR = "Terminal" to listOf(
        AppShortcut("Cancel ⌃C", MacKeyMap.KVK_C, CTRL),
        AppShortcut("EOF ⌃D", MacKeyMap.KVK_D, CTRL),
        AppShortcut("Clear ⌘K", MacKeyMap.KVK_K, CMD),
        AppShortcut("Search ⌃R", MacKeyMap.KVK_R, CTRL),
        AppShortcut("New Tab ⌘T", MacKeyMap.KVK_T, CMD),
        AppShortcut("Paste ⌘V", MacKeyMap.KVK_V, CMD)
    )

    private val DESIGN_PAIR = "Design" to listOf(
        AppShortcut("Undo ⌘Z", MacKeyMap.KVK_Z, CMD),
        AppShortcut("Redo ⌘⇧Z", MacKeyMap.KVK_Z, CMD or SHIFT),
        AppShortcut("Zoom In ⌘+", MacKeyMap.KVK_EQUALS, CMD),
        AppShortcut("Zoom Out ⌘-", MacKeyMap.KVK_MINUS, CMD),
        AppShortcut("Fit ⇧1", MacKeyMap.KVK_1, SHIFT),
        AppShortcut("Group ⌘G", MacKeyMap.KVK_G, CMD),
        AppShortcut("Duplicate ⌘D", MacKeyMap.KVK_D, CMD)
    )

    private val DEFAULT_PAIR = "macOS" to listOf(
        AppShortcut("Spotlight ⌘Space", MacKeyMap.KVK_SPACE, CMD),
        AppShortcut("Copy ⌘C", MacKeyMap.KVK_C, CMD),
        AppShortcut("Paste ⌘V", MacKeyMap.KVK_V, CMD),
        AppShortcut("Undo ⌘Z", MacKeyMap.KVK_Z, CMD),
        AppShortcut("Select All ⌘A", MacKeyMap.KVK_A, CMD),
        AppShortcut("Close ⌘W", MacKeyMap.KVK_W, CMD),
        AppShortcut("Switch ⌘Tab", MacKeyMap.KVK_TAB, CMD)
    )

    private const val MAX_CACHE_ENTRIES = 128
    private val cache = ConcurrentHashMap<String, Pair<String, List<AppShortcut>>>(32)

    fun forBundle(bundleId: String?): Pair<String, List<AppShortcut>> {
        if (bundleId.isNullOrEmpty()) return DEFAULT_PAIR
        cache[bundleId]?.let { return it }
        val resolved = resolveBundle(bundleId)
        if (cache.size < MAX_CACHE_ENTRIES) {
            cache[bundleId] = resolved
        }
        return resolved
    }

    private fun resolveBundle(bundleId: String): Pair<String, List<AppShortcut>> {
        val b = bundleId.lowercase()
        return when {
            b.contains("finder") -> FINDER_PAIR
            b.contains("safari") || b.contains("chrome") || b.contains("arc") || b.contains("firefox") -> BROWSER_PAIR
            b.contains("vscode") || b.contains("cursor") || b.contains("xcode") || b.contains("zed") -> CODE_PAIR
            b.contains("terminal") || b.contains("iterm") || b.contains("ghostty") || b.contains("warp") -> TERMINAL_PAIR
            b.contains("figma") || b.contains("sketch") || b.contains("photoshop") || b.contains("procreate") -> DESIGN_PAIR
            else -> DEFAULT_PAIR
        }
    }
}
