package app.bthotspot;

parcelable android.bluetooth.BluetoothDevice;

interface IHotspotService {
    void destroy() = 16777114;
    int setHotspot(boolean on) = 1;
    // App 侧拿到的 A2DP profile binder + 设备对象；由 shell 进程(uid 2000)执行 disconnect，
    // 调用身份为 shell，通过 BLUETOOTH_PRIVILEGED 校验
    int disconnectA2dp(in BluetoothDevice device, IBinder a2dpBinder) = 2;
}
