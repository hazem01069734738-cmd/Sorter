package com.hazem.sorter

import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import java.util.Locale

data class Order(
    val id: String,
    val phone: String,
    val customer: String,
    val business: String,
    val cod: String,
    val area: String,
    val address: String,
    val extras: List<String>,
    val raw: List<String>,
    var distKm: Double? = null
)

/** تحويل كروت بوسطة الخام لحقول، بالاعتماد على أسماء العناصر (ids) في بوسطة. */
object Parser {
    private val phoneRe = Regex("(?<!\\d)(?:\\+?20)?0?1[0125]\\d{8}(?!\\d)")
    private val hashRe = Regex("#\\s?(\\d{6,})")
    private val arabicRe = Regex("[\\u0600-\\u06FF]")
    private val stopRe = Regex("\\s(?:قرية|قريه|شارع|ش|عمارة|عماره|عقار|بالقرب|بجوار|أمام|امام|ميدان|برج|مبنى)(?=\\s|$)")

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

    /** المكان = بداية العنوان لحد أول كلمة تفصيلية (قرية، شارع، بالقرب…) */
    fun areaOf(address: String): String {
        val a = address.trim()
        val m = stopRe.find(a)
        if (m != null && m.range.first > 3) return a.substring(0, m.range.first).trim()
        return a.split('،', ',').map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: ""
    }

    fun parse(c: RawCard): Order {
        val f = c.fields
        val used = HashSet<String>()

        fun pick(vararg keys: String): String? {
            for ((k, v) in f) {
                if (k.contains("Button", ignoreCase = true)) continue
                if (keys.any { k.contains(it, ignoreCase = true) }) {
                    used.add(k)
                    return v
                }
            }
            return null
        }

        val allTexts = (c.texts + c.details).map { norm(it.trim()) }

        var address = pick("address") ?: ""
        if (address.isEmpty()) {
            address = allTexts.filter { arabicRe.containsMatchIn(it) }.maxByOrNull { it.length } ?: ""
        }

        val phoneField = pick("phone", "mobile")?.let { norm(it) }
        val phone = (phoneField?.let { phoneRe.find(it)?.value ?: it })
            ?: allTexts.firstNotNullOfOrNull { phoneRe.find(it)?.value }
            ?: ""

        // رقم الأوردر في بوسطة بيبقى مكتوب جنبه # (بيظهر في شاشة التفاصيل)
        val id = allTexts.firstNotNullOfOrNull { hashRe.find(it)?.groupValues?.get(1) }
            ?: pick("tracking", "barcode", "ordernumber", "orderid", "shipment")?.let { norm(it).filter { ch -> ch.isDigit() } }
            ?: ""
        val customer = pick("customer", "consignee", "receiver", "recipient") ?: ""
        val business = pick("business", "merchant", "store") ?: ""
        val cod = pick("cod", "amount", "price", "cash")?.let { norm(it) } ?: ""
        val areaField = pick("area", "zone", "district", "city")
        val area = areaField ?: areaOf(address)

        // أي حقول تانية ليها id وماتعرفتش (غير الأزرار) بتتعرض عشان نتعلم منها
        val extras = f.entries
            .filter { !it.key.contains("Button", ignoreCase = true) && it.key !in used }
            .map { it.value }

        val raw = if (c.details.isEmpty()) c.texts else c.texts + listOf("— التفاصيل —") + c.details
        return Order(id, phone, customer, business, cod, area, address, extras, raw)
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
        if (address.isBlank()) return null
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
            // أول محاولة بالعنوان الكامل، ولو فشلت بالمكان بس
            val pos = cache.getOrPut(o.address) { Geo.geocode(ctx, o.address) }
                ?: cache.getOrPut("area:" + o.area) { Geo.geocode(ctx, o.area) }
                ?: continue
            o.distKm = Geo.distKm(me, pos.first, pos.second)
        }
        val withDist = grouped.filter { it.distKm != null }.sortedBy { it.distKm }
        val without = grouped.filter { it.distKm == null }
        return withDist + without
    }
}
