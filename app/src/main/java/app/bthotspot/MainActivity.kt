package app.bthotspot

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.styropyr0.prismal.PrismalGlassSurface
import com.styropyr0.prismal.components.*
import com.styropyr0.prismal.shapes.PrismalRoundedRectangle
import com.styropyr0.prismal.PrismalBackdrop
import com.styropyr0.prismal.sources.prismalGlassLayer
import com.styropyr0.prismal.sources.rememberPrismalGlassLayer
import rikka.shizuku.Shizuku
import kotlin.math.roundToInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        enableEdgeToEdge()   // Android 15+ 强制边到边，这里显式开启
        super.onCreate(b)
        setContent { AppTheme { Root() } }
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val dark = isSystemInDarkTheme()
    // Material You 动态取色（minSdk 31）
    MaterialTheme(
        colorScheme = if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx),
        content = content
    )
}

@SuppressLint("MissingPermission")
private fun bonded(c: Context): List<Pair<String, String>> =
    c.getSystemService(BluetoothManager::class.java).adapter?.bondedDevices
        ?.map { (it.name ?: "未知设备") to it.address } ?: emptyList()

@Composable
fun Root() {
    val backdrop = rememberPrismalGlassLayer()
    var tab by remember { mutableIntStateOf(0) }

    Box(Modifier.fillMaxSize()) {
        GlassBackground(Modifier.fillMaxSize().prismalGlassLayer(backdrop))

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .statusBarsPadding().padding(horizontal = 20.dp)
                .padding(top = 24.dp, bottom = 140.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            when (tab) {
                0 -> HomePage(backdrop)
                1 -> DevicePage(backdrop)
                2 -> DelayPage(backdrop)
                else -> LogPage(backdrop)
            }
        }

        PrismalGlassBottomTabs(
            selectedTabIndex = { tab },
            onTabSelected = { tab = it },
            backdrop = backdrop,
            tabsCount = 4,
            modifier = Modifier.align(Alignment.BottomCenter)
                .navigationBarsPadding().padding(horizontal = 28.dp, vertical = 12.dp)
        ) {
            TabItem(0, Icons.Filled.Home, "监听") { tab = 0 }
            TabItem(1, Icons.AutoMirrored.Filled.List, "设备") { tab = 1 }
            TabItem(2, Icons.Filled.Settings, "延迟") { tab = 2 }
            TabItem(3, Icons.AutoMirrored.Filled.List, "记录") { tab = 3 }
        }
    }
}

@Composable
private fun RowScope.TabItem(index: Int, icon: ImageVector, label: String, onClick: () -> Unit) {
    // 拖动水滴时，图标颜色实时跟随
    val selected = LocalPrismalBottomTabHighlightedIndex.current() == index
    val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    PrismalGlassBottomTab(onClick = onClick) {
        Icon(icon, contentDescription = label, tint = color)
        Text(label, color = color, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun Title(text: String, sub: String? = null) {
    Column(Modifier.padding(start = 4.dp, bottom = 4.dp)) {
        Text(text, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        if (sub != null) Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Card(backdrop: PrismalBackdrop, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null,
                 tint: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
                 content: @Composable ColumnScope.() -> Unit) {
    PrismalGlassSurface(
        backdrop = backdrop,
        shape = { PrismalRoundedRectangle(28.dp) },   // M3 Expressive 偏好大圆角
        onClick = onClick,
        tint = tint,
        tintAlpha = 0.22f,
        blurRadius = 8.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

// ───────────── 页面 1：监听开关 + 控制方式 ─────────────
@Composable
private fun HomePage(backdrop: PrismalBackdrop) {
    val ctx = LocalContext.current
    var running by remember { mutableStateOf(Prefs.enabled(ctx)) }
    var backend by remember { mutableIntStateOf(Prefs.backend(ctx)) }   // 0 Shizuku，1 无障碍
    var keywords by remember { mutableStateOf(Prefs.keywords(ctx)) }
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }          // 从系统设置回来后刷新状态
    val shizukuOk = remember(tick) { HotspotController.shizukuReady() }
    val a11yOk = remember(tick) { HotspotController.a11yReady() }
    val mac = Prefs.mac(ctx)

    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    LaunchedEffect(Unit) {
        perms.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS))
    }
    // 服务存活状态实时监控
    val svcRunning by BtHotspotService.running.collectAsStateWithLifecycle()
    // 自愈：开关仍为开但服务已死（如覆盖安装、进程被杀）时自动重启
    LaunchedEffect(svcRunning, tick) {
        if (Prefs.enabled(ctx) && !svcRunning) {
            ctx.startForegroundService(Intent(ctx, BtHotspotService::class.java))
        }
    }

    Title("蓝牙 · 热点", "连上蓝牙自动开热点，断开自动关闭")

    Card(backdrop) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("自动监听", style = MaterialTheme.typography.titleLarge)
                Text(
                    if (mac.isBlank()) "请先到「设备」页选择蓝牙设备" else "目标：" + Prefs.name(ctx),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            PrismalGlassToggle(
                selected = { running },
                onSelect = { want ->
                    if (want && Prefs.mac(ctx).isBlank()) return@PrismalGlassToggle
                    val i = Intent(ctx, BtHotspotService::class.java)
                    if (want) ctx.startForegroundService(i) else ctx.stopService(i)
                    Prefs.setEnabled(ctx, want); running = want
                    OpLog.log(ctx, if (want) "开启自动监听" else "关闭自动监听")
                },
                backdrop = backdrop
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val dotColor = if (svcRunning) androidx.compose.ui.graphics.Color(0xFF2ECC71)
                           else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            Box(
                Modifier.size(8.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(dotColor)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                if (svcRunning) "服务运行中 · 蓝牙监听已生效" else "服务未运行",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    Card(backdrop) {
        Text("控制方式", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        PrismalSegmentedControl(
            labels = listOf("Shizuku", "无障碍点击"),
            selectedIndex = backend,
            onSelected = { backend = it; Prefs.setBackend(ctx, it) },
            backdrop = backdrop
        )
    }

    if (backend == 0) {
        Card(backdrop) {
            Text("Shizuku", style = MaterialTheme.typography.titleMedium)
            Text(
                if (shizukuOk) "已授权，可以直接控制热点" else "未就绪：请先启动 Shizuku 并授权",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!shizukuOk) {
                Spacer(Modifier.height(6.dp))
                PrismalGlassButton(
                    onClick = { if (Shizuku.pingBinder()) Shizuku.requestPermission(0); tick++ },
                    backdrop = backdrop, tint = MaterialTheme.colorScheme.primary, tintAlpha = 0.35f
                ) { Text("授权 Shizuku", color = MaterialTheme.colorScheme.onPrimaryContainer) }
            } else {
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrismalGlassButton(onClick = { HotspotController.set(ctx, true) }, backdrop = backdrop,
                        modifier = Modifier.weight(1f)) { Text("测试开启") }
                    PrismalGlassButton(onClick = { HotspotController.set(ctx, false) }, backdrop = backdrop,
                        modifier = Modifier.weight(1f)) { Text("测试关闭") }
                }
            }
        }
    } else {
        Card(backdrop) {
            Text("无障碍服务", style = MaterialTheme.typography.titleMedium)
            Text(
                if (a11yOk) "已开启：将自动点击快捷设置里的热点磁贴"
                else "未开启：到系统设置里启用「蓝牙热点（点击磁贴）」",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!a11yOk) {
                Spacer(Modifier.height(6.dp))
                PrismalGlassButton(
                    onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                    backdrop = backdrop, tint = MaterialTheme.colorScheme.primary, tintAlpha = 0.35f
                ) { Text("打开无障碍设置", color = MaterialTheme.colorScheme.onPrimaryContainer) }
                Text(
                    "若开关是灰色的：应用信息 → 右上角菜单 → 允许受限制的设置",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Card(backdrop) {
            Text("热点磁贴", style = MaterialTheme.typography.titleMedium)
            Text(
                "请把「热点」磁贴放在快捷设置第一页。名称不同可修改关键字。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = keywords,
                onValueChange = { keywords = it; Prefs.setKeywords(ctx, it) },
                label = { Text("磁贴名称关键字，逗号分隔") },
                singleLine = true,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrismalGlassButton(onClick = { HotspotController.set(ctx, true) }, backdrop = backdrop,
                    modifier = Modifier.weight(1f)) { Text("测试开启") }
                PrismalGlassButton(onClick = { HotspotController.set(ctx, false) }, backdrop = backdrop,
                    modifier = Modifier.weight(1f)) { Text("测试关闭") }
            }
        }
    }
}

// ───────────── 页面 2：选择设备 ─────────────
@Composable
private fun DevicePage(backdrop: PrismalBackdrop) {
    val ctx = LocalContext.current
    var devices by remember { mutableStateOf(bonded(ctx)) }
    var mac by remember { mutableStateOf(Prefs.mac(ctx)) }
    Title("蓝牙设备", "从已配对设备中选择一个")

    if (devices.isEmpty()) Card(backdrop) { Text("没有已配对设备，或尚未授予蓝牙权限") }
    devices.forEach { (n, a) ->
        val sel = a == mac
        Card(backdrop, onClick = { Prefs.setDevice(ctx, a, n); mac = a },
            tint = if (sel) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Unspecified) {
            Text(n, style = MaterialTheme.typography.titleMedium)
            Text(a, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ───────────── 页面 3：延迟 ─────────────
@Composable
private fun DelayPage(backdrop: PrismalBackdrop) {
    val ctx = LocalContext.current
    // 10 秒一档，最长 120 秒；加载旧值时也吸附到档位
    var on by remember { mutableFloatStateOf(Prefs.onDelay(ctx).toFloat().snapToStep()) }
    var off by remember { mutableFloatStateOf(Prefs.offDelay(ctx).toFloat().snapToStep()) }
    var a2dp by remember { mutableFloatStateOf(Prefs.a2dpDelay(ctx).toFloat().snapToStep()) }
    Title("延迟执行", "0 秒表示立即执行，10 秒一档，最长 120 秒；服务运行中修改即时生效")

    Card(backdrop) {
        Text("连接后延迟开启：${on.toInt()} 秒", style = MaterialTheme.typography.titleMedium)
        PrismalGlassSlider(
            value = { on },
            onValueChange = { v ->
                val s = v.snapToStep()
                on = s; Prefs.setOnDelay(ctx, s.toInt())
            },
            valueRange = 0f..120f, visibilityThreshold = 1f, backdrop = backdrop,
            modifier = Modifier.fillMaxWidth()
        )
    }
    Card(backdrop) {
        Text("断开后延迟关闭：${off.toInt()} 秒", style = MaterialTheme.typography.titleMedium)
        PrismalGlassSlider(
            value = { off },
            onValueChange = { v ->
                val s = v.snapToStep()
                off = s; Prefs.setOffDelay(ctx, s.toInt())
            },
            valueRange = 0f..120f, visibilityThreshold = 1f, backdrop = backdrop,
            modifier = Modifier.fillMaxWidth()
        )
    }
    Card(backdrop) {
        Text(if (a2dp.toInt() == 0) "音频自动切回本机：关" else "音频自动切回本机：${a2dp.toInt()} 秒", style = MaterialTheme.typography.titleMedium)
        PrismalGlassSlider(
            value = { a2dp },
            onValueChange = { v ->
                val s = v.snapToStep()
                a2dp = s; Prefs.setA2dpDelay(ctx, s.toInt())
            },
            valueRange = 0f..120f, visibilityThreshold = 1f, backdrop = backdrop,
            modifier = Modifier.fillMaxWidth()
        )
        Text("连接蓝牙后断开其媒体音频，播放位置切回「这部手机」（0 = 关闭；需 Shizuku）",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        PrismalGlassButton(onClick = {
            HotspotController.disconnectMediaAudio(ctx, Prefs.mac(ctx))
        }, backdrop = backdrop, modifier = Modifier.fillMaxWidth()) { Text("测试切回本机") }
    }
}

/** 吸附到 10 秒档位（0–120）。 */
private fun Float.snapToStep(): Float =
    (((this / 10f).roundToInt() * 10).coerceIn(0, 120)).toFloat()

// ───────────── 页面 4：操作记录 ─────────────
@Composable
private fun LogPage(backdrop: PrismalBackdrop) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }   // 从其他页面/后台回来时刷新
    val logs = remember(tick) { OpLog.read(ctx) }

    Title("操作记录", "最多保留 100 条：服务、蓝牙事件与热点指令")

    if (logs.isEmpty()) {
        Card(backdrop) { Text("暂无记录", color = MaterialTheme.colorScheme.onSurfaceVariant) }
    } else {
        Card(backdrop) {
            logs.forEach { e ->
                Row(Modifier.padding(vertical = 4.dp)) {
                    Text(
                        e.time, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(e.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                }
            }
        }
        PrismalGlassButton(
            onClick = { OpLog.clear(ctx); tick++ },
            backdrop = backdrop, tint = MaterialTheme.colorScheme.error, tintAlpha = 0.25f
        ) { Text("清空记录", color = MaterialTheme.colorScheme.error) }
    }
}
