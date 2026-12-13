package app.bthotspot

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 无障碍方案：展开快捷设置 → 找到「热点」磁贴 → 判断当前状态 → 需要时点击 → 收起。
 * 前提：热点磁贴放在快捷设置第一页（找不到时会尝试翻页一次）。
 */
class HotspotA11yService : AccessibilityService() {

    companion object {
        @Volatile var instance: HotspotA11yService? = null
        private const val TAG = "HotspotA11y"
        private const val MAX_TRIES = 8
    }

    private val h = Handler(Looper.getMainLooper())
    private var want = true
    private var tries = 0

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun setHotspot(on: Boolean) {
        h.removeCallbacksAndMessages(null)     // 新请求覆盖旧请求
        want = on; tries = 0
        performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        h.postDelayed(::step, 800)
    }

    private fun step() {
        val root = rootInActiveWindow
        val kws = Prefs.keywords(this).split(',', '，').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val tile = root?.let { findTile(it, kws) }
        if (tile == null) {
            if (++tries >= MAX_TRIES) { Log.w(TAG, "tile not found"); close(); return }
            if (tries == 3) root?.let { scrollPage(it) }   // 可能在第二页
            h.postDelayed(::step, 500); return
        }
        val state = isOn(tile)
        if (state == null || state != want) clickUp(tile) else Log.i(TAG, "already $want")
        h.postDelayed(::close, 700)
    }

    private fun close() { performGlobalAction(GLOBAL_ACTION_BACK) }

    private fun findTile(n: AccessibilityNodeInfo, kws: List<String>): AccessibilityNodeInfo? {
        val label = ((n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")).lowercase()
        if (label.isNotBlank() && kws.any { label.contains(it) }) return n
        for (i in 0 until n.childCount) n.getChild(i)?.let { c -> findTile(c, kws)?.let { return it } }
        return null
    }

    private fun isOn(n: AccessibilityNodeInfo): Boolean? {
        if (n.isCheckable) return n.isChecked
        val s = ((n.stateDescription?.toString() ?: "") + " " + (n.contentDescription ?: "") + " " + (n.text ?: "")).lowercase()
        val off = Regex("\\boff\\b|关闭|已关|未开启|disabled")
        val on = Regex("\\bon\\b|开启|已开|打开|enabled")
        return when { off.containsMatchIn(s) -> false; on.containsMatchIn(s) -> true; else -> null }
    }

    private fun clickUp(n: AccessibilityNodeInfo) {
        var c: AccessibilityNodeInfo? = n
        while (c != null) {
            if (c.isClickable && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            c = c.parent
        }
    }

    private fun scrollPage(n: AccessibilityNodeInfo): Boolean {
        if (n.isScrollable && n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true
        for (i in 0 until n.childCount) n.getChild(i)?.let { if (scrollPage(it)) return true }
        return false
    }
}
