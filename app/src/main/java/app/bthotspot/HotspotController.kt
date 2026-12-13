package app.bthotspot

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import rikka.shizuku.Shizuku

object HotspotController {
    private var svc: IHotspotService? = null
    private var pending: Boolean? = null

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, HotspotUserService::class.java.name))
            .processNameSuffix("hotspot").daemon(false).version(2)
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, b: IBinder?) {
            svc = IHotspotService.Stub.asInterface(b)
            pending?.let { svc?.setHotspot(it); pending = null }
        }
        override fun onServiceDisconnected(n: ComponentName?) { svc = null }
    }

    fun shizukuReady() = Shizuku.pingBinder() && Shizuku.checkSelfPermission() == 0
    fun a11yReady() = HotspotA11yService.instance != null

    fun ready(ctx: Context) = if (Prefs.backend(ctx) == 1) a11yReady() else shizukuReady()

    fun set(ctx: Context, on: Boolean) {
        if (Prefs.backend(ctx) == 1) {
            OpLog.log(ctx, "无障碍方案：请求" + (if (on) "开启" else "关闭") + "热点")
            HotspotA11yService.instance?.setHotspot(on); return
        }
        if (!shizukuReady()) return
        val s = svc
        if (s != null && s.asBinder().pingBinder()) {
            val code = s.setHotspot(on)
            val verb = if (on) "开启" else "关闭"
            OpLog.log(ctx, when (code) {
                0 -> "热点$verb 成功（Shizuku）"
                14 -> "热点$verb 失败：权限校验未通过(14)"
                -1 -> "热点$verb 失败：调用异常(-1)，详见 logcat"
                -2 -> "热点$verb 失败：系统无响应(-2)"
                else -> "热点$verb 失败：系统错误码 $code"
            })
        } else {
            pending = on
            Shizuku.bindUserService(args, conn)
            OpLog.log(ctx, "正在连接 Shizuku 服务…")
        }
    }
}
