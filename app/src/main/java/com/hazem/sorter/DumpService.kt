package com.hazem.sorter

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** كل النصوص اللي جوه كارت أوردر واحد في بوسطة، زي ما ظهرت على الشاشة. */
data class RawCard(
    val texts: List<String>,
    val fields: Map<String, String> = emptyMap(),
    val details: List<String> = emptyList()
)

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

    /** بيجمّع قيم العناصر اللي ليها id (زي orderCardAddress) جوه الكارت: id ← النص. */
    private fun gatherFields(n: AccessibilityNodeInfo?, out: MutableMap<String, String>, depth: Int = 0) {
        if (n == null || depth > 30) return
        val id = n.viewIdResourceName
        if (id != null) {
            val t = ArrayList<String>()
            gatherTexts(n, t)
            if (t.isNotEmpty()) out.putIfAbsent(id.substringAfter(":id/"), t.joinToString(" "))
        }
        for (i in 0 until n.childCount) gatherFields(n.getChild(i), out, depth + 1)
    }

    private fun isOrderCard(n: AccessibilityNodeInfo): Boolean {
        val id = n.viewIdResourceName ?: return false
        return id.contains("OrderCard", ignoreCase = true) && !id.contains("Button", ignoreCase = true)
    }

    private fun addCard(card: RawCard, key: String, out: MutableMap<String, RawCard>) {
        val old = out[key]
        out[key] = if (old == null) card
        else RawCard((old.texts + card.texts).distinct(), old.fields + card.fields)
    }

    private fun collectCards(n: AccessibilityNodeInfo?, out: MutableMap<String, RawCard>, depth: Int = 0) {
        if (n == null || depth > 30 || isSkipped(n)) return
        if (isOrderCard(n)) {
            val texts = ArrayList<String>()
            gatherTexts(n, texts)
            val fields = LinkedHashMap<String, String>()
            for (i in 0 until n.childCount) gatherFields(n.getChild(i), fields)
            if (texts.isNotEmpty()) {
                val key = fields["orderCardAddress"] ?: texts.joinToString("|")
                addCard(RawCard(texts, fields), key, out)
            }
            return
        }
        // احتياطي لو الكارت مالوش id معروف
        val texts = ArrayList<String>()
        gatherTexts(n, texts)
        if (n.isClickable && texts.size >= 2) {
            addCard(RawCard(texts), texts.joinToString("|"), out)
            return
        }
        for (i in 0 until n.childCount) collectCards(n.getChild(i), out, depth + 1)
    }

    private fun findByText(n: AccessibilityNodeInfo?, text: String, depth: Int = 0): AccessibilityNodeInfo? {
        if (n == null || depth > 30) return null
        if (n.text?.toString()?.trim() == text) return n
        for (i in 0 until n.childCount) {
            val r = findByText(n.getChild(i), text, depth + 1)
            if (r != null) return r
        }
        return null
    }

    private fun clickableAncestor(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var c = n
        var i = 0
        while (c != null && i < 6) {
            if (c.isClickable) return c
            c = c.parent
            i++
        }
        return null
    }

    private fun cardKey(card: AccessibilityNodeInfo): String {
        val f = LinkedHashMap<String, String>()
        for (i in 0 until card.childCount) gatherFields(card.getChild(i), f)
        val t = ArrayList<String>()
        gatherTexts(card, t)
        return f["orderCardAddress"] ?: t.joinToString("|")
    }

    private fun collectCardNodes(n: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int = 0) {
        if (n == null || depth > 30 || isSkipped(n)) return
        if (isOrderCard(n)) {
            out.add(n)
            return
        }
        for (i in 0 until n.childCount) collectCardNodes(n.getChild(i), out, depth + 1)
    }

    private fun onBosta(): Boolean = rootInActiveWindow?.packageName?.toString() == BOSTA

    private fun selectTab(tab: String, onStatus: (String) -> Unit) {
        val rt = rootInActiveWindow ?: return
        val tabs = findById(rt, "routeListStateTabs")
        val target = clickableAncestor(findByText(tabs, tab))
        if (target != null) {
            onStatus("بفتح تاب $tab…")
            target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            Thread.sleep(1500)
        }
    }

    private fun scrollToTop() {
        var content = findById(rootInActiveWindow, "routeListContent")
        var back = 0
        while (content != null && back < 40) {
            val sc = findScrollable(content) ?: content.takeIf { it.isScrollable } ?: break
            if (!sc.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) break
            Thread.sleep(250)
            content = findById(rootInActiveWindow, "routeListContent")
            back++
        }
    }

    private fun waitForList() {
        for (i in 0 until 14) {
            val rt = rootInActiveWindow
            if (rt != null && rt.packageName?.toString() == BOSTA && findById(rt, "routeListContent") != null) {
                Thread.sleep(600)
                return
            }
            Thread.sleep(300)
        }
    }

    /** لو شاشة تفاصيل الأوردر مفتوحة: بترجّع كل نصوصها، وبترجع للقايمة. */
    private fun readDetailsAndGoBack(): List<String>? {
        val rt = rootInActiveWindow ?: return null
        if (rt.packageName?.toString() != BOSTA || findById(rt, "deliveryDetailsTopAppBar") == null) return null
        val t = ArrayList<String>()
        gatherTexts(rt, t)
        performGlobalAction(GLOBAL_ACTION_BACK)
        waitForList()
        return t
    }

    /**
     * بتشتغل في thread لوحدها.
     * tab = اسم التاب (مثلاً "جاري العمل") أو null للتاب الحالي.
     * withDetails = تفتح كل أوردر وتقرا شاشة تفاصيله (رقم الأوردر والعميل) وترجع.
     */
    fun scanOrders(
        tab: String?,
        withDetails: Boolean,
        onStatus: (String) -> Unit,
        onDone: (List<RawCard>?, String?) -> Unit
    ) {
        Thread {
            try {
                val first = rootInActiveWindow
                if (first == null || first.packageName?.toString() != BOSTA) {
                    onDone(null, "افتح بوسطة على شاشة خط السير وجرّب تاني")
                    return@Thread
                }
                if (findById(first, "routeListContent") == null) {
                    onDone(null, "مش لاقي شاشة خط السير. افتحها وجرّب تاني")
                    return@Thread
                }
                if (tab != null) selectTab(tab, onStatus)
                scrollToTop()

                // المرحلة 1: قراءة الكروت من القايمة
                val cards = LinkedHashMap<String, RawCard>()
                var stale = 0
                var steps = 0
                while (steps < 80) {
                    steps++
                    val rt = rootInActiveWindow
                    if (rt == null || rt.packageName?.toString() != BOSTA) {
                        onDone(null, "بوسطة اتقفلت أثناء القراءة")
                        return@Thread
                    }
                    val ct = findById(rt, "routeListContent")
                    if (ct == null) {
                        onDone(null, "مش لاقي شاشة خط السير")
                        return@Thread
                    }
                    val beforeKeys = cards.size
                    val beforeTexts = cards.values.sumOf { it.texts.size }
                    collectCards(ct, cards)
                    val changed = cards.size != beforeKeys || cards.values.sumOf { it.texts.size } != beforeTexts
                    if (changed) stale = 0 else stale++
                    onStatus("قريت ${cards.size} أوردر…")
                    if (stale >= 2) break
                    val scroller = findScrollable(ct) ?: ct.takeIf { it.isScrollable }
                    if (scroller == null || !scroller.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) break
                    Thread.sleep(800)
                }

                // المرحلة 2: فتح كل أوردر وقراءة تفاصيله
                if (withDetails && cards.isNotEmpty()) {
                    scrollToTop()
                    val done = HashSet<String>()
                    var idle = 0
                    var guard = 0
                    while (guard < 400) {
                        guard++
                        val rt = rootInActiveWindow
                        val ct = if (rt != null && rt.packageName?.toString() == BOSTA) findById(rt, "routeListContent") else null
                        if (ct == null) break
                        val nodes = ArrayList<AccessibilityNodeInfo>()
                        collectCardNodes(ct, nodes)
                        val target = nodes.firstOrNull { cardKey(it) !in done }
                        if (target != null) {
                            idle = 0
                            val key = cardKey(target)
                            done.add(key)
                            onStatus("بقرا تفاصيل أوردر ${done.size}/${cards.size}…")
                            if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                                Thread.sleep(1700)
                                val d = readDetailsAndGoBack()
                                val old = cards[key]
                                if (d != null && old != null) cards[key] = RawCard(old.texts, old.fields, d)
                            }
                            continue
                        }
                        idle++
                        if (idle >= 3) break
                        val sc = findScrollable(ct) ?: ct.takeIf { it.isScrollable } ?: break
                        if (!sc.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) break
                        Thread.sleep(800)
                    }
                }
                onDone(cards.values.toList(), null)
            } catch (e: Throwable) {
                onDone(null, e.message ?: e.javaClass.simpleName)
            }
        }.start()
    }

    /** بتفتح أوردر معيّن في بوسطة (بالعنوان) من شاشة خط السير. بترجّع null لو نجحت أو رسالة الخطأ. */
    fun openOrder(tab: String?, address: String, onStatus: (String) -> Unit, onDone: (String?) -> Unit) {
        Thread {
            try {
                val first = rootInActiveWindow
                if (first == null || first.packageName?.toString() != BOSTA) {
                    onDone("افتح بوسطة الأول")
                    return@Thread
                }
                // لو على شاشة تفاصيل، ارجع للقايمة
                if (findById(first, "routeListContent") == null) {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    waitForList()
                }
                if (tab != null) selectTab(tab, onStatus)
                scrollToTop()
                var idle = 0
                for (i in 0 until 60) {
                    val rt = rootInActiveWindow
                    val ct = if (rt != null && rt.packageName?.toString() == BOSTA) findById(rt, "routeListContent") else null
                    if (ct == null) {
                        onDone("مش لاقي شاشة خط السير")
                        return@Thread
                    }
                    val nodes = ArrayList<AccessibilityNodeInfo>()
                    collectCardNodes(ct, nodes)
                    val hit = nodes.firstOrNull { cardKey(it) == address }
                    if (hit != null) {
                        onDone(if (hit.performAction(AccessibilityNodeInfo.ACTION_CLICK)) null else "معرفتش أفتح الأوردر")
                        return@Thread
                    }
                    idle++
                    val sc = findScrollable(ct) ?: ct.takeIf { it.isScrollable }
                    if (sc == null || !sc.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) break
                    Thread.sleep(800)
                }
                onDone("مش لاقي الأوردر في التاب ده")
            } catch (e: Throwable) {
                onDone(e.message ?: e.javaClass.simpleName)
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
