package bd.docscanner.app

import org.json.JSONArray
import org.json.JSONObject

enum class Filt(val en: String, val bn: String) {
    ORIGINAL("Original", "আসল"),
    AUTO("Auto", "অটো"),
    MAGIC("Magic color", "ম্যাজিক কালার"),
    LIGHTEN("Lighten", "উজ্জ্বল"),
    NO_SHADOW("No shadow", "ছায়া মুক্ত"),
    GRAY("Gray", "গ্রে"),
    BW("B&W", "সাদা-কালো"),
    BW_SOFT("B&W soft", "নরম সাদা-কালো")
}

val FULL_QUAD: List<Float> = listOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)

data class Annot(
    val type: String,               // ink, hl, text, sig, wm, stamp
    val color: Int = 0xFF000000.toInt(),
    val w: Float = 0.004f,          // stroke width / text size / image width (relative to page width)
    val pts: List<Float> = emptyList(),
    val text: String = "",
    val x: Float = 0f,
    val y: Float = 0f,
    val file: String = "",
    val alpha: Float = 1f
) {
    fun toJson() = JSONObject().apply {
        put("t", type); put("c", color); put("w", w.toDouble())
        put("p", JSONArray(pts.map { it.toDouble() }))
        put("s", text); put("x", x.toDouble()); put("y", y.toDouble()); put("f", file); put("a", alpha.toDouble())
    }

    companion object {
        fun from(o: JSONObject): Annot {
            val pa = o.optJSONArray("p") ?: JSONArray()
            return Annot(
                o.getString("t"), o.optInt("c"), o.optDouble("w", 0.004).toFloat(),
                List(pa.length()) { pa.getDouble(it).toFloat() },
                o.optString("s"), o.optDouble("x").toFloat(), o.optDouble("y").toFloat(),
                o.optString("f"), o.optDouble("a", 1.0).toFloat()
            )
        }
    }
}

data class PageM(
    val id: String,
    val quad: List<Float> = FULL_QUAD,
    val rot: Int = 0,
    val filter: Filt = Filt.AUTO,
    val bright: Int = 0,
    val contrast: Float = 1f,
    val sharp: Float = 0f,
    val denoise: Boolean = false,
    val annots: List<Annot> = emptyList(),
    val ver: Int = 0,
    val hasOcr: Boolean = false
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("q", JSONArray(quad.map { it.toDouble() })); put("r", rot)
        put("f", filter.name); put("b", bright); put("c", contrast.toDouble()); put("s", sharp.toDouble())
        put("d", denoise); put("v", ver); put("o", hasOcr)
        put("a", JSONArray(annots.map { it.toJson() }))
    }

    companion object {
        fun from(o: JSONObject): PageM {
            val qa = o.getJSONArray("q")
            val aa = o.optJSONArray("a") ?: JSONArray()
            return PageM(
                o.getString("id"), List(qa.length()) { qa.getDouble(it).toFloat() }, o.optInt("r"),
                runCatching { Filt.valueOf(o.optString("f")) }.getOrDefault(Filt.AUTO),
                o.optInt("b"), o.optDouble("c", 1.0).toFloat(), o.optDouble("s", 0.0).toFloat(),
                o.optBoolean("d"), List(aa.length()) { Annot.from(aa.getJSONObject(it)) },
                o.optInt("v"), o.optBoolean("o")
            )
        }
    }
}

data class DocM(
    val id: String,
    val name: String,
    val folder: String = "",
    val created: Long = System.currentTimeMillis(),
    val modified: Long = System.currentTimeMillis(),
    val starred: Boolean = false,
    val locked: Boolean = false,
    val pages: List<PageM> = emptyList(),
    val trashedAt: Long = 0L
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("n", name); put("fo", folder); put("cr", created); put("mo", modified)
        put("st", starred); put("lk", locked); put("tr", trashedAt)
        put("pg", JSONArray(pages.map { it.toJson() }))
    }

    companion object {
        fun from(o: JSONObject): DocM {
            val pa = o.optJSONArray("pg") ?: JSONArray()
            return DocM(
                o.getString("id"), o.optString("n"), o.optString("fo"), o.optLong("cr"), o.optLong("mo"),
                o.optBoolean("st"), o.optBoolean("lk"), List(pa.length()) { PageM.from(pa.getJSONObject(it)) },
                o.optLong("tr")
            )
        }
    }
}

data class FolderM(val id: String, val name: String)

enum class PageSize(val en: String, val bn: String, val w: Float, val h: Float) {
    FIT("Fit to image", "ছবির সাইজ", 0f, 0f),
    A4("A4", "A4", 595f, 842f),
    A5("A5", "A5", 420f, 595f),
    LETTER("Letter", "লেটার", 612f, 792f),
    LEGAL("Legal", "লিগ্যাল", 612f, 1008f)
}

enum class Quality(val en: String, val bn: String, val side: Int, val jpg: Int) {
    HIGH("High", "উচ্চ", 2400, 92),
    MEDIUM("Medium", "মাঝারি", 1700, 78),
    LOW("Low (small file)", "কম (ছোট ফাইল)", 1200, 60)
}

data class ExportOpts(
    val size: PageSize = PageSize.A4,
    val quality: Quality = Quality.HIGH,
    val margin: Int = 0,               // 0 none, 1 small, 2 big
    val password: String = "",
    val searchable: Boolean = false,
    val pageNumbers: Boolean = false
)
