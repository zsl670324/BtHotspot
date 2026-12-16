package app.bthotspot

import android.content.Context

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)
    fun mac(c: Context) = sp(c).getString("mac", "") ?: ""
    fun name(c: Context) = sp(c).getString("name", "") ?: ""
    fun onDelay(c: Context) = sp(c).getInt("onDelay", 0)     // 秒
    fun offDelay(c: Context) = sp(c).getInt("offDelay", 0)   // 秒
    fun enabled(c: Context) = sp(c).getBoolean("enabled", false)
    fun save(c: Context, mac: String, name: String, on: Int, off: Int) =
        sp(c).edit().putString("mac", mac).putString("name", name)
            .putInt("onDelay", on).putInt("offDelay", off).apply()
    fun setDevice(c: Context, mac: String, name: String) =
        sp(c).edit().putString("mac", mac).putString("name", name).apply()
    fun setOnDelay(c: Context, v: Int) = sp(c).edit().putInt("onDelay", v).apply()
    fun setOffDelay(c: Context, v: Int) = sp(c).edit().putInt("offDelay", v).apply()
    fun backend(c: Context) = sp(c).getInt("backend", 0)            // 0 = Shizuku, 1 = 无障碍
    fun setBackend(c: Context, v: Int) = sp(c).edit().putInt("backend", v).apply()
    fun keywords(c: Context) = sp(c).getString("kw", "热点,hotspot,tethering") ?: ""
    fun setKeywords(c: Context, v: String) = sp(c).edit().putString("kw", v).apply()
    fun setEnabled(c: Context, v: Boolean) = sp(c).edit().putBoolean("enabled", v).apply()
    fun a2dpDelay(c: Context) = sp(c).getInt("a2dpDelay", 0)          // 秒，0 = 关闭
    fun setA2dpDelay(c: Context, v: Int) = sp(c).edit().putInt("a2dpDelay", v).apply()
}
