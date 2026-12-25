package com.hazem.sorter

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** كل النصوص اللي جوه كارت أوردر واحد في بوسطة، زي ما ظهرت على الشاشة. */
data class RawCard(val texts: List<String>)

/**
 * خدمة قراءة الشاشة:
 * - scanOrders: بتقرا كروت الأوردرات من شاشة "خط السير" في بوسطة وبتسكرول لحد النهاية.
 * - dumpActive: نسخة تشخيص بتطلّع شجرة الشاشة (الأرقام الطويلة متغطّية).
 * مابتغيّرش حاجة في بوسطة غير إنها بتسكرول القايمة.
 */
class DumpService : AccessibilityService() {

    companion object {
        const val BOSTA = "co.bosta.star.kmp"

        @Volatile
        var instance: DumpService? = null

        private val SKIP_IDS = listOf(
            "routeListStateTabs", "routeListAppliedFilterBadge", "routeListScanButton",
            "routeListSearchButton", "routeListEmptyState", "routeListFilterBadge"
        )
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    // ------------------------------------------------------------ قراءة الأوردرات

    private fun findById(n: AccessibilityNodeInfo?, id: String, depth: Int = 0): AccessibilityNodeInfo? {
        if (n == null || depth > 40) return null
        val name = n.viewIdResourceName
        if (name != null && (name == id || name.endsWith(":id/$id"))) return n
        for (i in 0 until n.childCount) {
            val r = findById(n.getChild(i), id, depth + 1)
            if (r != null) return r
        }
        return null
    }

    private fun isSkipped(n: AccessibilityNodeInfo): Boolean {
        val id = n.viewIdResourceName ?: return false
        return SKIP_IDS.any { id == it || id.endsWith(":id/$it") }
    }

    private fun findScrollable(n: AccessibilityNodeInfo?, depth: Int = 0): AccessibilityNodeInfo? {
        if (n == null || depth > 40 || isSkipped(n)) return null
        val horizontal = n.className?.contains("Horizontal") == true
        if (n.isScrollable && !horizontal) return n
        for (i in 0 until n.childCount) {
            val r = findScrollable(n.getChild(i), depth + 1)
            if (r != null) return r
        }
        return null
    }

    private fun gatherTexts(n: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int = 0) {
        if (n == null || depth > 30) return
        val t = n.text?.toString()?.trim()
        if (!t.isNullOrEmpty()) out.add(t)
        for (i in 0 until n.childCount) gatherTexts(n.getChild(i), out, depth + 1)
    }

    private fun collectCards(n: AccessibilityNodeInfo?, out: MutableMap<String, RawCard>, depth: Int = 0) {
        if (n == null || depth > 30 || isSkipped(n)) return
        val texts = ArrayList<String>()
        gatherTexts(n, texts)
        if (n.isClickable && texts.size >= 2) {
            out.putIfAbsent(texts.joinToString("|"), RawCard(texts))
            return
        }
        for (i in 0 until n.childCount) collectCards(n.getChild(i), out, depth + 1)
    }

    /** بتشتغل في thread لوحدها. onStatus و onDone بيتندهوا من thread الخلفية. */
    fun scanOrders(onStatus: (String) -> Unit, onDone: (List<RawCard>?, String?) -> Unit) {
        Thread {
            try {
                val cards = LinkedHashMap<String, RawCard>()
                var stale = 0
                var steps = 0
                while (steps < 80) {
                    steps++
                    val root = rootInActiveWindow
                    if (root == null || root.packageName?.toString() != BOSTA) {
                        onDone(null, "افتح بوسطة على شاشة خط السير وجرّب تاني")
                        return@Thread
                    }
                    val content = findById(root, "routeListContent")
                    if (content == null) {
                        onDone(null, "مش لاقي شاشة خط السير. افتحها وجرّب تاني")
                        return@Thread
                    }
                    val before = cards.size
                    collectCards(content, cards)
                    if (cards.size == before) stale++ else stale = 0
                    onStatus("قريت ${cards.size} أوردر…")
                    if (stale >= 2) break
                    val scroller = findScrollable(content) ?: findScrollable(root)
                    if (scroller == null || !scroller.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) break
                    Thread.sleep(800)
                }
                onDone(cards.values.toList(), null)
            } catch (e: Throwable) {
                onDone(null, e.message ?: e.javaClass.simpleName)
            }
        }.start()
    }

    // ------------------------------------------------------------ تشخيص

    private val digits = Regex("[0-9٠-٩]{6,}")

    private fun mask(s: CharSequence?): String {
        if (s == null) return "null"
        return digits.replace(s.toString().replace("\n", "\\n")) { "#".repeat(it.value.length) }
    }

    fun dumpActive(): String {
        val root = rootInActiveWindow ?: return "مفيش نافذة نشطة"
        val sb = StringBuilder()
        sb.append("package=").append(root.packageName).append('\n')
        var count = 0
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40 || sb.length > 300_000) return
            count++
            val r = Rect()
            n.getBoundsInScreen(r)
            sb.append("  ".repeat(depth))
                .append(n.className)
                .append(" id=").append(n.viewIdResourceName)
                .append(" text=").append(mask(n.text))
                .append(" desc=").append(mask(n.contentDescription))
                .append(" clk=").append(n.isClickable)
                .append(" scr=").append(n.isScrollable)
                .append(" [").append(r.flattenToString()).append("]\n")
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        sb.append("\nnodes=").append(count).append('\n')
        return sb.toString()
    }
}
