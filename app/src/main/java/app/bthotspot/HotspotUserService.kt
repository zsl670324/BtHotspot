package app.bthotspot

import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.SystemServiceHelper
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 通过 Shizuku 运行在 shell(uid 2000) 进程中。
 *
 * 实现（参考 Tetherbug 项目）：不经过 TetheringManager 客户端封装——它会从 Context
 * 捕获调用方包名，本进程的 system context 是 "android"/uid 1000，与服务端
 * 「调用包名 ↔ binder uid」校验不符，返回错误码 14(NO_CHANGE_TETHERING_PERMISSION)。
 * 这里直接调 ITetheringConnector，在 binder 参数里显式传 "com.android.shell"
 * （uid 2000，与调用方一致，且 shell 持有 TETHER_PRIVILEGED），即可通过校验。
 */
class HotspotUserService : IHotspotService.Stub() {

    override fun destroy() = System.exit(0)

    /** 返回 tethering 结果码：0 成功；>0 系统错误码；-1 调用异常；-2 结果未在超时内返回。 */
    override fun setHotspot(on: Boolean): Int = try {
        HiddenApiBypass.addHiddenApiExemptions("")
        val pkg = "com.android.shell"
        val connector = svc("tethering", CONNECTOR)
        var code = Int.MIN_VALUE
        val latch = CountDownLatch(1)
        val listener = resultListener { r -> code = r; latch.countDown() }
        val connectorCls = Class.forName(CONNECTOR)
        if (on) {
            val req = Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder")
                .getConstructor(Int::class.javaPrimitiveType).newInstance(0)   // TETHERING_WIFI
                .let { it.javaClass.getMethod("build").invoke(it)!! }
            val parcel = req.javaClass.getMethod("getParcel").invoke(req)!!
            connectorCls.getMethod("startTethering", parcel.javaClass, String::class.java, String::class.java, Class.forName(LISTENER))
                .invoke(connector, parcel, pkg, null, listener)
        } else {
            connectorCls.getMethod("stopTethering", Int::class.javaPrimitiveType, String::class.java, String::class.java, Class.forName(LISTENER))
                .invoke(connector, 0, pkg, null, listener)
        }
        val got = latch.await(6, TimeUnit.SECONDS)
        Log.i("HotspotUS", "setHotspot($on) uid=${android.os.Process.myUid()} result=$code received=$got")
        if (got) code else -2
    } catch (t: Throwable) {
        Log.e("HotspotUS", "setHotspot($on) failed", t)
        -1
    }

    private fun svc(name: String, iface: String): Any {
        val binder = requireNotNull(SystemServiceHelper.getSystemService(name)) { "$name unavailable" }
        return Class.forName("$iface\$Stub")
            .getMethod("asInterface", IBinder::class.java)
            .invoke(null, binder)!!
    }

    /** IIntResultListener 是 one-way AIDL，手动在 Binder.onTransact 里解析结果 parcel。 */
    private fun resultListener(onResult: (Int) -> Unit): Any {
        val binder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
                data.enforceInterface(LISTENER)
                val result = data.readInt()
                Log.i("HotspotUS", "tethering callback result=$result")
                onResult(result)
                return true
            }
        }.apply { attachInterface(null, LISTENER) }
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Class.forName(LISTENER))) { p, m, a ->
            when (m.name) {
                "asBinder" -> binder
                "hashCode" -> binder.hashCode()
                "equals" -> p === a?.firstOrNull()
                "toString" -> LISTENER
                else -> null
            }
        }
    }

    companion object {
        private const val CONNECTOR = "android.net.ITetheringConnector"
        private const val LISTENER = "android.net.IIntResultListener"
    }
}
