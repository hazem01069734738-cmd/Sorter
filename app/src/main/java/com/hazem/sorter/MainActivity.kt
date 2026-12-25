package com.hazem.sorter

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var output: TextView
    private var lastDump = ""

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun btn(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t
        textSize = 16f
        setTextColor(Color.BLACK)
        setTypeface(null, Typeface.BOLD)
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#4FA3E0"))
            cornerRadius = dp(14).toFloat()
        }
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun enabled(): Boolean {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(this, DumpService::class.java)
        return s.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#1A1A1A")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1A1A1A"))
            setPadding(dp(18), dp(22), dp(18), dp(22))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        root.addView(TextView(this).apply {
            text = "مرتّب — نسخة تشخيص"
            textSize = 24f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = "1) فعّل الخدمة.\n2) دوس «ابدأ التصوير»، وفي 10 ثواني افتح تطبيق بوسطة على شاشة الأوردرات.\n3) ارجع هنا وابعتلي النتيجة (راجعها الأول وشيل أي اسم أو عنوان حساس)."
            textSize = 14f
            setTextColor(Color.parseColor("#B0B0B0"))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        root.addView(btn("1) تفعيل الخدمة") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

        root.addView(btn("2) ابدأ التصوير (10 ثواني)") { startCapture() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        status = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#4FA3E0"))
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(btn("نسخ") { copy() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        row.addView(btn("مشاركة") { share() }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        output = TextView(this).apply {
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#D0D0D0"))
            textDirection = View.TEXT_DIRECTION_LTR
            setTextIsSelectable(true)
        }
        root.addView(ScrollView(this).apply { addView(output) },
            LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) })

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        if (!enabled()) status.text = "⚠️ الخدمة مش مفعّلة"
    }

    private fun startCapture() {
        if (!enabled() || DumpService.instance == null) {
            Toast.makeText(this, "فعّل الخدمة الأول", Toast.LENGTH_LONG).show()
            return
        }
        for (i in 10 downTo 1) {
            handler.postDelayed({ status.text = "افتح بوسطة دلوقتي… $i" }, (10 - i) * 1000L)
        }
        handler.postDelayed({
            val s = DumpService.instance?.dumpActive() ?: "الخدمة مش شغالة"
            lastDump = s
            output.text = s.take(60_000)
            status.text = "تم. ارجع للتطبيق وانسخ أو شارك."
            // رجّع التطبيق للواجهة
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }, 10_000L)
    }

    private fun copy() {
        if (lastDump.isEmpty()) return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("dump", lastDump.take(200_000)))
        Toast.makeText(this, "اتنسخ", Toast.LENGTH_SHORT).show()
    }

    private fun share() {
        if (lastDump.isEmpty()) return
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, lastDump.take(100_000))
        startActivity(Intent.createChooser(i, "مشاركة"))
    }
}
