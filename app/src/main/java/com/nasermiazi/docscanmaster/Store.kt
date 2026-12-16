package com.nasermiazi.docscanmaster

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

fun t(bn: String, en: String) = if (Prefs.lang == "bn") bn else en

object Prefs {
    private lateinit var sp: SharedPreferences
    var lang by mutableStateOf("bn"); private set
    var theme by mutableStateOf("system"); private set
    var grid by mutableStateOf(false); private set
    var sort by mutableStateOf("updated"); private set
    var pageSize by mutableStateOf("A4"); private set
    var quality by mutableStateOf(85); private set
    var pin by mutableStateOf(""); private set
    fun init(c: Context) {
        sp = c.getSharedPreferences("prefs", 0)
        lang = sp.getString("lang", "bn")!!; theme = sp.getString("theme", "system")!!
        grid = sp.getBoolean("grid", false); sort = sp.getString("sort", "updated")!!
        pageSize = sp.getString("pageSize", "A4")!!; quality = sp.getInt("quality", 85)
        pin = sp.getString("pin", "")!!
    }
    fun putLang(v: String) { lang = v; sp.edit().putString("lang", v).apply() }
    fun putTheme(v: String) { theme = v; sp.edit().putString("theme", v).apply() }
    fun putGrid(v: Boolean) { grid = v; sp.edit().putBoolean("grid", v).apply() }
    fun putSort(v: String) { sort = v; sp.edit().putString("sort", v).apply() }
    fun putPageSize(v: String) { pageSize = v; sp.edit().putString("pageSize", v).apply() }
    fun putQuality(v: Int) { quality = v; sp.edit().putInt("quality", v).apply() }
    private fun hash(v: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest("docscanmaster:$v".toByteArray()).joinToString("") { "%02x".format(it) }
    fun setPinCode(v: String) { pin = if (v.isEmpty()) "" else hash(v); sp.edit().putString("pin", pin).apply() }
    fun checkPin(v: String) = hash(v) == pin
}

data class Page(
    val id: String = UUID.randomUUID().toString(),
    val quad: FloatArray = FULL_QUAD.copyOf(),
    val edit: Edit = Edit(),
    val ocr: String = "",
)

data class Edit(val filter: String = "magic", val brightness: Float = 0f, val contrast: Float = 1f, val rotation: Int = 0)

data class Doc(
    val id: String, val name: String, val folder: String = "", val fav: Boolean = false,
    val trashed: Boolean = false, val created: Long, val updated: Long, val pages: List<Page>,
)

val FULL_QUAD = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)

object Store {
    private lateinit var root: File
    lateinit var sigDir: File
    var docs by mutableStateOf(listOf<Doc>()); private set
    var folders by mutableStateOf(listOf<String>()); private set

    fun init(c: Context) {
        root = File(c.filesDir, "docs").apply { mkdirs() }
        sigDir = File(c.filesDir, "signatures").apply { mkdirs() }
        reload()
    }
    fun rootDir() = root
    fun reload() {
        docs = root.listFiles().orEmpty().mapNotNull { read(File(it, "meta.json")) }
        val f = File(root, "folders.json")
        val saved = if (f.exists()) runCatching { JSONArray(f.readText()).let { a -> List(a.length()) { a.getString(it) } } }.getOrDefault(listOf()) else listOf()
        folders = (saved + docs.map { it.folder }.filter { it.isNotEmpty() }).distinct()
    }
    private fun read(f: File): Doc? = runCatching {
        val o = JSONObject(f.readText())
        val a = o.getJSONArray("pages")
        Doc(o.getString("id"), o.getString("name"), o.optString("folder"), o.optBoolean("fav"), o.optBoolean("trashed"),
            o.getLong("created"), o.getLong("updated"), List(a.length()) { i ->
                val p = a.getJSONObject(i); val q = p.getJSONArray("quad")
                Page(p.getString("id"), FloatArray(8) { q.getDouble(it).toFloat() },
                    Edit(p.optString("filter", "original"), p.optDouble("b", 0.0).toFloat(), p.optDouble("c", 1.0).toFloat(), p.optInt("rot")),
                    p.optString("ocr"))
            })
    }.getOrNull()

    @Synchronized fun save(d: Doc) {
        val o = JSONObject().put("id", d.id).put("name", d.name).put("folder", d.folder).put("fav", d.fav)
            .put("trashed", d.trashed).put("created", d.created).put("updated", d.updated)
            .put("pages", JSONArray(d.pages.map { p ->
                JSONObject().put("id", p.id).put("quad", JSONArray(p.quad.map { it.toDouble() }))
                    .put("filter", p.edit.filter).put("b", p.edit.brightness.toDouble()).put("c", p.edit.contrast.toDouble())
                    .put("rot", p.edit.rotation).put("ocr", p.ocr)
            }))
        val dir = File(root, d.id).apply { mkdirs() }
        val tmp = File(dir, "meta.tmp"); tmp.writeText(o.toString()); tmp.renameTo(File(dir, "meta.json"))
        docs = docs.filter { it.id != d.id } + d
    }
    fun get(id: String) = docs.find { it.id == id }
    @Synchronized fun update(id: String, touch: Boolean = true, f: (Doc) -> Doc) {
        val d = get(id) ?: return
        save(f(d).let { if (touch) it.copy(updated = System.currentTimeMillis()) else it })
    }
    fun create(name: String = defaultName(), folder: String = ""): Doc {
        val now = System.currentTimeMillis()
        return Doc(UUID.randomUUID().toString(), name, folder, created = now, updated = now, pages = listOf()).also { save(it) }
    }
    fun defaultName() = "Doc Scan " + SimpleDateFormat("dd-MM-yyyy HH.mm", Locale.US).format(Date())
    fun orig(docId: String, p: Page) = File(root, "$docId/${p.id}_orig.jpg")
    fun out(docId: String, p: Page) = File(root, "$docId/${p.id}.jpg")
    fun deleteForever(id: String) { File(root, id).deleteRecursively(); docs = docs.filter { it.id != id } }
    fun deletePage(docId: String, p: Page) {
        update(docId) { it.copy(pages = it.pages.filter { x -> x.id != p.id }) }
        orig(docId, p).delete(); out(docId, p).delete()
    }
    fun addFolder(n: String) {
        folders = (folders + n).distinct()
        File(root, "folders.json").writeText(JSONArray(folders).toString())
    }
    fun deleteFolder(n: String) {
        docs.filter { it.folder == n }.forEach { d -> save(d.copy(folder = "")) }
        folders = folders - n
        File(root, "folders.json").writeText(JSONArray(folders).toString())
    }
    fun merge(ids: List<String>): Doc {
        val target = create()
        val pages = mutableListOf<Page>()
        ids.mapNotNull { get(it) }.forEach { src ->
            src.pages.forEach { p ->
                val np = p.copy(id = UUID.randomUUID().toString())
                orig(src.id, p).copyTo(orig(target.id, np), true)
                out(src.id, p).copyTo(out(target.id, np), true)
                pages += np
            }
        }
        return target.copy(pages = pages).also { save(it) }
    }
}
