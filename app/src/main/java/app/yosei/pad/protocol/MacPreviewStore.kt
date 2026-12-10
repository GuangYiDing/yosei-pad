package app.yosei.pad.protocol

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream

data class MacPreviewSnapshot(
    val bitmap: Bitmap,
    val savedAtMs: Long
)

/**
 * Stores the last session frame per Mac on-device so the Home "电脑" card displays
 * the real last screen with relative timestamp ("刚刚" / "2 天前"), matching Yosei §2.2 & §8.5.
 */
class MacPreviewStore(context: Context) {
    private val dir = File(context.filesDir, "mac_previews").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("yosei_preview_meta", Context.MODE_PRIVATE)

    private fun safeKey(macId: String): String =
        macId.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)

    fun savePreview(macId: String, bitmap: Bitmap) {
        val key = safeKey(macId)
        val file = File(dir, "$key.jpg")
        try {
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
            prefs.edit().putLong("ts_$key", System.currentTimeMillis()).apply()
        } catch (_: Exception) {
        }
    }

    fun loadPreview(macId: String): MacPreviewSnapshot? {
        val key = safeKey(macId)
        val file = File(dir, "$key.jpg")
        if (!file.exists()) return null
        val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return null
        val ts = prefs.getLong("ts_$key", file.lastModified())
        return MacPreviewSnapshot(bmp, ts)
    }

    fun clearAll() {
        dir.listFiles()?.forEach { it.delete() }
        prefs.edit().clear().apply()
    }

    companion object {
        fun formatRelativeTime(savedAtMs: Long, isZh: Boolean): String {
            val diffSec = ((System.currentTimeMillis() - savedAtMs) / 1000L).coerceAtLeast(0L)
            return when {
                diffSec < 60 -> if (isZh) "刚刚" else "Just now"
                diffSec < 3600 -> if (isZh) "${diffSec / 60} 分钟前" else "${diffSec / 60} min ago"
                diffSec < 86400 -> if (isZh) "${diffSec / 3600} 小时前" else "${diffSec / 3600} hr ago"
                else -> if (isZh) "${diffSec / 86400} 天前" else "${diffSec / 86400} days ago"
            }
        }
    }
}
