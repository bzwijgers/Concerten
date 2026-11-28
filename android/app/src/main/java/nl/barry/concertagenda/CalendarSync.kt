package nl.barry.concertagenda

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/* Je kaartjes in de agenda van je telefoon (en zo in je Google Agenda).
   De lijst komt van de app zelf (AndroidApp.setWatch, veld 'cal': id, d, t, n, w, u). Per kaartje één afspraak;
   verschuift het concert of verdwijnt het kaartje, dan wordt de afspraak aangepast of weggehaald.
   Welke afspraak bij welk kaartje hoort staat in de voorkeuren ('calmap'). Haal je zelf een afspraak weg,
   dan blijft hij weg zolang er aan het concert niets verandert. */
object CalendarSync {
    private const val PREFS = "bandnews"

    fun allowed(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /* de hoofdagenda van je Google-account, anders de eerste agenda waar je in mag schrijven */
    private fun calendarId(ctx: Context): Long? {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cols = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY, CalendarContract.Calendars.ACCOUNT_TYPE)
        var best: Long? = null; var score = -1
        ctx.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, cols,
            "${CalendarContract.Calendars.VISIBLE}=1 AND ${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL}>=${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}", null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val s = (if (c.getInt(1) == 1) 2 else 0) + (if (c.getString(2) == "com.google") 1 else 0)
                if (id == p.getLong("calid", -1)) return id   // eerder gekozen agenda blijft
                if (s > score) { score = s; best = id }
            }
        }
        best?.let { p.edit().putLong("calid", it).apply() }
        return best
    }

    fun sync(ctx: Context) {
        if (!allowed(ctx)) return
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cal = try { JSONObject(p.getString("watch", "{}") ?: "{}").optJSONArray("cal") } catch (e: Exception) { null } ?: return
        val calId = calendarId(ctx) ?: return
        val map = try { JSONObject(p.getString("calmap", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }   // id -> {e: afspraak-id, h: inhoud}
        val cr = ctx.contentResolver
        val tz = TimeZone.getDefault()
        val seen = HashSet<String>()
        for (i in 0 until cal.length()) {
            val o = cal.getJSONObject(i)
            val id = o.optString("id"); val d = o.optString("d"); if (id.isEmpty() || d.length != 10) continue
            seen.add(id)
            val t = o.optString("t").let { if (Regex("^\\d{1,2}:\\d\\d$").matches(it)) it.padStart(5, '0') else "" }
            val hash = listOf(d, t, o.optString("n"), o.optString("w"), o.optString("u")).joinToString("|")
            val v = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calId)
                put(CalendarContract.Events.TITLE, "🎸 " + o.optString("n"))
                put(CalendarContract.Events.EVENT_LOCATION, o.optString("w"))
                put(CalendarContract.Events.DESCRIPTION, "Kaartje (Barry's concerten)" + (if (o.optString("u").isNotEmpty()) "\n" + o.optString("u") else ""))
                if (t.isEmpty()) {   // tijd nog onbekend: hele dag
                    val f = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                    val start = f.parse(d)!!.time
                    put(CalendarContract.Events.ALL_DAY, 1); put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
                    put(CalendarContract.Events.DTSTART, start); put(CalendarContract.Events.DTEND, start + 86_400_000L)
                } else {
                    val f = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = tz }
                    val start = f.parse("$d $t")!!.time
                    put(CalendarContract.Events.ALL_DAY, 0); put(CalendarContract.Events.EVENT_TIMEZONE, tz.id)
                    put(CalendarContract.Events.DTSTART, start); put(CalendarContract.Events.DTEND, start + 3 * 3_600_000L)
                }
            }
            val old = map.optJSONObject(id)
            try {
                if (old != null) {
                    if (old.optString("h") == hash) continue   // niets veranderd (ook als je hem zelf hebt weggehaald)
                    val n = cr.update(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, old.optLong("e")), v, null, null)
                    if (n > 0) { old.put("h", hash); continue }
                }
                val uri = cr.insert(CalendarContract.Events.CONTENT_URI, v) ?: continue
                map.put(id, JSONObject().put("e", ContentUris.parseId(uri)).put("h", hash))
            } catch (e: Exception) { }
        }
        // kaartjes die er niet meer zijn (weggehaald, of het concert is geweest): afspraak weg als het concert nog moet komen
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())
        for (id in map.keys().asSequence().toList()) {
            if (id in seen) continue
            val o = map.optJSONObject(id) ?: continue
            val d = o.optString("h").substringBefore("|")
            if (d >= today) try { cr.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, o.optLong("e")), null, null) } catch (e: Exception) { }
            map.remove(id)
        }
        p.edit().putString("calmap", map.toString()).apply()
    }
}
