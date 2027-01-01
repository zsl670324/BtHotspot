# 联想自动化（BtHotspot）

一款 Android 应用：**蓝牙连接指定设备后，自动帮你打开 Wi-Fi 热点；摇晃手机即可关闭热点**。

专为「上车连车机、热点自动开」的场景打造——手机一锁屏扔兜里，靠近车辆后热点自动就绪。**免 root**，锁屏下可用。

> 实车验证：五菱缤果S + Moto XT2611-1（Android 17），锁屏状态下全链路自动执行成功。

## 下载安装

- **最新正式版**：前往 [Releases](https://github.com/zsl670324/BtHotspot/releases/latest) 下载最新 APK（Android 12+ 直接安装）
- 直链下载：[BtHotspot_v2.6.apk](https://github.com/zsl670324/BtHotspot/releases/download/v2.6/BtHotspot_v2.6.apk)
- 推荐先安装并启动 [Shizuku](https://shizuku.rikka.app/zh/)（USB 或无线调试启动一次即可长期生效）
- 也可从源码自行构建，见下文「构建」

## 更新日志

### v2.7
- 新增限制：蓝牙连接开启热点后的 5 分钟内，摇一摇关闭热点不生效（防上车走动误关）

### v2.6
- **完善权限申请流程**：启动时按需申请蓝牙与通知权限，权限被拒时给出明确指引并支持一键跳转「应用设置」；缺少必要权限时不再尝试启动前台服务
- **增强后台保活**：新增「电池不受限制」申请入口与权限状态卡片（设置页常驻）；提高前台通知通道优先级（静音、无角标）、点击通知直达 App；从最近任务划掉或 ROM 清理后台时自动拉回前台服务，并禁止随任务一并停止
- 排除权限缺失导致 `startForeground` 抛异常的问题

### v2.5
- 精简前台服务通知标题为「联想自动化」，避免状态栏显示过长的设备名与功能文字（详细信息保留在通知展开内容中）

### v2.4
- 更名「联想自动化」并替换为联想齿轮图标
- 新增**摇一摇关闭热点**：摇一摇即下发关闭热点指令，并取消尚未执行的蓝牙开启/音频切回调度，避免热点被重新打开；锁屏/口袋中可用（优先 wake-up 加速度传感器，无该传感器时以显著运动唤醒短暂采样）
- 设置页新增**摇一摇开关与 1–5 档灵敏度**（迟钝 / 较低 / 标准 / 灵敏 / 极灵敏），修改后即时生效；摇一摇功能可独立于蓝牙自动监听使用
- 前台服务通知关闭桌面角标，开启服务后应用图标不再出现小红点/数字

### v2.3
- 「音频自动切回本机」支持开关：滑杆拖到 **0** 即关闭功能（显示「未开启」），向右选择档位即启用；说明文字随状态动态提示开启 / 关闭方法

### v2.2
- 新增：设置页设备条目**长按取消配对**——从系统蓝牙移除不要的配对记录（如遗忘的 BLE 外设），确认后自动刷新列表并记录操作日志；若删除的是当前触发设备则清空选择

### v2.1
- 修复：蓝牙短时切换多次重连时「音频切回本机」任务重复排队（原来只清除热点任务、未清除音频任务）
- 音频切回被系统拒绝（-5，多为 A2DP 协商未就绪）时自动重试：10 秒一次、最多 2 次，重试走完整准备流程，binder 失效可自动恢复

### v2.0
- **彻底移除断开蓝牙关闭热点功能及相关代码**：断开蓝牙不做任何处理（不取消调度、不关闭热点、不写日志），蓝牙短时间切换导致热点不开启的 BUG 从根源上消除
- 监听服务只注册 `ACL_CONNECTED` 事件，迟到的断开广播不再可能影响热点开启
- 清理历史遗留配置代码（断开延迟关闭等），手动关闭热点按钮保留

### v1.8
- 全新应用图标：蓝色蓝牙信号自适应图标（支持圆角 / 圆形遮罩与单色主题图标层）
- 「关于」页新增**检查更新**按钮：自动对比 GitHub 最新 Release 与本机版本，发现新版本直接给出下载指引（仅访问 GitHub API，不上传任何数据）
- UI 细节与深浅色适配微调

### v1.7
- 修复：热点已开启时再次开启会提示「系统错误 18」，现改为先查询热点状态、已开启直接跳过，并在错误码兜底时给出友好提示
- 正式版移除「测试切回本机」按钮（自动切回功能保留）
- UI 全面优化：统一设计规格（边距 / 圆角 / 间距 / 按钮高度）、页面固定高度不整页滚动、操作记录框内独立滑动并带语义状态色、设置页设备卡按数量自适应高度
- 底部导航精简为「监听 / 设置 / 关于」三项

### v1.3 – v1.6
- 屏蔽断开蓝牙自动关闭热点，热点保持开启
- 新增「关于」页面（作者、版本、使用警告）
- 新增音频自动切回本机（A2DP 断开）并完成真机验证

## 功能特性

- **蓝牙触发**：监听指定已配对设备的连接事件（`ACL_CONNECTED`）
- **摇一摇关热点**：摇晃手机关闭热点，锁屏 / 口袋中可用；设置页可独立开关并调节 1–5 档灵敏度
- **延迟调度**：连接后延迟开启热点、连接后音频切回本机（0–120 秒，10 秒一档），防止信号抖动误触发
- **音频切回手机**：蓝牙连上车机 / 耳机后，到设定延迟自动断开其**媒体音频**通道（A2DP），播放位置自动切回「这部手机」——导航播报不再占用耳机 / 车机扬声器，通话音频不受影响
- **双通道热点控制**：
  - **Shizuku 通道（推荐）**：以 shell(uid 2000) 权限直接下发系统指令，锁屏下可靠生效
  - **无障碍通道（兜底）**：通过无障碍服务模拟点击快捷设置磁贴，不依赖 Shizuku
- **实时状态监控**：监听服务的存活状态在界面上实时展示；服务意外被杀后回到前台会自动拉起（自愈）
- **检查更新**：关于页一键对比 GitHub 最新 Release，发现新版本直接给出下载指引
- **操作记录**：本地记录服务启停、蓝牙事件、热点指令下发结果与具体错误码，按成功 / 警告 / 失败着色，记录框内可滑动查看
- **界面**：Material You 动态取色 + [PrismalAGSL](https://github.com/styropyr0/PrismalAGSL) 液态玻璃（折射、可拖动的水滴底部导航），深浅色自适应，边到边显示

## 工作原理

```
┌─────────────────────── 普通 App 层（无法直接控制系统热点） ───────────────────────┐
│  BtHotspotService（前台服务，实时监控开关指示）                                   │
│  ├─ BluetoothDeviceReceiver：监听 ACL_CONNECTED                                  │
│  ├─ ShakeDetector：wake-up 加速度计 / 显著运动唤醒，按灵敏度判定摇一摇             │
│  ├─ 防抖 + 延迟调度（Handler，连接 X 秒后才真正下发指令）                          │
│  └─ HotspotController：根据配置选择控制通道                                       │
└──────────────┬───────────────────────────────────────────────────────────────────┘
               │ ①Shizuku UserService（bindUserService）
               │    该服务运行在 shell(uid 2000) 进程中
               ▼
┌─────────────────────── 提权层（uid 2000，无 root） ───────────────────────────────┐
│  HotspotUserService                                                              │
│  不走 TetheringManager 客户端（见下方「关键坑」），而是通过 HiddenApiBypass       │
│  反射调用 ITetheringConnector.startTethering(...) 原始 binder 接口，              │
│  调用方包名显式传 "com.android.shell"                                             │
│  ② 兜底：无障碍服务模拟点击「热点」快捷磁贴                                       │
└──────────────────────────────────────────────────────────────────────────────────┘
```

### 关键坑：错误码 14（NO_CHANGE_TETHERING_PERMISSION）

Android 的 `TetheringService` 会校验「调用方包名 ↔ binder 调用 uid」是否匹配。
在 shell 进程里通过 `Context.getSystemService(TetheringManager::class)` 调用时，
客户端库会从 Context 捕获调用包名——拿到的是 system context 的 `"android"`（uid 1000），
与实际 binder uid 2000 不符，直接被系统拒绝（错误码 14）。

**解法**（参考 [Tetherbug](https://github.com/xav-ie/Tetherbug) 项目）：
绕开 `TetheringManager` 客户端封装，用 `HiddenApiBypass` 拿到 `ITetheringConnector`
的原始 binder 直接调用，把 `"com.android.shell"` 显式写进 binder 参数。
shell 持有 `TETHER_PRIVILEGED` 权限，校验即通过。

### 关键坑：A2DP 断开（音频切回本机）

断开某设备的媒体音频需要 `BLUETOOTH_PRIVILEGED` 权限，普通 App 无此权限，但 shell(uid 2000) 有。
难点在于拿到 A2DP 的底层 binder：

1. **App 侧取 binder**：Android 17 的 `BluetoothA2dp` 代理对象既不实现 `IInterface`，
   实例字段里也没有可反射拿到的 binder。解法是绕过封装类，直接向 `IBluetoothManager`
   注册自己的 `IBluetoothProfileServiceConnection` 回调——系统会把 `IBluetoothA2dp`
   的原始 binder 通过 `onProfileServiceConnected` 主动交给调用方（框架 `getProfileProxy` 内部即此路径）。
2. **shell 侧执行**：binder 事务的调用身份由内核按发起进程标记，App 侧拿到的 binder 传给
   shell 进程后调用 `disconnect`，以 uid 2000 身份通过 `BLUETOOTH_PRIVILEGED` 校验。
   Android 17 的接口签名带 `AttributionSource` 参数，需构造与 shell 进程自洽的
   `AttributionSource(2000, "com.android.shell")`。

## 环境要求

- **系统**：Android 12（API 31）起可运行；Android 13+ 才有完整玻璃折射效果（低版本自动降级为模糊）
- **Shizuku**：推荐安装 [Shizuku](https://shizuku.rikka.app/zh/)（USB 或无线调试启动一次即可，之后长期生效；手机重启后需重新启动 Shizuku）
- **构建**：Kotlin 2.2+、AGP 8.13+、JDK 17；`compileSdk = 36`（依赖库声明的 minCompileSdk=37 校验已在构建脚本中关闭，亲测可正常编译运行）

## 构建

```bash
git clone https://github.com/zsl670324/BtHotspot.git
cd BtHotspot
gradle :app:assembleDebug    # 或用 Android Studio 打开
```

> 仓库不含签名文件。要出正式签名包，需自建 `keystore/bthotspot-release.jks` 并在同目录放
> `keystore.properties`（`storePassword` / `keyAlias` / `keyPassword` 三项），该目录已被 .gitignore 排除；
> 没有签名文件时 release 构建会自动回退 debug 签名。

## 使用步骤

1. 安装并打开 App，进入「监听」页，打开**自动监听**开关
2. 选择控制方式：已装 Shizuku 就点「授权 Shizuku」并选 Shizuku 通道；否则选无障碍通道并开启对应无障碍服务
3. 「设备」页选择触发设备（如你的车机蓝牙名）
4. 「设置」页选择触发设备，按需调整连接后开启延迟与音频切回本机的延迟
5. 「设置」页按需开启「摇一摇关闭热点」并调节灵敏度（1–5 档，默认 3 档标准）
6. 完成——之后锁屏状态下蓝牙连上即自动开热点；若配置了音频切回，连接后到点自动把媒体音频切回手机；需要关热点时摇一摇即可

## 已知限制

- 手机重启后 Shizuku 服务端会消失，需重新启动一次（App 内状态卡片可实时查看是否就绪）
- 无障碍通道在锁屏下受限：锁屏界面的快捷设置磁贴不可点击，此时只有 Shizuku 通道可靠
- 热点开/关依赖系统 Tethering 服务，个别 ROM 偶发 `DHCP server error` 属系统侧问题

## 隐私

App 不联网、不上传任何数据；蓝牙事件、设备名与操作记录全部仅保存在本机。

## 致谢

- [Tetherbug](https://github.com/xav-ie/Tetherbug) —— ITetheringConnector 直调方案的思路来源
- [PairSpot](https://github.com/christian1297/PairSpot) —— 同场景项目，架构参考
- [Shizuku](https://github.com/RikkaApps/Shizuku) —— 免 root 提权框架
- [PrismalAGSL](https://github.com/styropyr0/PrismalAGSL) —— 液态玻璃 UI
