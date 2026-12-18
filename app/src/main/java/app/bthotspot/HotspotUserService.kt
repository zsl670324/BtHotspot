package app.bthotspot

import android.bluetooth.BluetoothDevice
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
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

    /**
     * 查询当前热点连接的客户端数。以 shell 自洽上下文构造 TetheringManager，
     * 读取 getTetheredClients()。查询失败返回 -1（调用方保守处理，不阻断关闭）。
     */
    override fun tetheredClientCount(): Int {
        return try {
            HiddenApiBypass.addHiddenApiExemptions("")
            val attr = Class.forName("android.content.AttributionSource")
                .getConstructor(Int::class.javaPrimitiveType, String::class.java, String::class.java)
                .newInstance(2000, "com.android.shell", null)
            val ctx = FakeContext.create(attr as android.content.AttributionSource)
            val tmCls = Class.forName("android.net.TetheringManager")
            val conn = SystemServiceHelper.getSystemService("connectivity")
            val tm = tmCls.constructors.firstOrNull { cs ->
                val ps = cs.parameterTypes
                ps.size == 2 && ps[0] == android.content.Context::class.java && ps[1] == IBinder::class.java
            }?.newInstance(ctx, conn)
                ?: return -1.also { dbg("TetheringManager ctor not found") }
            val m = tmCls.methods.firstOrNull { it.name == "getTetheredClients" }
                ?: return -1.also { dbg("getTetheredClients not found") }
            val args = ArrayList<Any?>()
            for (pt in m.parameterTypes) when {
                pt == String::class.java -> args.add("com.android.shell")
                pt.name == "android.content.AttributionSource" -> args.add(attr)
                else -> { dbg("unsupported getTetheredClients sig: " + m); return -1 }
            }
            val list = m.invoke(tm, *args.toTypedArray()) as List<*>
            dbg("tetheredClients=" + list.size)
            list.size
        } catch (t: Throwable) {
            dbg("tetheredClients error: " + Log.getStackTraceString(t))
            -1
        }
    }

    /**
     * 查询热点是否已开启（getTetheredIfaces 非空即已开启）。
     * 用于 App 侧避免对已开启的热点重复下发开启指令（否则系统返回错误 18）。
     */
    override fun hotspotEnabled(): Int {
        return try {
            HiddenApiBypass.addHiddenApiExemptions("")
            val attr = Class.forName("android.content.AttributionSource")
                .getConstructor(Int::class.javaPrimitiveType, String::class.java, String::class.java)
                .newInstance(2000, "com.android.shell", null)
            val tm = tetheringManager(attr as android.content.AttributionSource) ?: return -1
            val m = tm.javaClass.methods.firstOrNull { it.name == "getTetheredIfaces" }
                ?: return -1.also { dbg("getTetheredIfaces not found") }
            val args = ArrayList<Any?>()
            for (pt in m.parameterTypes) when {
                pt == String::class.java -> args.add("com.android.shell")
                pt.name == "android.content.AttributionSource" -> args.add(attr)
                else -> return -1.also { dbg("unsupported getTetheredIfaces sig: " + m) }
            }
            val list = m.invoke(tm, *args.toTypedArray()) as? List<*> ?: return -1
            dbg("tetheredIfaces=" + list.size)
            if (list.isNotEmpty()) 1 else 0
        } catch (t: Throwable) {
            dbg("hotspotEnabled error: " + Log.getStackTraceString(t))
            -1
        }
    }

    private fun tetheringManager(attr: android.content.AttributionSource): Any? {
        val ctx = FakeContext.create(attr)
        val tmCls = Class.forName("android.net.TetheringManager")
        val conn = SystemServiceHelper.getSystemService("connectivity")
        return tmCls.constructors.firstOrNull { cs ->
            val ps = cs.parameterTypes
            ps.size == 2 && ps[0] == android.content.Context::class.java && ps[1] == IBinder::class.java
        }?.newInstance(ctx, conn) ?: run { dbg("TetheringManager ctor not found"); null }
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

        init {
            // 类加载标记：文件出现 = 服务端加载的是新代码
            try {
                java.io.File("/data/local/tmp/bthotspot-classload.log").appendText(
                    "HotspotUserService loaded at " + java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date()) + "\n")
            } catch (_: Throwable) {}
        }
    }

    private fun dbg(msg: String) {
        Log.w("HotspotUS", msg)
        try {
            java.io.File("/data/local/tmp/bthotspot-debug.log").appendText(
                java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())
                    + " " + msg + "\n")
        } catch (_: Throwable) {}
    }

    /**
     * 在 App 进程传来的 A2DP profile binder 上执行 disconnect。
     * 本进程 uid 2000（shell），持有 BLUETOOTH_PRIVILEGED，调用身份自洽，
     * 无需任何 AttributionSource——binder 事务的调用方身份由内核按发起进程标记。
     */
    override fun disconnectA2dp(device: BluetoothDevice, a2dpBinder: IBinder): Int {
        if (device == null || a2dpBinder == null) return -1
        dbg("disconnectA2dp enter dev=" + device.address)
        var r = -1
        val th = HandlerThread("bt-a2dp").apply { start() }
        Handler(th.looper).post {
            try { r = doDisconnectA2dp(device, a2dpBinder) }
            catch (t: Throwable) { dbg("disconnectA2dp error: " + Log.getStackTraceString(t)); r = -1 }
            finally { dbg("worker finished r=$r"); th.quitSafely() }
        }
        try { th.join(10_000) } catch (_: InterruptedException) {}
        if (th.isAlive) { th.quitSafely(); dbg("disconnectA2dp timeout"); return -2 }
        dbg("disconnectA2dp exit r=$r")
        return r
    }

    private fun doDisconnectA2dp(device: BluetoothDevice, a2dpBinder: IBinder): Int = try {
        HiddenApiBypass.addHiddenApiExemptions("")
        val stub = Class.forName("android.bluetooth.IBluetoothA2dp\$Stub")
        val svc = stub.getMethod("asInterface", IBinder::class.java).invoke(null, a2dpBinder)
        dbg("A2dp proxy asInterface ok " + svc.javaClass.name)
        dbg("iface methods: " + svc.javaClass.methods.joinToString(",") { it.name }.take(900))
        // Android 17 的接口带 AttributionSource 参数：依次尝试 shell 自洽构造 与 null
        val asCls = Class.forName("android.content.AttributionSource")
        val shellAttr = try {
            asCls.getConstructor(Int::class.javaPrimitiveType, String::class.java, String::class.java)
                .newInstance(2000, "com.android.shell", null)
        } catch (t: Throwable) { null }
        val attrCandidates = listOf(shellAttr, null)
        var r: Any? = null
        var invoked = false
        for (m in svc.javaClass.methods) {
            if (!m.name.equals("disconnect", true) && !m.name.equals("disconnectSink", true)) continue
            for (attr in attrCandidates) {
                try {
                    val args = ArrayList<Any?>()
                    var bad = false
                    for (pt in m.parameterTypes) {
                        when {
                            pt == BluetoothDevice::class.java -> args.add(device)
                            pt.name == "android.content.AttributionSource" -> args.add(attr)
                            pt == String::class.java -> args.add("com.android.shell")
                            pt == Int::class.javaPrimitiveType -> args.add(0)
                            pt == Boolean::class.javaPrimitiveType -> args.add(false)
                            else -> { bad = true; break }
                        }
                    }
                    if (bad) { dbg("skip " + m); break }
                    dbg("try " + m + " attr=" + (if (attr == null) "null" else "shell"))
                    r = m.invoke(svc, *args.toTypedArray())
                    invoked = true
                    break
                } catch (t: Throwable) {
                    val cause = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
                    dbg("invoke " + m.name + " attr=" + (if (attr == null) "null" else "shell") + " fail: " + Log.getStackTraceString(cause))
                }
            }
            if (invoked) break
        }
        if (!invoked) {
            // 备选：setConnectionPolicy(device, STATE_DISCONNECTED) 同样是 privileged 接口
            for (m in svc.javaClass.methods) {
                if (!m.name.contains("setConnectionPolicy")) continue
                for (attr in attrCandidates) {
                    try {
                        val args = ArrayList<Any?>()
                        var bad = false
                        for (pt in m.parameterTypes) {
                            when {
                                pt == BluetoothDevice::class.java -> args.add(device)
                                pt == Int::class.javaPrimitiveType -> args.add(0)  // BluetoothProfile.STATE_DISCONNECTED
                                pt.name == "android.content.AttributionSource" -> args.add(attr)
                                pt == String::class.java -> args.add("com.android.shell")
                                pt == Boolean::class.javaPrimitiveType -> args.add(false)
                                else -> { bad = true; break }
                            }
                        }
                        if (bad) { dbg("skip " + m); break }
                        dbg("try " + m + " attr=" + (if (attr == null) "null" else "shell"))
                        r = m.invoke(svc, *args.toTypedArray())
                        invoked = true
                        break
                    } catch (t: Throwable) {
                        val cause = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
                        dbg("invoke " + m.name + " attr=" + (if (attr == null) "null" else "shell") + " fail: " + Log.getStackTraceString(cause))
                    }
                }
                if (invoked) break
            }
        }
        dbg("disconnect -> $r")
        if (!invoked) -3 else if (r !is Boolean || r) 0 else -5
    } catch (t: Throwable) {
        dbg("doDisconnect error: " + Log.getStackTraceString(t))
        -1
    }
}
