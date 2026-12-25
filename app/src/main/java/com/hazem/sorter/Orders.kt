package com.hazem.sorter

import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import java.util.Locale

data class Order(
    val id: String,
    val phone: String,
    val area: String,
    val address: String,
    val raw: List<String>,
    var distKm: Double? = null
)

/** تحويل كروت بوسطة الخام لحقول: رقم الأوردر، رقم العميل، المكان، الموقع (العنوان). */
object Parser {
    private val phoneRe = Regex("(?<!\\d)(?:\\+?20)?0?1[0125]\\d{8}(?!\\d)")
    private val idRe = Regex("(?<!\\d)\\d{6,}(?!\\d)")
    private val arabicRe = Regex("[\\u0600-\\u06FF]")
    private val moneyRe = Regex("ج\\.?\\s?م|جنيه|EGP", RegexOption.IGNORE_CASE)
    private val statusWords = setOf(
        "جاري العمل", "مؤجل", "ملغي", "تم بنجاح", "توصيل", "استلام", "مرتجع", "تحصيل", "نقدي"
    )

    fun norm(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            sb.append(
                when (ch) {
                    in '٠'..'٩' -> ('0' + (ch - '٠'))
                    in '۰'..'۹' -> ('0' + (ch - '۰'))
                    else -> ch
                }
            )
        }
        return sb.toString()
    }

    fun parse(c: RawCard): Order {
        val texts = c.texts.map { norm(it.trim()) }

        val phone = texts.firstNotNullOfOrNull { phoneRe.find(it)?.value } ?: ""

        val id = texts
            .flatMap { t -> idRe.findAll(t).map { it.value }.toList() }
            .firstOrNull { phone.isEmpty() || !phone.contains(it) } ?: ""

        val words = texts.filter {
            arabicRe.containsMatchIn(it) && it !in statusWords && !it.startsWith("نوع") && !moneyRe.containsMatchIn(it)
        }
        val address = words.maxByOrNull { it.length } ?: ""
        val shortOne = words
            .filter { it != address && it.length in 2..30 }
            .minByOrNull { it.length }
        val area = shortOne
            ?: address.split('،', ',', '-', '–').map { it.trim() }.lastOrNull { it.isNotEmpty() }
            ?: ""

        return Order(id, phone, area, address, c.texts)
    }
}

object Geo {
    fun myLocation(ctx: Context): Location? {
        return try {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            var best: Location? = null
            for (p in lm.getProviders(true)) {
                val l = lm.getLastKnownLocation(p) ?: continue
                if (best == null || l.time > best.time) best = l
            }
            best
        } catch (e: SecurityException) {
            null
        }
    }

    /** بيبعت العنوان لخدمة الخرائط (Geocoder) ويرجّع (lat, lng) أو null. */
    fun geocode(ctx: Context, address: String): Pair<Double, Double>? {
        return try {
            if (!Geocoder.isPresent()) return null
            val g = Geocoder(ctx, Locale("ar", "EG"))
            @Suppress("DEPRECATION")
            val r = g.getFromLocationName("$address، مصر", 1)
            if (r.isNullOrEmpty()) null else Pair(r[0].latitude, r[0].longitude)
        } catch (e: Exception) {
            null
        }
    }

    fun distKm(from: Location, lat: Double, lng: Double): Double {
        val res = FloatArray(1)
        Location.distanceBetween(from.latitude, from.longitude, lat, lng, res)
        return res[0] / 1000.0
    }
}

object Sorter {
    /** بيرتّب: بالأقرب لو فيه موقع ومسموح بالخرائط، وإلا بيجمّع الأوردرات حسب المكان. */
    fun sort(ctx: Context, list: List<Order>, nearest: Boolean, onStatus: (String) -> Unit): List<Order> {
        val grouped: List<Order> = list.groupBy { it.area }.values.flatten()
        if (!nearest) return grouped
        val me = Geo.myLocation(ctx) ?: return grouped
        val cache = HashMap<String, Pair<Double, Double>?>()
        var n = 0
        for (o in list) {
            n++
            onStatus("بحدد مواقع الأوردرات… $n/${list.size}")
            val key = o.address.ifEmpty { o.area }
            if (key.isEmpty()) continue
            val pos = cache.getOrPut(key) { Geo.geocode(ctx, key) } ?: continue
            o.distKm = Geo.distKm(me, pos.first, pos.second)
        }
        val withDist = grouped.filter { it.distKm != null }.sortedBy { it.distKm }
        val without = grouped.filter { it.distKm == null }
        return withDist + without
    }
}
