package dev.graft.app.ui.components

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Look-and-feel choices from Settings, Appearance. Read by the glass components and the theme. */
object GlassStyle {
    var level by mutableIntStateOf(1)      // 0 Subtle, 1 Normal, 2 Strong
        private set
    var corners by mutableIntStateOf(1)    // 0 Compact, 1 Rounded, 2 Extra round
        private set
    var haptics by mutableStateOf(true)
        private set

    val cornerScale: Float get() = floatArrayOf(0.65f, 1f, 1.4f)[corners.coerceIn(0, 2)]
    /** Edge brightness: 0.6, 1.0 or 1.4. */
    val edgeScale: Float get() = 0.6f + 0.4f * level.coerceIn(0, 2)

    private fun prefs(c: Context) = c.getSharedPreferences("glass_style", Context.MODE_PRIVATE)
    fun load(c: Context) {
        val p = prefs(c)
        level = p.getInt("level", 1); corners = p.getInt("corners", 1); haptics = p.getBoolean("haptics", true)
    }
    fun setLevel(c: Context, v: Int) { level = v; prefs(c).edit().putInt("level", v).apply() }
    fun setCorners(c: Context, v: Int) { corners = v; prefs(c).edit().putInt("corners", v).apply() }
    fun setHaptics(c: Context, v: Boolean) { haptics = v; prefs(c).edit().putBoolean("haptics", v).apply() }
}
