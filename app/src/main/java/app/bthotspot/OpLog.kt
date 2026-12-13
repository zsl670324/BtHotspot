package app.bthotspot

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 操作记录：持久化到 SharedPreferences，最新在前，上限 100 条。 */
object OpLog {
    private const val MAX = 100
    data class Entry(val time: String, val text: String)

    fun log(c: Context, text: String) {
        val sp = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val old = try { JSONArray(sp.getString("oplog", "[]")) } catch (t: Throwable) { JSONArray() }
        val entry = JSONObject()
            .put("t", SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date()))
            .put("m", text)
        val arr = JSONArray().put(entry)
        for (i in 0 until minOf(old.length(), MAX - 1)) arr.put(old.get(i))
        sp.edit().putString("oplog", arr.toString()).apply()
    }

    fun read(c: Context): List<Entry> {
        val arr = try { JSONArray(c.getSharedPreferences("cfg", Context.MODE_PRIVATE).getString("oplog", "[]")) } catch (t: Throwable) { JSONArray() }
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { Entry(it.optString("t"), it.optString("m")) }
        }
    }

    fun clear(c: Context) = c.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().remove("oplog").apply()
}
