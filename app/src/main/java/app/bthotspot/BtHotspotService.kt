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
    }

    private val handler = Handler(Looper.getMainLooper())
    // pending 时间戳：0 = 无待执行任务；用于断开后的回连校验判断是否需要补调度
    @Volatile private var pendingStartAt = 0L
    @Volatile private var pendingA2dpAt = 0L
    private val startTask = Runnable {
        pendingStartAt = 0L
        HotspotController.set(this, true)
    }
    private val a2dpTask = Runnable {
        pendingA2dpAt = 0L
        HotspotController.disconnectMediaAudio(this, Prefs.mac(this))
    }
    // 断开后 5 秒校验：设备若已快速回连但调度被迟到断开事件误取消，则恢复调度
    private val reconnectCheck = Runnable {
        val mac = Prefs.mac(this)
        if (mac.isBlank() || !Prefs.enabled(this)) return@Runnable
        if (isDeviceConnected(mac)) {
            if (pendingStartAt == 0L) {
                pendingStartAt = System.currentTimeMillis()
                handler.postDelayed(startTask, Prefs.onDelay(this) * 1000L)
                OpLog.log(this, "检测到设备快速回连，恢复热点开启调度")
            }
            val a2dp = Prefs.a2dpDelay(this)
            if (a2dp > 0 && pendingA2dpAt == 0L) {
                pendingA2dpAt = System.currentTimeMillis()
                handler.postDelayed(a2dpTask, a2dp * 1000L)
            }
        }
    }

    /** 反射查询设备 ACL 连接状态（isConnected 为隐藏 API）；查询失败按未连接处理 */
    private fun isDeviceConnected(mac: String): Boolean = try {
        val dev = (getSystemService(android.content.Context.BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager)
            .adapter.getRemoteDevice(mac)
        org.lsposed.hiddenapibypass.HiddenApiBypass.invoke(
            android.bluetooth.BluetoothDevice::class.java, dev, "isConnected") as? Boolean ?: false
    } catch (_: Throwable) {
        false
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // getParcelableExtra(key, Class) 是 API 33+ 的方法，用 IntentCompat 兼容 Android 12/12L
            val dev = IntentCompat.getParcelableExtra(i, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
            if (!dev.address.equals(Prefs.mac(c), true)) return
            when (i.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    handler.removeCallbacks(startTask); pendingStartAt = 0L
                    handler.removeCallbacks(reconnectCheck)
                    val a2dp = Prefs.a2dpDelay(c)
                    OpLog.log(c, "蓝牙已连接 " + Prefs.name(c) + (if (Prefs.onDelay(c) > 0) "，${Prefs.onDelay(c)} 秒后开启热点" else "，立即开启热点")
                        + (if (a2dp > 0) "；$a2dp 秒后音频切回本机" else ""))
                    pendingStartAt = System.currentTimeMillis()
                    handler.postDelayed(startTask, Prefs.onDelay(c) * 1000L)
                    if (a2dp > 0) {
                        pendingA2dpAt = System.currentTimeMillis()
                        handler.postDelayed(a2dpTask, a2dp * 1000L)
                    }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    // 短时间断开重连时，蓝牙栈可能晚发/重发断开事件：若设备实际仍连接，
                    // 这是迟到的旧事件，不能取消新连接会话的调度（热点不开启的根因）
                    val mac = Prefs.mac(c)
                    if (isDeviceConnected(mac)) {
                        OpLog.log(c, "收到断开事件但设备实际仍连接（疑似迟到事件），保持当前调度")
                        return
                    }
                    handler.removeCallbacks(startTask); pendingStartAt = 0L
                    handler.removeCallbacks(a2dpTask); pendingA2dpAt = 0L
                    handler.removeCallbacks(reconnectCheck)
                    // 5 秒后校验：若设备已回连（CONNECTED 广播丢失/顺序错乱），恢复调度
                    handler.postDelayed(reconnectCheck, 5_000L)
                    // 自动关闭热点功能已屏蔽：断开蓝牙不再关闭热点，仅记录事件
                    OpLog.log(c, "蓝牙已断开 " + Prefs.name(c) + "（自动关闭热点已屏蔽，热点保持开启）")
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("bt", "监听蓝牙", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "bt")
            .setContentTitle("正在监听蓝牙：" + Prefs.name(this))
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true).build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        running.value = true
        OpLog.log(this, "监听服务启动")
        registerReceiver(receiver, IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        })
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY
    override fun onBind(i: Intent?): IBinder? = null
    override fun onDestroy() {
        OpLog.log(this, "监听服务停止")
        running.value = false
        unregisterReceiver(receiver)
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (Prefs.enabled(c)) c.startForegroundService(Intent(c, BtHotspotService::class.java))
    }
}
