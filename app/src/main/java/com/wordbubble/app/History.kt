package com.wordbubble.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Entry(val word: String, val count: Int, val last: Long)

object History {
    private const val PREFS = "history"
    private const val KEY = "entries"

    fun load(ctx: Context): MutableList<Entry> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        val out = mutableListOf<Entry>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Entry(o.getString("w"), o.optInt("c", 1), o.optLong("t", 0L)))
            }
        } catch (e: Exception) {
            // ignore broken data
        }
        return out
    }

    private fun save(ctx: Context, list: List<Entry>) {
        val arr = JSONArray()
        for (e in list) {
            val o = JSONObject()
            o.put("w", e.word)
            o.put("c", e.count)
            o.put("t", e.last)
            arr.put(o)
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    fun add(ctx: Context, wordRaw: String) {
        val word = wordRaw.trim().lowercase()
        if (word.isEmpty()) return
        val list = load(ctx)
        val existing = list.firstOrNull { it.word == word }
        list.removeAll { it.word == word }
        list.add(0, Entry(word, (existing?.count ?: 0) + 1, System.currentTimeMillis()))
        save(ctx, list)
    }

    fun remove(ctx: Context, word: String) {
        val list = load(ctx)
        list.removeAll { it.word == word }
        save(ctx, list)
    }

    fun clear(ctx: Context) {
        save(ctx, emptyList())
    }

    data class ImportResult(val added: Int, val updated: Int, val unchanged: Int, val invalid: Int)

    private const val MAX_WORDS = 20000

    private fun norm(w: String): String = w.trim().lowercase().replace(Regex("\\s+"), " ")

    // File backup (JSON): every word with its count and last-used time.
    fun exportJson(ctx: Context): String {
        val root = JSONObject()
        root.put("app", "Wordlet")
        root.put("format", 1)
        root.put("exported", System.currentTimeMillis())
        val arr = JSONArray()
        for (e in load(ctx)) {
            val o = JSONObject()
            o.put("w", e.word)
            o.put("c", e.count)
            o.put("t", e.last)
            arr.put(o)
        }
        root.put("count", arr.length())
        root.put("words", arr)
        return root.toString(2)
    }

    // Merges a backup into the history: never creates duplicates, never lowers a count, keeps the
    // newest time. Returns null when the text is not a Wordlet backup.
    fun importAny(ctx: Context, text: String): ImportResult? {
        val body = text.trim().removePrefix("\uFEFF")
        if (body.isEmpty() || body.indexOf('\u0000') >= 0) return null
        val now = System.currentTimeMillis()
        val incoming = mutableListOf<Entry>()
        var invalid = 0
        try {
            if (body.startsWith("{")) {
                val arr = JSONObject(body).optJSONArray("words") ?: return null
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i)
                    val w = if (o == null) "" else norm(o.optString("w", ""))
                    if (o == null || w.isEmpty() || w.length > 120) {
                        invalid++
                        continue
                    }
                    val c = o.optInt("c", 1).coerceIn(1, 1000000)
                    val rawT = o.optLong("t", 0L)
                    val t = if (rawT in 1..(now + 86400000L)) rawT else now - i * 60000L
                    incoming.add(Entry(w, c, t))
                }
            } else if (body.startsWith("WORDLET-HISTORY")) {
                var idx = 0
                for (raw in body.lines()) {
                    val line = raw.trim()
                    if (line.isEmpty() || line.startsWith("WORDLET-HISTORY")) continue
                    val parts = line.split("|")
                    val w = norm(parts[0])
                    if (w.isEmpty() || w.length > 120) {
                        invalid++
                        continue
                    }
                    val c = (parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 1).coerceIn(1, 1000000)
                    val t = parts.getOrNull(2)?.trim()?.toLongOrNull() ?: (now - idx * 60000L)
                    idx++
                    incoming.add(Entry(w, c, t))
                }
            } else {
                return null
            }
        } catch (e: Exception) {
            return null
        }
        if (incoming.isEmpty()) return null

        val list = load(ctx)
        val index = HashMap<String, Int>()
        for (i in list.indices) index[norm(list[i].word)] = i
        var added = 0
        var updated = 0
        var unchanged = 0
        for (inc in incoming) {
            val pos = index[inc.word]
            if (pos == null) {
                if (list.size >= MAX_WORDS) {
                    invalid++
                    continue
                }
                list.add(Entry(inc.word, inc.count, inc.last))
                index[inc.word] = list.size - 1
                added++
            } else {
                val cur = list[pos]
                val c = maxOf(cur.count, inc.count)
                val t = maxOf(cur.last, inc.last)
                if (c != cur.count || t != cur.last) {
                    list[pos] = Entry(cur.word, c, t)
                    updated++
                } else {
                    unchanged++
                }
            }
        }
        list.sortByDescending { it.last }
        save(ctx, list)
        return ImportResult(added, updated, unchanged, invalid)
    }
}
