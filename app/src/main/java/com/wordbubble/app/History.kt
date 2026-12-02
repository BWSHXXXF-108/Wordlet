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
}
