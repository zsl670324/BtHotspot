package app.bthotspot

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.Shizuku
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object HotspotController {
    private var svc: IHotspotService? = null
    private var appCtx: Context? = null
    // 挂起队列：HotspotOp（热点开关）或 DisconnectOp（音频切回本机）
    private val queue: MutableList<Any> = Collections.synchronizedList(mutableListOf())

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, HotspotUserService::class.java.name))
            // key 变更才能摆脱服务端旧记录（源码：record 存活时 version bump 无效）
            .processNameSuffix("hotspot10").daemon(false).version(14)
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, b: IBinder?) {
            svc = IHotspotService.Stub.asInterface(b)
            drain()
        }
        override fun onServiceDisconnected(n: ComponentName?) { svc = null }
    }

    // 后台工作线程：A2DP proxy 获取与 binder 调用都不允许阻塞主线程
    private val worker by lazy { HandlerThread("ctl-worker").also { it.start() } }
    private val workerHandler by lazy { Handler(worker.looper) }

    // App 侧 A2DP profile binder（真实身份获取，跨进程传给 shell 服务去执行 disconnect）
    @Volatile private var a2dpBinder: IBinder? = null
    private var a2dpThread: HandlerThread? = null
    private var a2dpAdapter: android.bluetooth.BluetoothAdapter? = null

    fun shizukuReady() = Shizuku.pingBinder() && Shizuku.checkSelfPermission() == 0
    fun a11yReady() = HotspotA11yService.instance != null

    fun ready(ctx: Context) = if (Prefs.backend(ctx) == 1) a11yReady() else shizukuReady()

    /** 查询热点是否已开启；状态未知（服务未连接或查询失败）时返回 true，由调用方保守执行关闭 */
    fun isHotspotOn(ctx: Context): Boolean {
        val s = svc
        if (Prefs.backend(ctx) != 0 || s == null || !s.asBinder().pingBinder()) return true
        return try { s.hotspotEnabled() != 0 } catch (_: Throwable) { true }
    }

    fun set(ctx: Context, on: Boolean) {
        appCtx = ctx.applicationContext
        if (Prefs.backend(ctx) == 1) {
            OpLog.log(ctx, "无障碍方案：请求" + (if (on) "开启" else "关闭") + "热点")
            HotspotA11yService.instance?.setHotspot(on); return
        }
        if (!shizukuReady()) { OpLog.log(ctx, "热点指令失败：Shizuku 未就绪"); return }
        if (!submit(HotspotOp(on))) {
            OpLog.log(ctx, "正在连接 Shizuku 服务…")
            Shizuku.bindUserService(args, conn)
        }
    }

    /** 断开目标设备的媒体音频（切回「这部手机」）。仅支持 Shizuku 通道。全程异步，不阻塞调用线程。 */
    fun disconnectMediaAudio(ctx: Context, mac: String, retry: Int = 0) {
        appCtx = ctx.applicationContext
        if (mac.isBlank()) { OpLog.log(ctx, "音频切回本机失败：未选择目标设备"); return }
        if (!shizukuReady()) { OpLog.log(ctx, "音频切回本机失败：Shizuku 未就绪"); return }
        workerHandler.post {
            val op = prepareDisconnectOp(ctx, mac, retry)
            if (op == null) {
                OpLog.log(ctx, "音频切回本机失败：无法获取 A2DP 通道"); return@post
            }
            if (!submit(op)) {
                OpLog.log(ctx, "正在连接 Shizuku 服务…")
                Shizuku.bindUserService(args, conn)
            }
        }
    }

    /** 在 App 进程内以真实身份拿 A2DP profile binder 并构造设备对象；失败时写入带原因的操作记录 */
    private fun prepareDisconnectOp(ctx: Context, mac: String, retry: Int): DisconnectOp? {
        val th = a2dpThread ?: HandlerThread("a2dp-app").also { it.start(); a2dpThread = it }
        if (a2dpBinder?.isBinderAlive != true) {
            val latch = CountDownLatch(1)
            Handler(th.looper).post {
                try {
                    HiddenApiBypass.addHiddenApiExemptions("")
                    val bm = ctx.getSystemService(BluetoothManager::class.java)
                    val adapter = bm?.adapter
                    android.util.Log.w("HotspotCtl", "prepare: adapter=" + (adapter != null) + " enabled=" + (adapter?.isEnabled ?: "n/a"))
                    if (adapter == null || !adapter.isEnabled) {
                        OpLog.log(ctx, "音频切回本机失败：蓝牙适配器不可用")
                        latch.countDown(); return@post
                    }
                    a2dpAdapter = adapter
                    adapter.getProfileProxy(ctx, object : BluetoothProfile.ServiceListener {
                        override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
                            // Android 17 的 BluetoothA2dp 既不是 IInterface 也没有固定的 mService 字段——
                            // 扫描全部字段，找 AIDL Proxy（IInterface）或底层 BinderProxy
                            a2dpBinder = try {
                                (proxy as android.os.IInterface).asBinder()
                            } catch (t: Throwable) {
                                try {
                                    var found: IBinder? = null
                                    var c: Class<*>? = proxy.javaClass
                                    while (c != null && found == null) {
                                        for (f in c.declaredFields) {
                                            if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                                            f.isAccessible = true
                                            val v = try { f.get(proxy) } catch (t: Throwable) { continue } ?: continue
                                            when (v) {
                                                is android.os.IInterface -> { found = v.asBinder(); break }
                                                is IBinder -> if (v.javaClass.name.contains("BinderProxy")) { found = v; break }
                                            }
                                        }
                                        if (found == null) c = c.superclass
                                    }
                                    found
                                } catch (t2: Throwable) {
                                    android.util.Log.w("HotspotCtl", "field scan fail", t2); null
                                }
                            }
                            android.util.Log.w("HotspotCtl", "proxy connected binder=" + (a2dpBinder != null))
                            if (a2dpBinder == null) {
                                // 反射摸不到 binder：走框架内部同款路径，直接向 IBluetoothManager
                                // 注册 profile 服务回调，由系统把 IBluetoothA2dp binder 交给我们
                                dumpFields(proxy)
                                if (!bindProfileViaManager(ctx, latch)) {
                                    android.util.Log.w("HotspotCtl", "manager bind path unavailable")
                                    latch.countDown()
                                }
                            } else {
                                latch.countDown()
                            }
                        }
                        override fun onServiceDisconnected(p: Int) { a2dpBinder = null }
                    }, BluetoothProfile.A2DP)
                } catch (t: Throwable) {
                    android.util.Log.w("HotspotCtl", "prepare error", t)
                    OpLog.log(ctx, "音频切回本机失败：获取代理异常 " + t.javaClass.simpleName)
                    latch.countDown()
                }
            }
            val got = latch.await(10, TimeUnit.SECONDS)
            android.util.Log.w("HotspotCtl", "prepare done got=$got binder=" + (a2dpBinder != null))
            if (!got) { OpLog.log(ctx, "音频切回本机失败：A2DP 代理连接超时"); return null }
        }
        val binder = a2dpBinder ?: run { OpLog.log(ctx, "音频切回本机失败：A2DP binder 获取失败"); return null }
        val adapter = a2dpAdapter ?: run { OpLog.log(ctx, "音频切回本机失败：适配器状态丢失"); return null }
        val device: BluetoothDevice = try {
            adapter.getRemoteDevice(mac)
        } catch (t: Throwable) {
            OpLog.log(ctx, "音频切回本机失败：目标设备地址无效"); return null
        }
        return DisconnectOp(device, binder, retry)
    }

    private class DisconnectOp(val device: BluetoothDevice, val a2dpBinder: IBinder, val retry: Int = 0)

    private class HotspotOp(val on: Boolean)

    /** 诊断：打印代理对象继承链上全部非静态字段（名、类型、值类型） */
    private fun dumpFields(proxy: Any) {
        var c: Class<*>? = proxy.javaClass
        while (c != null && c != Any::class.java) {
            for (f in c.declaredFields) {
                if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                val v = try { f.isAccessible = true; f.get(proxy) } catch (t: Throwable) { "ERR:" + t.javaClass.simpleName }
                val shown = when (v) {
                    null -> "null"
                    is String -> "<str>"
                    else -> v.javaClass.name
                }
                android.util.Log.w("HotspotCtl", "fld " + c.simpleName + "." + f.name + " : " + f.type.name + " = " + shown)
            }
            c = c.superclass
        }
    }

    /**
     * 绕过 BluetoothA2dp 封装：直接向 IBluetoothManager 注册 IBluetoothProfileServiceConnection，
     * 系统会通过 onProfileServiceConnected(profile, binder) 把 IBluetoothA2dp 底层 binder 交给我们
     * （框架 getProfileProxy 内部就是走这条路径）。
     */
    private fun bindProfileViaManager(ctx: Context, latch: CountDownLatch): Boolean = try {
        val svcBinder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "bluetooth_manager") as IBinder
        val mgrCls = Class.forName("android.bluetooth.IBluetoothManager")
        val mgr = Class.forName("android.bluetooth.IBluetoothManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, svcBinder)!!
        val connDesc = "android.bluetooth.IBluetoothProfileServiceConnection"
        val connCls = Class.forName(connDesc)
        val connBinder = object : android.os.Binder() {
            override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
                if (code != android.os.IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
                try {
                    data.enforceInterface(connDesc)
                    val profile = data.readInt()
                    val proxy = data.readStrongBinder()
                    android.util.Log.w("HotspotCtl", "profileServiceConnected profile=$profile binder=" + (proxy != null))
                    if (profile == BluetoothProfile.A2DP && proxy != null) a2dpBinder = proxy
                } catch (t: Throwable) {
                    android.util.Log.w("HotspotCtl", "conn parse fail", t)
                }
                latch.countDown()
                return true
            }
        }.apply { attachInterface(null, connDesc) }
        val conn = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(connCls)) { p, m, a ->
            when (m.name) {
                "asBinder" -> connBinder
                "hashCode" -> connBinder.hashCode()
                "equals" -> p === a?.firstOrNull()
                "toString" -> connDesc
                else -> null
            }
        }
        val attr = try { Context::class.java.getMethod("getAttributionSource").invoke(ctx) } catch (_: Throwable) { null }
        android.util.Log.w("HotspotCtl", "mgr methods=" + mgrCls.methods.joinToString(",") { it.name }.take(500))
        var invoked = false
        for (m in mgrCls.methods) {
            if (!(m.name.contains("bindBluetoothProfileService") || m.name.contains("bindProfileService"))) continue
            try {
                val args2 = ArrayList<Any?>()
                var bad = false
                for (pt in m.parameterTypes) {
                    when {
                        pt == Int::class.javaPrimitiveType -> args2.add(BluetoothProfile.A2DP)
                        pt.name == "android.content.AttributionSource" -> if (attr != null) args2.add(attr) else { bad = true }
                        pt == String::class.java -> args2.add(ctx.packageName)
                        pt.name.contains("IBluetoothProfileServiceConnection") -> args2.add(conn)
                        pt == Boolean::class.javaPrimitiveType -> args2.add(false)
                        pt == IBinder::class.java -> args2.add(null)
                        else -> { bad = true; break }
                    }
                }
                if (bad) { android.util.Log.w("HotspotCtl", "skip mgr method " + m); continue }
                android.util.Log.w("HotspotCtl", "try mgr bind " + m)
                m.invoke(mgr, *args2.toTypedArray())
                invoked = true
                break
            } catch (t: Throwable) {
                android.util.Log.w("HotspotCtl", "mgr bind " + m.name + " fail", t)
            }
        }
        android.util.Log.w("HotspotCtl", "mgr bind invoked=$invoked")
        invoked
    } catch (t: Throwable) {
        android.util.Log.w("HotspotCtl", "bindProfileViaManager error", t)
        false
    }

    /** true = 已直接执行；false = 服务未连接，已入挂起队列 */
    private fun submit(op: Any): Boolean {
        val s = svc
        if (s == null || !s.asBinder().pingBinder()) { queue.add(op); return false }
        exec(op, s)
        return true
    }

    private fun drain() {
        val ops = synchronized(queue) { val c = queue.toList(); queue.clear(); c }
        val s = svc ?: return
        for (op in ops) exec(op, s)
    }

    private fun exec(op: Any, s: IHotspotService) {
        val ctx = appCtx ?: return
        when (op) {
            is HotspotOp -> {
                // 已开启时不再重复下发开启指令，避免系统返回错误 18；已关闭时同样跳过重复关闭
                val state = s.hotspotEnabled()
                if (op.on && state == 1) {
                    OpLog.log(ctx, "热点已处于开启状态，无需重复开启")
                    return
                }
                if (!op.on && state == 0) {
                    OpLog.log(ctx, "热点已处于关闭状态，无需重复关闭")
                    return
                }
                val code = s.setHotspot(op.on)
                val verb = if (op.on) "开启" else "关闭"
                OpLog.log(ctx, when (code) {
                    0 -> "热点$verb 成功（Shizuku）"
                    14 -> "热点$verb 失败：权限校验未通过(14)"
                    18 -> "热点已是开启状态，无需重复开启"
                    -1 -> "热点$verb 失败：调用异常(-1)，详见 logcat"
                    -2 -> "热点$verb 失败：系统无响应(-2)"
                    else -> "热点$verb 失败：系统错误码 $code"
                })
            }
            is DisconnectOp -> {
                val code = s.disconnectA2dp(op.device, op.a2dpBinder)
                if (code == -5 && op.retry < 2) {
                    // 蓝牙切换后 A2DP 协商未就绪时 disconnect 返回 false：10 秒后自动重试
                    OpLog.log(ctx, "音频切回被系统拒绝(-5)，10 秒后重试（第 ${op.retry + 1} 次）")
                    workerHandler.postDelayed({ disconnectMediaAudio(ctx, Prefs.mac(ctx), op.retry + 1) }, 10_000L)
                } else OpLog.log(ctx, when (code) {
                    0 -> "媒体音频已断开，播放位置切回本机（Shizuku）"
                    -1 -> "音频切回本机失败：调用异常(-1)，详见 logcat"
                    -2 -> "音频切回本机失败：系统无响应(-2)"
                    -3 -> "音频切回本机失败：系统接口签名不匹配(-3)"
                    -5 -> "音频切回本机失败：指令被系统拒绝(-5)"
                    else -> "音频切回本机失败：系统错误码 $code"
                })
            }
        }
    }
}
