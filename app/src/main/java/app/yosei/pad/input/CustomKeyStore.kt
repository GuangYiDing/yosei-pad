package app.yosei.pad.input

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class CustomKeyItem(
    val id: String,
    val label: String,
    val macVk: Int,
    val mods: Long,
    val bundleId: String? = null // null = all apps
)

/**
 * Persists user-recorded custom shortcuts (§7.4 "自定按键"),
 * supporting both global shortcuts and per-frontmost-Mac-App shortcuts.
 */
class CustomKeyStore(context: Context) {
    private val prefs = context.getSharedPreferences("yosei_custom_keys", Context.MODE_PRIVATE)

    @Synchronized
    fun list(): List<CustomKeyItem> {
        val rawV2 = prefs.getString(KEY_LIST_V2, null)
        if (rawV2 != null) {
            return parseList(rawV2, migrateLegacyCarbon = false)
        }
        val rawV1 = prefs.getString(KEY_LIST_V1, null) ?: return emptyList()
        val migrated = parseList(rawV1, migrateLegacyCarbon = true)
        save(migrated)
        return migrated
    }

    private fun parseList(raw: String, migrateLegacyCarbon: Boolean): List<CustomKeyItem> = try {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val rawVk = o.optInt("vk", 0)
                val rawMods = o.optLong("mods", 0L)
                val hidVk = if (migrateLegacyCarbon) {
                    MacKeyMap.legacyCarbonVkToHidUsage(rawVk) ?: rawVk
                } else {
                    rawVk
                }
                val wireMods = if (migrateLegacyCarbon) {
                    MacKeyMap.legacyCgModsToWireMods(rawMods)
                } else {
                    rawMods
                }
                add(
                    CustomKeyItem(
                        id = o.optString("id", "$i"),
                        label = o.optString("label", "Key"),
                        macVk = hidVk,
                        mods = wireMods,
                        bundleId = o.optString("bundle", "").takeIf { it.isNotBlank() }
                    )
                )
            }
        }
    } catch (_: Exception) {
        emptyList()
    }

    @Synchronized
    fun add(item: CustomKeyItem): List<CustomKeyItem> {
        val next = list().filterNot { it.id == item.id } + item
        save(next)
        return next
    }

    @Synchronized
    fun remove(id: String): List<CustomKeyItem> {
        val next = list().filterNot { it.id == id }
        save(next)
        return next
    }

    private fun save(items: List<CustomKeyItem>) {
        val arr = JSONArray()
        for (it in items) {
            arr.put(
                JSONObject().apply {
                    put("id", it.id)
                    put("label", it.label)
                    put("vk", it.macVk)
                    put("mods", it.mods)
                    if (!it.bundleId.isNullOrBlank()) put("bundle", it.bundleId)
                }
            )
        }
        prefs.edit().putString(KEY_LIST_V2, arr.toString()).apply()
    }

    companion object {
        private const val KEY_LIST_V1 = "custom_keys_v1"
        private const val KEY_LIST_V2 = "custom_keys_v2"

        fun formatShortcutBadge(macVk: Int, mods: Long): String {
            val sb = StringBuilder()
            if ((mods and MacKeyMap.MOD_CONTROL) != 0L) sb.append("⌃")
            if ((mods and MacKeyMap.MOD_OPTION) != 0L) sb.append("⌥")
            if ((mods and MacKeyMap.MOD_SHIFT) != 0L) sb.append("⇧")
            if ((mods and MacKeyMap.MOD_COMMAND) != 0L) sb.append("⌘")
            sb.append(vkDisplayName(macVk))
            return sb.toString()
        }

        fun vkDisplayName(vk: Int): String = MacKeyMap.hidUsageDisplayName(vk)
    }
}
