package com.alideniz.adtfiles.ui

import com.alideniz.adtfiles.data.Category
import com.alideniz.adtfiles.data.Clipboard
import org.json.JSONArray
import org.json.JSONObject

/** Gezinme yığınını kayıtlı duruma (Bundle) sığacak küçük bir JSON'a çevirir. */
internal object NavCodec {
    private const val MAX_SCREENS = 12
    private const val MAX_PATHS = 400

    class Nav(val screens: List<Screen>, val selection: Set<String>, val clipboard: Clipboard?)

    fun encode(screens: List<Screen>, selection: Set<String>, clipboard: Clipboard?): String {
        val arr = JSONArray()
        // Kök tarayıcı + en üstteki ekranlar yeter.
        val kept = if (screens.size <= MAX_SCREENS) screens else screens.take(1) + screens.takeLast(MAX_SCREENS - 1)
        for (s in kept) arr.put(one(s))
        val o = JSONObject().put("s", arr)
        if (selection.size in 1..MAX_PATHS) o.put("sel", JSONArray(selection.toList()))
        if (clipboard != null && clipboard.paths.size <= MAX_PATHS) {
            o.put("clip", JSONArray(clipboard.paths)).put("cut", clipboard.cut)
        }
        return o.toString()
    }

    private fun one(s: Screen): JSONObject {
        val o = JSONObject()
        return when (s) {
            is Screen.Browser -> o.put("t", "browser").put("p", s.dir)
            is Screen.Archive -> o.put("t", "archive").put("p", s.path).put("i", s.innerDir)
            is Screen.Search -> o.put("t", "search").put("p", s.root)
            is Screen.Editor -> o.put("t", "editor").put("p", s.path)
            is Screen.Image -> {
                // Binlerce fotoğraflık klasörde yalnızca açık olanın çevresi saklanır.
                val from = (s.index - MAX_PATHS / 2).coerceAtLeast(0)
                val part = s.paths.subList(from.coerceAtMost(s.paths.size), (from + MAX_PATHS).coerceAtMost(s.paths.size))
                o.put("t", "image").put("l", JSONArray(part)).put("n", s.index - from)
            }
            Screen.Settings -> o.put("t", "settings")
            Screen.Trash -> o.put("t", "trash")
            Screen.Recent -> o.put("t", "recent")
            is Screen.Analysis -> o.put("t", "analysis").put("p", s.root)
            is Screen.Category -> o.put("t", "category").put("p", s.category.name)
        }
    }

    private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }

    fun decode(json: String): Nav? = runCatching {
        val o = JSONObject(json)
        val arr = o.getJSONArray("s")
        val screens = (0 until arr.length()).mapNotNull { i ->
            val e = arr.getJSONObject(i)
            val p = e.optString("p")
            when (e.getString("t")) {
                "browser" -> Screen.Browser(p)
                "archive" -> Screen.Archive(p, e.optString("i"))
                "search" -> Screen.Search(p)
                "editor" -> Screen.Editor(p)
                "image" -> strings(e.optJSONArray("l")).takeIf { it.isNotEmpty() }?.let { Screen.Image(it, e.optInt("n").coerceIn(0, it.size - 1)) }
                "settings" -> Screen.Settings
                "trash" -> Screen.Trash
                "recent" -> Screen.Recent
                "analysis" -> Screen.Analysis(p)
                "category" -> Category.entries.firstOrNull { it.name == p }?.let { Screen.Category(it) }
                else -> null
            }
        }
        Nav(
            screens,
            strings(o.optJSONArray("sel")).toSet(),
            o.optJSONArray("clip")?.let { Clipboard(strings(it), o.optBoolean("cut")) },
        )
    }.getOrNull()
}
