package app.bthotspot;

import android.content.AttributionSource;
import android.content.Context;
import android.os.Process;
import android.view.ContextThemeWrapper;

/**
 * 为 shell(uid 2000) 进程构造「包名 ↔ uid」自洽的调用方上下文。
 * 蓝牙等系统服务会校验 AttributionSource 的包名与真实 uid 是否匹配，
 * 直接用 system context（包名 "android"/uid 1000）会被拒绝。
 * 思路参考 scrcpy / PairSpot 的 FakeContext。
 */
public class FakeContext extends ContextThemeWrapper {
    public static final String PACKAGE_NAME = "com.android.shell";

    public static FakeContext create(AttributionSource appSource) {
        try {
            Object thread = Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null);
            Context sysCtx = (Context) thread.getClass().getMethod("getSystemContext").invoke(thread);
            return new FakeContext(sysCtx, appSource);
        } catch (Exception e) {
            throw new RuntimeException("cannot create shell context", e);
        }
    }

    private final AttributionSource mAttribution;

    private FakeContext(Context base, AttributionSource appSource) {
        super(base, android.R.style.Theme_DeviceDefault_DayNight);
        mAttribution = appSource;
    }

    @Override
    public String getPackageName() { return PACKAGE_NAME; }

    // 以下三个是 Context 的隐藏方法，Java 里直接声明同签名即可完成重写

    public String getOpPackageName() { return PACKAGE_NAME; }

    public int getUserId() { return 0; }

    /**
     * 返回 App 传入的真实调用源（系统签发的 token，BLUETOOTH_CONNECT 已授权）。
     * registerAdapter 等运行时权限校验需要有效 token；手工构造的没有 token 会被拒绝。
     * 最终的 A2DP disconnect 由本进程 uid 2000 直接发起，走 BLUETOOTH_PRIVILEGED 校验，与此无关。
     */
    public AttributionSource getAttributionSource() { return mAttribution; }
}
