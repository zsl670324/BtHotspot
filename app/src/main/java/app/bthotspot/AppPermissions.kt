package app.bthotspot

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat

/** 前台服务与后台保活所需的权限状态检查及系统设置入口 */
object AppPermissions {
    val RUNTIME = arrayOf(
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.POST_NOTIFICATIONS
    )

    fun bluetooth(c: Context) = ContextCompat.checkSelfPermission(
        c, Manifest.permission.BLUETOOTH_CONNECT
    ) == PackageManager.PERMISSION_GRANTED

    fun notification(c: Context) =
        Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
            c, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED

    /** 蓝牙 + 通知权限缺一不可：前者是 connectedDevice 前台服务类型的while-in-use权限，后者用于常驻通知 */
    fun serviceReady(c: Context) = bluetooth(c) && notification(c)

    /** 电池优化白名单：未加入时联想/Moto 等 ROM 可能在清后台时杀掉前台服务 */
    fun batteryExempt(c: Context): Boolean = try {
        c.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(c.packageName)
    } catch (_: Throwable) {
        true
    }

    /** 弹系统对话框请求忽略电池优化；不支持或失败时回退到应用详情页 */
    fun requestBatteryExempt(c: Context) {
        try {
            c.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(Uri.parse("package:" + c.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {
            openAppSettings(c)
        }
    }

    fun openAppSettings(c: Context) {
        c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:" + c.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** 电池/后台限制系统设置页（部分 ROM 可在此关闭后台清理） */
    fun openBatterySettings(c: Context) {
        try {
            c.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {
            openAppSettings(c)
        }
    }
}
