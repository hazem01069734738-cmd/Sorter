package com.hazem.sorter

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * نسخة تشخيص: بتطلّع شجرة عناصر الشاشة المفتوحة (نصوص، IDs، أماكن) كنص،
 * عشان نعرف تطبيق بوسطة بيعرض إيه وبأي شكل. الأرقام الطويلة (تليفونات) بتتغطّى تلقائي.
 */
class DumpService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: DumpService? = null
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

    private val digits = Regex("[0-9٠-٩]{6,}")

    private fun mask(s: CharSequence?): String {
        if (s == null) return "null"
        return digits.replace(s.toString().replace("\n", "\\n")) { "#".repeat(it.value.length) }
    }

    fun dumpActive(): String {
        val root = rootInActiveWindow ?: return "مفيش نافذة نشطة (يمكن التطبيق مانع القراءة)"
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
                .append(" [").append(r.flattenToString()).append("]\n")
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        sb.append("\nnodes=").append(count).append('\n')
        return sb.toString()
    }
}
