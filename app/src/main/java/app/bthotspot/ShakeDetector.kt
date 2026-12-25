package app.bthotspot

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import kotlin.math.sqrt

/**
 * 摇一摇检测。
 *
 * 锁屏/息屏下普通加速度计会停止上报事件，因此优先选用硬件 wake-up 加速度计
 * （isWakeUpSensor = true，true wake-up 传感器在息屏时仍会唤醒系统并持续投递事件）。
 * 若设备没有 wake-up 加速度计，则以 TYPE_SIGNIFICANT_MOTION（wake-up、一次性触发）
 * 在息屏发生明显移动时唤醒进程，短暂开启普通加速度计采样窗口完成摇一摇判定。
 */
class ShakeDetector(
    ctx: Context,
    private val onShake: () -> Unit
) {
    data class Level(val label: String, val threshold: Float, val shakes: Int, val windowMs: Long)

    companion object {
        /** 1–5 档灵敏度：threshold 为去除重力后的瞬时加速度阈值（m/s²），越低越灵敏 */
        private val LEVELS = listOf(
            Level("迟钝", 20f, 4, 900L),
            Level("较低", 16f, 3, 850L),
            Level("标准", 13f, 3, 800L),
            Level("灵敏", 10f, 2, 650L),
            Level("极灵敏", 7.5f, 2, 600L)
        )
        /** 触发后冷却，防止一次连续摇晃被判成多次 */
        private const val COOLDOWN_MS = 3_000L
        /** 无 wake-up 加速度计时，显著运动唤醒后的采样窗口 */
        private const val FALLBACK_WINDOW_MS = 6_000L

        fun level(index: Int): Level = LEVELS[(index - 1).coerceIn(0, LEVELS.lastIndex)]
    }

    private val sm: SensorManager? = ctx.getSystemService(SensorManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val cfg = level(Prefs.shakeSensitivity(ctx))

    private var started = false
    private var wakeUpMode = false
    private var normalRegistered = false
    private var significantRegistered = false

    // 低通滤波估计重力方向，再做差得到线性加速度，消除握持朝向差异
    private var gx = 0f
    private var gy = 0f
    private var gz = 0f
    private var hasGravity = false

    private var impulses = 0
    private var firstImpulseAt = 0L
    private var lastImpulseAt = 0L
    private var inImpulse = false
    private var lastTriggerAt = 0L

    private val accelListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val now = System.currentTimeMillis()
            if (now - lastTriggerAt < COOLDOWN_MS) return
            val v = e.values
            if (v.size < 3) return
            if (!hasGravity) {
                gx = v[0]; gy = v[1]; gz = v[2]
                hasGravity = true
                return
            }
            val alpha = 0.82f
            gx = alpha * gx + (1 - alpha) * v[0]
            gy = alpha * gy + (1 - alpha) * v[1]
            gz = alpha * gz + (1 - alpha) * v[2]
            val lx = v[0] - gx
            val ly = v[1] - gy
            val lz = v[2] - gz
            val force = sqrt(lx * lx + ly * ly + lz * lz)

            if (force >= cfg.threshold) {
                // 同一次冲击（波峰持续多帧）只计一次，回落到阈值以下才允许再次计数
                if (!inImpulse) {
                    inImpulse = true
                    if (now - lastImpulseAt > cfg.windowMs) {
                        impulses = 0
                        firstImpulseAt = now
                    }
                    impulses++
                    lastImpulseAt = now
                    if (impulses >= cfg.shakes && now - firstImpulseAt <= cfg.windowMs) {
                        lastTriggerAt = now
                        impulses = 0
                        inImpulse = false
                        if (!wakeUpMode) stopNormalAccel()   // 结束临时采样，等下一次显著运动
                        onShake()
                        return
                    }
                }
            } else {
                inImpulse = false
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    /** 息屏时的唤醒源：显著运动传感器为一次性 wake-up 事件，触发后重新布防 */
    private val significantListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            significantRegistered = false
            try { sm?.unregisterListener(this) } catch (_: Throwable) {}
            if (!started) return
            startNormalAccel()
            handler.removeCallbacks(stopNormalTask)
            handler.postDelayed(stopNormalTask, FALLBACK_WINDOW_MS)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val stopNormalTask = Runnable {
        stopNormalAccel()
        registerSignificant()
    }

    fun start() {
        val manager = sm ?: return
        if (started) return
        started = true
        hasGravity = false
        impulses = 0
        inImpulse = false
        firstImpulseAt = 0L
        lastImpulseAt = 0L

        val wakeAccel = manager.getSensorList(Sensor.TYPE_ALL).firstOrNull {
            (it.type == Sensor.TYPE_ACCELEROMETER || it.type == Sensor.TYPE_ACCELEROMETER_UNCALIBRATED) &&
                it.isWakeUpSensor
        }
        wakeUpMode = wakeAccel != null
        if (wakeAccel != null) {
            // maxReportLatencyUs = 0：事件立即唤醒系统并投递，保证锁屏下实时生效
            manager.registerListener(accelListener, wakeAccel, SensorManager.SENSOR_DELAY_GAME, 0)
        } else {
            startNormalAccel()
            registerSignificant()
        }
    }

    fun stop() {
        started = false
        handler.removeCallbacks(stopNormalTask)
        try { sm?.unregisterListener(accelListener) } catch (_: Throwable) {}
        try { sm?.unregisterListener(significantListener) } catch (_: Throwable) {}
        normalRegistered = false
        significantRegistered = false
    }

    private fun startNormalAccel() {
        val manager = sm ?: return
        val accel = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER_UNCALIBRATED) ?: return
        if (normalRegistered) return
        normalRegistered = true
        hasGravity = false
        manager.registerListener(accelListener, accel, SensorManager.SENSOR_DELAY_GAME)
    }

    private fun stopNormalAccel() {
        if (!normalRegistered) return
        normalRegistered = false
        try { sm?.unregisterListener(accelListener) } catch (_: Throwable) {}
    }

    private fun registerSignificant() {
        val manager = sm ?: return
        val sig = manager.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION) ?: return
        if (significantRegistered || !started) return
        significantRegistered = true
        manager.registerListener(significantListener, sig, SensorManager.SENSOR_DELAY_NORMAL, 0)
    }
}
