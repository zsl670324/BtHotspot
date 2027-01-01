package app.bthotspot

import android.app.*
import android.bluetooth.BluetoothDevice
import android.content.*
import android.content.pm.ServiceInfo
import androidx.core.content.IntentCompat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.sqrt

class BtHotspotService : Service() {
    companion object {
        // 服务存活状态实时上报给 UI（前台启动成功 = true）
        val running = MutableStateFlow(false)
        private const val CHANNEL_ID = "bt_quiet"   // 新渠道：无通知红点（旧 "bt" 渠道的 badge 设置改不掉）
        private const val SHAKE_COOLDOWN_MS = 3000L // 摇一摇防抖冷却
        private const val SHAKE_PROTECT_MS = 5 * 60 * 1000L // 蓝牙开热点后5分钟内摇一摇不生效
        private const val SHAKE_WINDOW_MS = 1000L   // 两次峰值须在此窗口内
        private const val SHAKE_MIN_GAP_MS = 150L   // 两次峰值最小间隔，滤除单次撞击的振铃
    }

    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var hotspotOnAt = 0L // 蓝牙触发开启热点的时刻（elapsedRealtime）
    private val startTask = Runnable {
        hotspotOnAt = android.os.SystemClock.elapsedRealtime()
        HotspotController.set(this, true)
        OpLog.log(this, "热点已开启，5分钟内摇一摇关闭不生效")
    }
    private val a2dpTask = Runnable { HotspotController.disconnectMediaAudio(this, Prefs.mac(this)) }

    // ── 摇一摇关闭热点 ──
    // 传感器在前台服务里注册、锁屏不注销；优先 wakeup 型加速度计（熄屏/Doze 下仍能唤醒投递），
    // 设备没有 wakeup 型时退回普通型（部分机型熄屏后会批量延迟投递，属系统限制）。
    private var sensorManager: SensorManager? = null
    private var shakeSensor: Sensor? = null
    private val gravity = FloatArray(3)          // 低通估计的重力分量
    private var gravityInit = false
    private var lastPeakAt = 0L                  // 上一次超阈值峰值时刻（elapsedRealtime 基准用事件时间戳换算）
    private var lastTriggerAt = 0L               // 上一次成功触发时刻（冷却用）

    private val shakeListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            if (e.sensor.type != Sensor.TYPE_ACCELEROMETER) return
            if (!Prefs.shakeEnabled(this@BtHotspotService)) return
            val v = e.values
            if (!gravityInit) {
                gravity[0] = v[0]; gravity[1] = v[1]; gravity[2] = v[2]; gravityInit = true
                return
            }
            // 高通：线性加速度 = 原始值 - 低通重力估计
            val alpha = 0.8f
            var mag2 = 0f
            for (i in 0..2) {
                gravity[i] = alpha * gravity[i] + (1 - alpha) * v[i]
                val lin = v[i] - gravity[i]
                mag2 += lin * lin
            }
            val mag = sqrt(mag2)
            if (mag < Prefs.shakeThreshold(this@BtHotspotService)) return
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastTriggerAt < SHAKE_COOLDOWN_MS) return
            if (hotspotOnAt > 0 && now - hotspotOnAt < SHAKE_PROTECT_MS) return
            val gap = now - lastPeakAt
            if (gap in SHAKE_MIN_GAP_MS..SHAKE_WINDOW_MS) {
                // 窗口内第二次峰值 → 判定为摇晃（单次跌落/撞击只有一个峰，不会误触发）
                lastTriggerAt = now
                lastPeakAt = 0L
                onShake()
            } else if (gap > SHAKE_WINDOW_MS) {
                lastPeakAt = now
            }
            // gap < MIN_GAP：同一峰值的连续采样，忽略
        }

        override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
    }

    private fun onShake() {
        OpLog.log(this, "摇一摇触发：关闭热点")
        // 取消尚未执行的延迟开启，避免刚关掉又被调度重新打开
        handler.removeCallbacks(startTask)
        vibrate()
        HotspotController.set(this, false)
    }

    private fun vibrate() {
        try {
            val vib = if (android.os.Build.VERSION.SDK_INT >= 31) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION") getSystemService(VIBRATOR_SERVICE) as? Vibrator
            }
            vib?.vibrate(VibrationEffect.createOneShot(200, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Throwable) {
        }
    }

    private fun registerShake() {
        val sm = getSystemService(SensorManager::class.java) ?: return
        sensorManager = sm
        // 优先 wakeup 型：锁屏/Doze 下仍可投递；没有则普通型
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, true)
            ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sensor == null) {
            OpLog.log(this, "摇一摇不可用：设备无加速度传感器")
            return
        }
        shakeSensor = sensor
        // maxReportLatency=0：不批量延迟投递，锁屏摇动立即响应
        sm.registerListener(shakeListener, sensor, SensorManager.SENSOR_DELAY_UI, 0)
        OpLog.log(this, "摇一摇关闭热点已就绪（" + (if (sensor.isWakeUpSensor) "wakeup 传感器，锁屏可用" else "普通传感器") + "）")
    }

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
        // 去除前台运行红点：渠道关闭 badge（桌面图标通知圆点）、重要性 LOW 不弹横幅；
        // 旧渠道 "bt" 一并删除，避免系统仍按旧渠道显示圆点
        nm.deleteNotificationChannel("bt")
        val channel = NotificationChannel(CHANNEL_ID, "监听蓝牙", NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
        val n = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("正在监听蓝牙：" + Prefs.name(this))
            .setContentText("摇一摇可关闭热点")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setShowWhen(false)
            .setBadgeIconType(Notification.BADGE_ICON_NONE)
            .setNumber(0)
            .setOngoing(true).build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        running.value = true
        OpLog.log(this, "监听服务启动")
        registerReceiver(receiver, IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED))
        registerShake()
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY
    override fun onBind(i: Intent?): IBinder? = null
    override fun onDestroy() {
        OpLog.log(this, "监听服务停止")
        running.value = false
        try { sensorManager?.unregisterListener(shakeListener) } catch (_: Throwable) {}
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
