# HotspotUserService 通过反射访问 android.app.ActivityThread 与框架服务，保持入口
-keep class app.bthotspot.HotspotUserService { *; }
-keep class app.bthotspot.IHotspotService { *; }
-keep class app.bthotspot.IHotspotService$Stub { *; }
-keep class app.bthotspot.IHotspotService$Stub$Proxy { *; }

# Shizuku 用户服务通过 AIDL 跨进程调用
-keep class rikka.shizuku.** { *; }
