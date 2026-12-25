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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.styropyr0.prismal.PrismalBackdrop
import com.styropyr0.prismal.PrismalGlassSurface
import com.styropyr0.prismal.components.*
import com.styropyr0.prismal.shapes.PrismalRoundedRectangle
import com.styropyr0.prismal.sources.prismalGlassLayer
import com.styropyr0.prismal.sources.rememberPrismalGlassLayer
import rikka.shizuku.Shizuku
import kotlin.math.roundToInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

// ───────────── 统一设计规格（Design Tokens） ─────────────
private val PagePadding = 18.dp      // 页面左右边距
private val CardGap = 13.dp          // 卡片间距
private val CardRadius = 26.dp       // 卡片圆角
private val CardPadding = 17.dp      // 卡片内部边距
private val BtnHeight = 42.dp        // 主按钮最小高度
private val BtnGap = 10.dp           // 并排按钮间距
private val DotSize = 8.dp           // 状态指示点

/** 成功 / 警告 / 失败的语义色（深浅模式各自适配） */
@Composable
private fun okColor() = if (isSystemInDarkTheme()) Color(0xFF4ADE80) else Color(0xFF1B8F3A)
@Composable
private fun warnColor() = if (isSystemInDarkTheme()) Color(0xFFFBBF24) else Color(0xFFB26A00)
@Composable
private fun failColor() = MaterialTheme.colorScheme.error

/** 按日志正文语义返回状态色，仅用于行首圆点，正文保持主文字色以确保可读性 */
@Composable
private fun logStateColor(text: String): Color = when {
    listOf("失败", "错误", "拒绝", "异常", "不可用").any { text.contains(it) } -> failColor()
    listOf("成功", "已连接", "已断开").any { text.contains(it) } -> okColor()
    listOf("跳过", "屏蔽", "未就绪", "正在", "警告").any { text.contains(it) } -> warnColor()
    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
}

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

/** 反射调用 BluetoothDevice.removeBond() 从系统蓝牙移除配对记录；失败返回 false */
private fun removeBond(c: Context, addr: String): Boolean = try {
    val dev = c.getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(addr)
    org.lsposed.hiddenapibypass.HiddenApiBypass.invoke(
        android.bluetooth.BluetoothDevice::class.java, dev, "removeBond") as? Boolean ?: false
} catch (_: Throwable) {
    false
}

@Composable
fun Root() {
    val backdrop = rememberPrismalGlassLayer()
    var tab by remember { mutableIntStateOf(0) }

    Box(Modifier.fillMaxSize()) {
        GlassBackground(Modifier.fillMaxSize().prismalGlassLayer(backdrop))

        // 页面固定为可用高度，不整体滚动；底部预留导航栏空间避免遮挡
        Column(
            Modifier.fillMaxSize()
                .statusBarsPadding().padding(horizontal = PagePadding)
                .padding(top = 10.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(CardGap)
        ) {
            when (tab) {
                0 -> HomePage(backdrop)
                1 -> SettingsPage(backdrop)
                else -> AboutPage(backdrop)
            }
        }

        PrismalGlassBottomTabs(
            selectedTabIndex = { tab },
            onTabSelected = { tab = it },
            backdrop = backdrop,
            tabsCount = 3,
            modifier = Modifier.align(Alignment.BottomCenter)
                .navigationBarsPadding().padding(horizontal = 40.dp, vertical = 8.dp)
        ) {
            TabItem(0, Icons.Filled.Home, "监听") { tab = 0 }
            TabItem(1, Icons.Filled.Settings, "设置") { tab = 1 }
            TabItem(2, Icons.Filled.Info, "关于") { tab = 2 }
        }
    }
}

@Composable
private fun RowScope.TabItem(index: Int, icon: ImageVector, label: String, onClick: () -> Unit) {
    // 拖动水滴时，图标颜色实时跟随
    val selected = LocalPrismalBottomTabHighlightedIndex.current() == index
    val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    PrismalGlassBottomTab(onClick = onClick) {
        Icon(icon, contentDescription = label, tint = color, modifier = Modifier.size(22.dp))
        Text(label, color = color, style = MaterialTheme.typography.labelSmall)
    }
}

/** 页面标题：缩小字号、压缩高度，与副标题形成层级 */
@Composable
private fun Title(text: String, sub: String? = null) {
    Column(Modifier.padding(start = 2.dp)) {
        Text(text, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (sub != null) Text(
            sub, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 1.dp)
        )
    }
}

@Composable
private fun Card(backdrop: PrismalBackdrop, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null,
                 tint: Color = Color.Unspecified,
                 content: @Composable ColumnScope.() -> Unit) {
    PrismalGlassSurface(
        backdrop = backdrop,
        shape = { PrismalRoundedRectangle(CardRadius) },
        onClick = onClick,
        tint = tint,
        tintAlpha = 0.22f,
        blurRadius = 8.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.padding(CardPadding),
            verticalArrangement = Arrangement.spacedBy(5.dp),
            content = content
        )
    }
}

/** 小型状态指示灯 */
@Composable
private fun StatusDot(color: Color) {
    Box(Modifier.size(DotSize).clip(androidx.compose.foundation.shape.CircleShape).background(color))
}

@Composable
private fun PermissionLine(label: String, ok: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
        StatusDot(if (ok) okColor() else warnColor())
        Spacer(Modifier.width(6.dp))
        Text(
            "$label：${if (ok) "已就绪" else "未授予"}",
            style = MaterialTheme.typography.bodySmall,
            color = if (ok) okColor() else warnColor()
        )
    }
}

/** 权限与后台保活状态行（设置页常驻） */
@Composable
private fun PermissionStatusLines(ctx: Context) {
    PermissionLine("蓝牙权限", AppPermissions.bluetooth(ctx))
    PermissionLine("通知权限", AppPermissions.notification(ctx))
    PermissionLine("电池不受限制", AppPermissions.batteryExempt(ctx))
}

/** 统一高度、轻量化的玻璃按钮 */
@Composable
private fun ActionButton(text: String, backdrop: PrismalBackdrop, modifier: Modifier = Modifier,
                         onClick: () -> Unit) {
    PrismalGlassButton(onClick = onClick, backdrop = backdrop,
        modifier = modifier.heightIn(min = BtnHeight)) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

// ───────────── 页面 1：监听开关 + 控制方式 + 操作记录 ─────────────
@Composable
private fun ColumnScope.HomePage(backdrop: PrismalBackdrop) {
    val ctx = LocalContext.current
    var running by remember { mutableStateOf(Prefs.enabled(ctx)) }
    var backend by remember { mutableIntStateOf(Prefs.backend(ctx)) }   // 0 Shizuku，1 无障碍
    var keywords by remember { mutableStateOf(Prefs.keywords(ctx)) }
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }          // 从系统设置回来后刷新状态
    val shizukuOk = remember(tick) { HotspotController.shizukuReady() }
    val a11yOk = remember(tick) { HotspotController.a11yReady() }
    val mac = Prefs.mac(ctx)
    // 内嵌操作记录：留住最近 100 条，随服务/蓝牙事件刷新
    val logs = remember(tick) { OpLog.read(ctx) }
    val listState = rememberLazyListState()

    var denyTip by remember { mutableStateOf(false) }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val ok = AppPermissions.serviceReady(ctx)
        denyTip = !ok
        OpLog.log(ctx, if (ok) "必要权限已授予" else "权限未完全授予：蓝牙/通知权限被拒绝")
        tick++    // 立即刷新权限卡片与服务状态
    }
    LaunchedEffect(Unit) {
        if (!AppPermissions.serviceReady(ctx)) perms.launch(AppPermissions.RUNTIME)
    }
    // 服务存活状态实时监控
    val svcRunning by BtHotspotService.running.collectAsStateWithLifecycle()
    // 自愈：蓝牙监听或摇一摇仍开启但服务已死（如覆盖安装、进程被杀）时自动重启
    LaunchedEffect(svcRunning, tick) {
        if ((Prefs.enabled(ctx) || Prefs.shakeEnabled(ctx)) && !svcRunning && AppPermissions.serviceReady(ctx)) {
            ctx.startForegroundService(Intent(ctx, BtHotspotService::class.java))
        }
    }

    Title("蓝牙 · 热点", "连上蓝牙自动开启 Wi-Fi 热点")

    // ── 自动监听：开关在右上，目标紧随标题，状态在底部 ──
    Card(backdrop) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text("自动监听", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    if (mac.isBlank()) "请先到「设置」页选择蓝牙设备" else "目标：" + Prefs.name(ctx),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            PrismalGlassToggle(
                selected = { running },
                onSelect = { want ->
                    if (want && Prefs.mac(ctx).isBlank()) return@PrismalGlassToggle
                    if (want && !AppPermissions.serviceReady(ctx)) {
                        denyTip = true
                        perms.launch(AppPermissions.RUNTIME)
                        return@PrismalGlassToggle
                    }
                    Prefs.setEnabled(ctx, want)
                    if (want) ctx.startForegroundService(Intent(ctx, BtHotspotService::class.java))
                    else BtHotspotService.refresh(ctx)   // 摇一摇仍开启时保持服务存活
                    running = want
                    OpLog.log(ctx, if (want) "开启自动监听" else "关闭自动监听")
                },
                backdrop = backdrop
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
            StatusDot(if (svcRunning) okColor() else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
            Spacer(Modifier.width(6.dp))
            val active = listOfNotNull(
                if (Prefs.enabled(ctx)) "蓝牙监听" else null,
                if (Prefs.shakeEnabled(ctx)) "摇一摇关热点" else null
            )
            Text(
                if (svcRunning) "服务运行中 · " + active.joinToString(" · ") else "服务未运行",
                style = MaterialTheme.typography.bodySmall,
                color = if (svcRunning) okColor() else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    // ── 权限 / 后台保活提醒：仅存在缺失时出现，全部就绪后自动收起 ──
    if (!AppPermissions.serviceReady(ctx) || !AppPermissions.batteryExempt(ctx)) {
        Card(backdrop, tint = warnColor()) {
            Text("权限与后台保活", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold, color = warnColor())
            PermissionStatusLines(ctx)
            if (denyTip) Text(
                "权限被永久拒绝时，请点「应用设置」手动开启蓝牙与通知权限",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(BtnGap)) {
                ActionButton("申请权限", backdrop, Modifier.weight(1f)) { perms.launch(AppPermissions.RUNTIME) }
                ActionButton(
                    if (AppPermissions.batteryExempt(ctx)) "应用设置" else "电池免限制",
                    backdrop, Modifier.weight(1f)
                ) {
                    if (AppPermissions.batteryExempt(ctx)) AppPermissions.openAppSettings(ctx)
                    else AppPermissions.requestBatteryExempt(ctx)
                }
            }
            Text(
                "联想 / Moto 清理后台会连带杀掉前台服务：请允许电池不受限制，并在应用信息中开启后台运行与自启动",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    // ── 控制方式：分段控件 + 授权状态 + 轻量按钮 ──
    Card(backdrop) {
        Text("控制方式", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        PrismalSegmentedControl(
            labels = listOf("Shizuku", "无障碍点击"),
            selectedIndex = backend,
            onSelected = { backend = it; Prefs.setBackend(ctx, it) },
            backdrop = backdrop
        )

        if (backend == 0) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                StatusDot(if (shizukuOk) okColor() else warnColor())
                Spacer(Modifier.width(6.dp))
                Text(
                    if (shizukuOk) "已授权，可直接控制热点" else "未就绪：请先启动 Shizuku 并授权",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (shizukuOk) okColor() else warnColor()
                )
            }
            Spacer(Modifier.height(4.dp))
            if (!shizukuOk) {
                PrismalGlassButton(
                    onClick = { if (Shizuku.pingBinder()) Shizuku.requestPermission(0); tick++ },
                    backdrop = backdrop, tint = MaterialTheme.colorScheme.primary, tintAlpha = 0.35f,
                    modifier = Modifier.fillMaxWidth().heightIn(min = BtnHeight)
                ) { Text("授权 Shizuku", color = MaterialTheme.colorScheme.onPrimaryContainer) }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(BtnGap)) {
                    ActionButton("开启", backdrop, Modifier.weight(1f)) { HotspotController.set(ctx, true) }
                    ActionButton("关闭", backdrop, Modifier.weight(1f)) { HotspotController.set(ctx, false) }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                StatusDot(if (a11yOk) okColor() else warnColor())
                Spacer(Modifier.width(6.dp))
                Text(
                    if (a11yOk) "无障碍服务已开启，可自动点击热点磁贴"
                    else "无障碍服务未开启，请到系统设置启用",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (a11yOk) okColor() else warnColor()
                )
            }
            if (!a11yOk) {
                PrismalGlassButton(
                    onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                    backdrop = backdrop, tint = MaterialTheme.colorScheme.primary, tintAlpha = 0.35f,
                    modifier = Modifier.fillMaxWidth().heightIn(min = BtnHeight)
                ) { Text("打开无障碍设置", color = MaterialTheme.colorScheme.onPrimaryContainer) }
                Text(
                    "若开关是灰色的：应用信息 → 右上角菜单 → 允许受限制的设置",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedTextField(
                value = keywords,
                onValueChange = { keywords = it; Prefs.setKeywords(ctx, it) },
                label = { Text("热点磁贴关键字，逗号分隔", style = MaterialTheme.typography.bodySmall) },
                textStyle = MaterialTheme.typography.bodySmall,
                singleLine = true,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(BtnGap)) {
                ActionButton("开启", backdrop, Modifier.weight(1f)) { HotspotController.set(ctx, true) }
                ActionButton("关闭", backdrop, Modifier.weight(1f)) { HotspotController.set(ctx, false) }
            }
        }
    }

    // ── 操作记录：填满剩余高度，框内独立滑动 ──
    PrismalGlassSurface(
        backdrop = backdrop,
        shape = { PrismalRoundedRectangle(CardRadius) },
        tint = Color.Unspecified,
        tintAlpha = 0.22f,
        blurRadius = 8.dp,
        modifier = Modifier.fillMaxWidth().weight(1f).heightIn(min = 120.dp)
    ) {
        Column(Modifier.fillMaxSize().padding(CardPadding)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("操作记录", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("最近 100 条 · 框内可上下滑动", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (logs.isNotEmpty()) {
                    PrismalGlassButton(
                        onClick = { OpLog.clear(ctx); tick++ },
                        backdrop = backdrop, tint = MaterialTheme.colorScheme.error, tintAlpha = 0.16f,
                        modifier = Modifier.heightIn(min = 32.dp)
                    ) { Text("清空", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) }
                }
            }
            if (logs.isEmpty()) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text("暂无记录", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                // 不主动滚动：新日志插入不打断用户阅读历史
                LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 4.dp)) {
                    items(logs.size) { i ->
                        val e = logs[i]
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                            Box(Modifier.padding(top = 5.dp)) { StatusDot(logStateColor(e.text)) }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                e.time, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(62.dp).padding(top = 1.dp),
                                maxLines = 1
                            )
                            Text(e.text, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

// ───────────── 页面 2：设置（触发设备 + 延迟 + 摇一摇） ─────────────
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun ColumnScope.SettingsPage(backdrop: PrismalBackdrop) {
    val ctx = LocalContext.current
    var devices by remember { mutableStateOf(bonded(ctx)) }
    var mac by remember { mutableStateOf(Prefs.mac(ctx)) }
    // 长按设备条目 → 确认后从系统蓝牙取消配对
    var unpairTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    // 10 秒一档，最长 120 秒；加载旧值时也吸附到档位
    var on by remember { mutableFloatStateOf(Prefs.onDelay(ctx).toFloat().snapToStep()) }
    var a2dp by remember { mutableFloatStateOf(Prefs.a2dpDelay(ctx).toFloat().snapToStep()) }
    var shakeOn by remember { mutableStateOf(Prefs.shakeEnabled(ctx)) }
    var sensitivity by remember { mutableFloatStateOf(Prefs.shakeSensitivity(ctx).toFloat()) }
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }  // 从权限/电池设置返回后刷新状态
    // 新增设置后内容可能超出一屏，整页可滚动；设备列表仍在卡片内独立滚动
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(CardGap)
    ) {
        Title("设置", "触发设备、延迟与摇一摇")

        // 设备卡高度随设备数量自适应：内容少时收缩，多时限制最大高度并在框内滚动
        PrismalGlassSurface(
            backdrop = backdrop,
            shape = { PrismalRoundedRectangle(CardRadius) },
            tint = Color.Unspecified,
            tintAlpha = 0.22f,
            blurRadius = 8.dp,
            modifier = Modifier.fillMaxWidth().heightIn(max = 316.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(CardPadding)) {
                Text("触发设备", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    if (mac.isBlank()) "从已配对设备中选择一个" else "当前目标：" + Prefs.name(ctx),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (devices.isEmpty()) {
                    Text("没有已配对设备，或尚未授予蓝牙权限",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 10.dp))
                } else {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 232.dp)
                            .verticalScroll(rememberScrollState()).padding(top = 4.dp)
                    ) {
                        devices.forEach { (n, a) ->
                            val sel = a == mac
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 46.dp)
                                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                                    .combinedClickable(
                                        onClick = { Prefs.setDevice(ctx, a, n); mac = a },
                                        onLongClick = { unpairTarget = n to a }
                                    )
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f).padding(end = 6.dp)) {
                                    Text(
                                        n, style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    Text(a, style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                                if (sel) Icon(
                                    Icons.Filled.Check, contentDescription = "已选中",
                                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 长按取消配对确认
        unpairTarget?.let { (n, a) ->
            AlertDialog(
                onDismissRequest = { unpairTarget = null },
                title = { Text("取消配对？") },
                text = { Text("将从系统蓝牙移除「$n」（$a）的配对记录。若它是当前触发设备，选择将被清空。") },
                confirmButton = {
                    TextButton(onClick = {
                        unpairTarget = null
                        val ok = removeBond(ctx, a)
                        OpLog.log(ctx, if (ok) "已取消配对 $n（$a）" else "取消配对失败：系统拒绝（$a）")
                        if (ok) {
                            if (a == mac) { Prefs.setDevice(ctx, "", ""); mac = "" }
                            devices = bonded(ctx)
                        }
                    }) { Text("取消配对", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { unpairTarget = null }) { Text("保留") } }
            )
        }

        Card(backdrop) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("连接后延迟开启", style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("${on.toInt()} 秒", style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            }
            PrismalGlassSlider(
                value = { on },
                onValueChange = { v ->
                    val s = v.snapToStep()
                    on = s; Prefs.setOnDelay(ctx, s.toInt())
                },
                valueRange = 0f..120f, visibilityThreshold = 1f, backdrop = backdrop,
                modifier = Modifier.fillMaxWidth()
            )
            Text("蓝牙连接后延迟多久开启热点（0 = 立即）",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Card(backdrop) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("音频自动切回本机", style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(if (a2dp.toInt() == 0) "未开启" else "${a2dp.toInt()} 秒",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (a2dp.toInt() == 0) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold)
            }
            PrismalGlassSlider(
                value = { a2dp },
                onValueChange = { v ->
                    val s = v.snapToStep()
                    a2dp = s; Prefs.setA2dpDelay(ctx, s.toInt())
                },
                valueRange = 0f..120f, visibilityThreshold = 1f, backdrop = backdrop,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                if (a2dp.toInt() == 0) "功能未开启：向右拖动滑杆选择延迟档位即可启用"
                else "连接后 ${a2dp.toInt()} 秒断开媒体音频，播放切回本机（需 Shizuku）；拖回 0 关闭",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // ── 摇一摇关闭热点：开关 + 1–5 档灵敏度（即时生效，锁屏可用） ──
        Card(backdrop) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("摇一摇关闭热点", style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold)
                    Text(
                        if (shakeOn) "摇晃手机即可关闭热点，锁屏/口袋中可用"
                        else "未开启：打开后摇晃手机关闭热点",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                PrismalGlassToggle(
                    selected = { shakeOn },
                    onSelect = { want ->
                        shakeOn = want
                        Prefs.setShakeEnabled(ctx, want)
                        BtHotspotService.refresh(ctx)
                        OpLog.log(ctx, if (want)
                            "开启摇一摇关闭热点（${ShakeDetector.level(sensitivity.toInt()).label}）"
                        else "关闭摇一摇关闭热点")
                    },
                    backdrop = backdrop
                )
            }
            if (shakeOn) {
                val lv = ShakeDetector.level(sensitivity.toInt())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("摇一摇灵敏度", style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text("${sensitivity.toInt()} · ${lv.label}", style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
                PrismalGlassSlider(
                    value = { sensitivity },
                    onValueChange = { v ->
                        val s = v.roundToInt().coerceIn(1, 5).toFloat()
                        sensitivity = s
                        Prefs.setShakeSensitivity(ctx, s.toInt())
                        BtHotspotService.refresh(ctx)
                    },
                    valueRange = 1f..5f, visibilityThreshold = 1f, backdrop = backdrop,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "1 档最迟钝、5 档最灵敏；走路或拿取手机误触发时请调低",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // ── 权限与后台保活：常驻入口，方便排查 ROM 清理后台 ──
        Card(backdrop) {
            Text("权限与后台保活", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold)
            key(tick) { PermissionStatusLines(ctx) }
            Row(horizontalArrangement = Arrangement.spacedBy(BtnGap)) {
                ActionButton(
                    if (AppPermissions.batteryExempt(ctx)) "电池设置" else "电池免限制",
                    backdrop, Modifier.weight(1f)
                ) {
                    if (AppPermissions.batteryExempt(ctx)) AppPermissions.openBatterySettings(ctx)
                    else AppPermissions.requestBatteryExempt(ctx)
                }
                ActionButton("应用设置", backdrop, Modifier.weight(1f)) { AppPermissions.openAppSettings(ctx) }
            }
            Text(
                "若清理后台后服务被杀：允许电池不受限制，并在应用信息 → 电池 / 后台管理中关闭限制、允许自启动",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 吸附到 10 秒档位（0–120）。 */
private fun Float.snapToStep(): Float =
    (((this / 10f).roundToInt() * 10).coerceIn(0, 120)).toFloat()

// ───────────── 页面 3：关于 ─────────────
@Composable
private fun AboutPage(backdrop: PrismalBackdrop) {
    val ctx = LocalContext.current
    val warn = MaterialTheme.colorScheme.error
    Title("关于", "联想自动化 · 蓝牙热点自动化工具 · © 2026 迷失的小狼")

    var updateMsg by remember { mutableStateOf("") }        // 检查更新结果提示
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Card(backdrop) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.Phone, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("联想自动化", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("版本 " + BuildConfig.VERSION_NAME + "（" + BuildConfig.VERSION_CODE + "）",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("蓝牙连接指定设备后自动开启 Wi-Fi 热点，锁屏可用；支持摇一摇关闭热点与媒体音频切回本机。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp))
        if (updateMsg.isNotEmpty()) {
            Text(updateMsg, style = MaterialTheme.typography.bodySmall,
                color = if (updateMsg.contains("新版本")) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(BtnGap)) {
            ActionButton(
                if (checking) "检查中…" else "检查更新", backdrop, Modifier.weight(1f)
            ) {
                if (checking) return@ActionButton
                checking = true; updateMsg = ""
                scope.launch {
                    updateMsg = checkUpdate()
                    checking = false
                }
            }
            ActionButton("项目主页", backdrop, Modifier.weight(1f)) {
                ctx.startActivity(
                    Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/zsl670324/BtHotspot"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    Card(backdrop) {
        Text("作者与项目", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        AboutRow("作者", "迷失的小狼")
        AboutRow("提权方式", "Shizuku（免 root）")
        AboutRow("项目地址", "zsl670324/BtHotspot")
    }

    Card(backdrop, tint = warn) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = warn, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(7.dp))
            Text("使用警告", style = MaterialTheme.typography.titleMedium, color = warn, fontWeight = FontWeight.SemiBold)
        }
        Text("· 通过 Shizuku 调用系统非公开接口开关热点，不同 ROM 可能拒绝或行为不一致，风险自负。",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("· 勿作为行车导航等关键场景的唯一网络保障；手机重启后需重新启动 Shizuku。",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("· 不上传任何数据；检查更新时仅访问 GitHub；仅供个人学习交流，请遵守当地法律法规与运营商条款。",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * 对接 GitHub latest release 检查更新：比较远端 tag 与本机 versionName。
 * 有新版本时返回带下载页链接的提示；网络失败或解析失败均返回友好提示。
 */
private suspend fun checkUpdate(): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    try {
        val url = java.net.URL("https://api.github.com/repos/zsl670324/BtHotspot/releases/latest")
        val conn = url.openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 8000; conn.readTimeout = 8000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "BtHotspot-app")
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        val obj = org.json.JSONObject(body)
        val tag = obj.optString("tag_name", "").removePrefix("v")
        val notes = obj.optString("body", "")
            .lineSequence()
            .map { it.trim().removePrefix("## ").removePrefix("- ").removePrefix("* ") }
            .filter { it.isNotBlank() }
            .joinToString("\n")
            .take(160)
        if (tag.isEmpty()) return@withContext "未获取到版本信息，请稍后重试"
        if (compareVersion(tag, BuildConfig.VERSION_NAME) > 0) {
            "发现新版本 v$tag！请到 GitHub Releases 页面下载安装" +
                (if (notes.isNotEmpty()) "\n更新说明：$notes…" else "")
        } else {
            "已是最新版本（v" + BuildConfig.VERSION_NAME + "）"
        }
    } catch (t: Throwable) {
        "检查更新失败：网络不可用或无法访问 GitHub"
    }
}

/** 逐段比较 x.y.z 版本号；大于返回 1，等于返回 0，小于返回 -1 */
private fun compareVersion(a: String, b: String): Int {
    val pa = a.split(".").map { it.trim().toIntOrNull() ?: 0 }
    val pb = b.split(".").map { it.trim().toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(pa.size, pb.size)) {
        val x = pa.getOrElse(i) { 0 }; val y = pb.getOrElse(i) { 0 }
        if (x != y) return if (x > y) 1 else -1
    }
    return 0
}

/** 关于页的信息行：左标签右值 */
@Composable
private fun AboutRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(80.dp))
        Text(value, style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
    }
}
