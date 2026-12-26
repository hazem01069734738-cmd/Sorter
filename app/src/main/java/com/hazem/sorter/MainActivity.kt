package com.hazem.sorter

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var ordersBox: LinearLayout
    private lateinit var nearestBox: CheckBox
    private var orders: List<Order> = emptyList() // في الذاكرة بس، بتتمسح لما التطبيق يتقفل
    private val tabNames = listOf("جاري العمل", "مؤجل", "ملغي")
    private var tabIdx = 0
    private lateinit var tabBtn: TextView
    private lateinit var detailsBox: CheckBox
    private var lastTab = ""

    private val BG = Color.parseColor("#1A1A1A")
    private val CARD = Color.parseColor("#262626")
    private val ACCENT = Color.parseColor("#4FA3E0")
    private val MUTED = Color.parseColor("#9A9A9A")

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun btn(t: String, filled: Boolean = true, onClick: () -> Unit) = TextView(this).apply {
        text = t
        textSize = 15f
        setTextColor(if (filled) Color.BLACK else ACCENT)
        setTypeface(null, Typeface.BOLD)
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = GradientDrawable().apply {
            setColor(if (filled) ACCENT else Color.TRANSPARENT)
            if (!filled) setStroke(dp(1), ACCENT)
            cornerRadius = dp(12).toFloat()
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
        window.statusBarColor = BG
        window.navigationBarColor = BG

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(12))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        root.addView(TextView(this).apply {
            text = "مرتّب"
            textSize = 26f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = "بيقرا أوردرات بوسطة ويرتّبها. البيانات على موبايلك بس."
            textSize = 13f
            setTextColor(MUTED)
        })

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(btn("1) تفعيل الخدمة", false) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        row1.addView(btn("🔍 تشخيص", false) { startDiag() }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(row1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        tabBtn = btn("التاب: ${tabNames[0]} ▾", false) {
            tabIdx = (tabIdx + 1) % tabNames.size
            tabBtn.text = "التاب: ${tabNames[tabIdx]} ▾"
        }
        root.addView(tabBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        root.addView(btn("2) اقرا الأوردرات من بوسطة") { startScan() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        nearestBox = CheckBox(this).apply {
            text = "ترتيب بالأقرب (بيبعت العناوين لخدمة خرائط جوجل عشان يحدد مواقعها)"
            setTextColor(Color.parseColor("#D0D0D0"))
            textSize = 13f
            isChecked = getSharedPreferences("sorter", MODE_PRIVATE).getBoolean("nearest", false)
            setOnCheckedChangeListener { _, v ->
                getSharedPreferences("sorter", MODE_PRIVATE).edit().putBoolean("nearest", v).apply()
                if (v) requestPermissions(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1
                )
            }
        }
        root.addView(nearestBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        detailsBox = CheckBox(this).apply {
            text = "اقرا تفاصيل كل أوردر (أبطأ، بس بيجيب رقم الأوردر والعميل)"
            setTextColor(Color.parseColor("#D0D0D0"))
            textSize = 13f
            isChecked = getSharedPreferences("sorter", MODE_PRIVATE).getBoolean("details", true)
            setOnCheckedChangeListener { _, v ->
                getSharedPreferences("sorter", MODE_PRIVATE).edit().putBoolean("details", v).apply()
            }
        }
        root.addView(detailsBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })

        status = TextView(this).apply {
            textSize = 14f
            setTextColor(ACCENT)
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        ordersBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(ordersBox) },
            LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })

        setContentView(root.also { it.setBackgroundColor(BG) })
    }

    override fun onResume() {
        super.onResume()
        if (!enabled()) status.text = "⚠️ فعّل الخدمة الأول (الزرار 1)"
    }

    // ------------------------------------------------------------ قراءة وترتيب

    private fun toMain(f: () -> Unit) { handler.post { f() } }

    private fun startScan() {
        val svc = DumpService.instance
        if (!enabled() || svc == null) {
            Toast.makeText(this, "فعّل الخدمة الأول", Toast.LENGTH_LONG).show()
            return
        }
        val launch = packageManager.getLaunchIntentForPackage(DumpService.BOSTA)
        if (launch == null) {
            Toast.makeText(this, "تطبيق بوسطة مش متسطّب", Toast.LENGTH_LONG).show()
            return
        }
        status.text = "بفتح بوسطة… ماتلمسش الشاشة"
        lastTab = tabNames[tabIdx]
        startActivity(launch)
        handler.postDelayed({
            svc.scanOrders(
                tab = tabNames[tabIdx],
                withDetails = detailsBox.isChecked,
                onStatus = { s -> toMain { status.text = s } },
                onDone = { cards, err ->
                    if (cards == null) {
                        toMain { status.text = err ?: "حصل خطأ"; bringToFront() }
                    } else {
                        processCards(cards)
                    }
                }
            )
        }, 2500L)
    }

    private fun processCards(cards: List<RawCard>) {
        val nearest = nearestBox.isChecked
        Thread {
            val parsed = cards.map { Parser.parse(it) }
            val sorted = Sorter.sort(this, parsed, nearest) { s -> toMain { status.text = s } }
            toMain {
                orders = sorted
                render()
                bringToFront()
            }
        }.start()
    }

    private fun bringToFront() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    // ------------------------------------------------------------ العرض

    private fun field(label: String, value: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(TextView(context).apply {
            text = "$label:"
            textSize = 13f
            setTextColor(MUTED)
        }, LinearLayout.LayoutParams(dp(92), -2))
        addView(TextView(context).apply {
            text = value.ifEmpty { "—" }
            textSize = 15f
            setTextColor(Color.WHITE)
            setTextIsSelectable(true)
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun render() {
        ordersBox.removeAllViews()
        status.text = if (orders.isEmpty()) "مفيش أوردرات اتقرت" else "✓ ${orders.size} أوردر، مرتّبين"
        orders.forEachIndexed { i, o ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = GradientDrawable().apply {
                    setColor(CARD)
                    cornerRadius = dp(14).toFloat()
                }
            }
            val dist = o.distKm?.let { String.format(Locale.US, "  •  %.1f كم", it) } ?: ""
            card.addView(TextView(this).apply {
                text = "#${i + 1}$dist"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ACCENT)
            })
            card.addView(field("رقم الأوردر", o.id))
            if (o.customer.isNotEmpty()) card.addView(field("اسم العميل", o.customer))
            card.addView(field("رقم العميل", o.phone))
            card.addView(field("المكان", o.area))
            card.addView(field("الموقع", o.address))
            if (o.business.isNotEmpty()) card.addView(field("المتجر", o.business))
            if (o.cod.isNotEmpty()) card.addView(field("المبلغ", o.cod))
            for (x in o.extras) card.addView(field("تفاصيل", x))

            val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row1.addView(btn("📞 اتصال", false) {
                if (o.phone.isEmpty()) noPhone()
                else startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${o.phone}")))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
            row1.addView(btn("💬 واتساب", false) {
                if (o.phone.isEmpty()) {
                    noPhone()
                } else {
                    val d = o.phone.filter { it.isDigit() }
                    val intl = when {
                        d.startsWith("20") -> d
                        d.startsWith("0") -> "20" + d.substring(1)
                        else -> "20$d"
                    }
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$intl")))
                    } catch (e: Exception) {
                        Toast.makeText(this, "مقدرتش أفتح واتساب", Toast.LENGTH_SHORT).show()
                    }
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(row1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

            val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row2.addView(btn("🗺 خريطة", false) {
                if (o.address.isEmpty()) return@btn
                val q = Uri.encode(o.address)
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$q")))
                } catch (e: Exception) {
                    Toast.makeText(this, "مفيش تطبيق خرائط", Toast.LENGTH_SHORT).show()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
            row2.addView(btn("↗ افتحه في بوسطة", false) { openInBosta(o) }, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(row2, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

            // النصوص الخام زي ما اتقرت، للتأكد إن التقسيم صح
            card.addView(TextView(this).apply {
                text = "الخام: " + o.raw.joinToString("  |  ")
                textSize = 10f
                setTextColor(Color.parseColor("#6A6A6A"))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

            ordersBox.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
    }

    private fun noPhone() {
        Toast.makeText(this, "رقم العميل مش ظاهر في بوسطة. افتح الأوردر هناك واتصل منه", Toast.LENGTH_LONG).show()
    }

    /** بيفتح الأوردر ده نفسه جوه بوسطة (بيدوّر عليه في القايمة ويدوس عليه). */
    private fun openInBosta(o: Order) {
        val svc = DumpService.instance
        val launch = packageManager.getLaunchIntentForPackage(DumpService.BOSTA)
        if (svc == null || launch == null || !enabled()) {
            Toast.makeText(this, "فعّل الخدمة وتأكد إن بوسطة متسطّب", Toast.LENGTH_LONG).show()
            return
        }
        status.text = "بفتح الأوردر في بوسطة…"
        startActivity(launch)
        handler.postDelayed({
            svc.openOrder(
                tab = lastTab.ifEmpty { null },
                address = o.address,
                onStatus = { s -> toMain { status.text = s } },
                onDone = { err ->
                    toMain {
                        status.text = err ?: ""
                    }
                }
            )
        }, 2000L)
    }

    // ------------------------------------------------------------ تشخيص

    private fun startDiag() {
        if (!enabled() || DumpService.instance == null) {
            Toast.makeText(this, "فعّل الخدمة الأول", Toast.LENGTH_LONG).show()
            return
        }
        status.text = "افتح الشاشة المطلوبة في بوسطة… التصوير بعد 10 ثواني"
        handler.postDelayed({
            val s = DumpService.instance?.dumpActive() ?: "الخدمة مش شغالة"
            bringToFront()
            AlertDialog.Builder(this)
                .setTitle("نتيجة التشخيص")
                .setMessage(s.take(8000))
                .setPositiveButton("نسخ الكل") { _, _ ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("dump", s.take(200_000)))
                }
                .setNegativeButton("إغلاق", null)
                .show()
            status.text = ""
        }, 10_000L)
    }
}
