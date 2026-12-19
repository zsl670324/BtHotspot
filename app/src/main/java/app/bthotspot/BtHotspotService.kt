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
    private val a2dpTask = Runnable { HotspotController.disconnectMediaAudio(this, Prefs.mac(this)) }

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
        registerReceiver(receiver, IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED))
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
