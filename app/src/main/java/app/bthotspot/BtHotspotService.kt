package app.bthotspot

import android.app.*
import android.bluetooth.BluetoothDevice
import android.content.*
import android.content.pm.ServiceInfo
import androidx.core.content.IntentCompat
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow

class BtHotspotService : Service() {
    companion object {
        // 服务存活状态实时上报给 UI（前台启动成功 = true）
        val running = MutableStateFlow(false)
        const val ACTION_REFRESH_SHAKE = "app.bthotspot.REFRESH_SHAKE"
        private const val CHANNEL = "bt_nobadge"

        /** 设置/开关变化后同步服务：需要则拉起，多余则停止，运行中则刷新摇一摇检测配置 */
        fun refresh(ctx: Context) {
            val base = Intent(ctx, BtHotspotService::class.java)
            if (running.value) {
                ctx.startService(base.setAction(ACTION_REFRESH_SHAKE))
            } else if (Prefs.enabled(ctx) || Prefs.shakeEnabled(ctx)) {
                ctx.startForegroundService(base.setAction(ACTION_REFRESH_SHAKE))
            } else {
                ctx.stopService(base)
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val startTask = Runnable { HotspotController.set(this, true) }
    private val a2dpTask = Runnable { HotspotController.disconnectMediaAudio(this, Prefs.mac(this)) }
    private var shakeDetector: ShakeDetector? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // getParcelableExtra(key, Class) 是 API 33+ 的方法，用 IntentCompat 兼容 Android 12/12L
            val dev = IntentCompat.getParcelableExtra(i, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
            if (!dev.address.equals(Prefs.mac(c), true)) return
            // 只监听连接事件。断开蓝牙不做任何处理：不再取消调度、不再关闭热点，
            // 迟到/重发的断开广播不可能影响热点开启（彻底清理自动关闭热点功能）
            if (i.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
            // 蓝牙短时切换会连发多次连接事件：先清掉旧调度再重排，防止音频切回任务重复排队
            handler.removeCallbacks(startTask)
            handler.removeCallbacks(a2dpTask)
            val a2dp = Prefs.a2dpDelay(c)
            OpLog.log(c, "蓝牙已连接 " + Prefs.name(c) + (if (Prefs.onDelay(c) > 0) "，${Prefs.onDelay(c)} 秒后开启热点" else "，立即开启热点")
                + (if (a2dp > 0) "；$a2dp 秒后音频切回本机" else ""))
            handler.postDelayed(startTask, Prefs.onDelay(c) * 1000L)
            if (a2dp > 0) handler.postDelayed(a2dpTask, a2dp * 1000L)
        }
    }

    /** 按当前配置启停/重建摇一摇检测（灵敏度变化即时生效） */
    private fun applyShake() {
        shakeDetector?.stop()
        shakeDetector = null
        if (!Prefs.shakeEnabled(this)) return
        shakeDetector = ShakeDetector(this) {
            // 确保切换回主线程，再取消尚未执行的蓝牙开启/音频调度，避免热点被重新打开
            handler.post {
                if (!Prefs.shakeEnabled(this)) return@post
                handler.removeCallbacks(startTask)
                handler.removeCallbacks(a2dpTask)
                if (HotspotController.isHotspotOn(this)) {
                    OpLog.log(this, "摇一摇触发：关闭热点")
                    HotspotController.set(this, false)
                } else {
                    OpLog.log(this, "摇一摇触发：热点已是关闭状态，跳过")
                }
            }
        }.also { it.start() }
    }

    /** 前台通知：标题固定精简（状态栏不冗长），详情放在展开内容里；不显示桌面图标角标 */
    private fun buildNotification(): Notification {
        val features = mutableListOf<String>()
        if (Prefs.enabled(this)) features += "蓝牙监听"
        if (Prefs.shakeEnabled(this)) features += "摇一摇"
        val detail = when {
            features.isEmpty() -> "服务运行中"
            Prefs.enabled(this) && Prefs.name(this).isNotBlank() ->
                features.joinToString(" · ") + "：" + Prefs.name(this)
            else -> features.joinToString(" · ")
        }
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("联想自动化")
            .setContentText(detail)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setBadgeIconType(Notification.BADGE_ICON_NONE)
            .setNumber(0)
            .setOngoing(true).build()
    }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        // 删除旧通道（旧通道开启了角标，会在桌面图标上显示小红点/数字），
        // 新通道关闭角标，前台服务通知仍正常显示但不产生图标角标
        nm.deleteNotificationChannel("bt")
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "监听蓝牙", NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false)
        })
        startForeground(1, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        running.value = true
        OpLog.log(this, "监听服务启动")
        registerReceiver(receiver, IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED))
        applyShake()
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == ACTION_REFRESH_SHAKE) {
            applyShake()
            getSystemService(NotificationManager::class.java).notify(1, buildNotification())
        }
        return START_STICKY
    }

    override fun onBind(i: Intent?): IBinder? = null
    override fun onDestroy() {
        OpLog.log(this, "监听服务停止")
        running.value = false
        shakeDetector?.stop()
        shakeDetector = null
        unregisterReceiver(receiver)
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (Prefs.enabled(c) || Prefs.shakeEnabled(c)) c.startForegroundService(Intent(c, BtHotspotService::class.java))
    }
}
