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
    private val startTask = Runnable { HotspotController.set(this, true) }
    private val stopTask = Runnable { HotspotController.set(this, false) }
    private val a2dpTask = Runnable { HotspotController.disconnectMediaAudio(this, Prefs.mac(this)) }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // getParcelableExtra(key, Class) 是 API 33+ 的方法，用 IntentCompat 兼容 Android 12/12L
            val dev = IntentCompat.getParcelableExtra(i, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
            if (!dev.address.equals(Prefs.mac(c), true)) return
            // 新事件到来时取消相反方向的待执行任务（防抖）
            when (i.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    handler.removeCallbacks(stopTask)
                    handler.removeCallbacks(startTask)
                    val a2dp = Prefs.a2dpDelay(c)
                    OpLog.log(c, "蓝牙已连接 " + Prefs.name(c) + (if (Prefs.onDelay(c) > 0) "，${Prefs.onDelay(c)} 秒后开启热点" else "，立即开启热点")
                        + (if (a2dp > 0) "；$a2dp 秒后音频切回本机" else ""))
                    handler.postDelayed(startTask, Prefs.onDelay(c) * 1000L)
                    if (a2dp > 0) handler.postDelayed(a2dpTask, a2dp * 1000L)
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    handler.removeCallbacks(startTask)
                    handler.removeCallbacks(stopTask)
                    handler.removeCallbacks(a2dpTask)
                    OpLog.log(c, "蓝牙已断开 " + Prefs.name(c) + (if (Prefs.offDelay(c) > 0) "，${Prefs.offDelay(c)} 秒后关闭热点" else "，立即关闭热点"))
                    handler.postDelayed(stopTask, Prefs.offDelay(c) * 1000L)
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
