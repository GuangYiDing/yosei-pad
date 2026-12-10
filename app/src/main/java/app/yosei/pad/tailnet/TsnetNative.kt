package app.yosei.pad.tailnet

import android.util.Log

/**
 * JNI bridge to the embedded Go tailscale.com/tsnet shared library (libyosei_tsnet.so).
 * Provides pure user-space Tailscale / WireGuard networking inside Yosei Pad without
 * requiring the Android Tailscale app or VpnService permission.
 */
object TsnetNative {
    private const val TAG = "TsnetNative"

    val isAvailable: Boolean = try {
        System.loadLibrary("yosei_tsnet")
        true
    } catch (t: Throwable) {
        try {
            Log.w(TAG, "libyosei_tsnet not loaded: ${t.message}")
        } catch (_: Throwable) {
        }
        false
    }

    @JvmStatic external fun nativeSetInterfaces(ifacesJson: String, defaultIf: String, defaultGw: String)
    @JvmStatic external fun nativeStart(stateDir: String, hostname: String): Int
    @JvmStatic external fun nativeSignIn(): Int
    @JvmStatic external fun nativeSignOut(): Int
    @JvmStatic external fun nativeStop()
    @JvmStatic external fun nativeGetStatusJson(): String
    @JvmStatic external fun nativeOpenTcpBridge(targetAddr: String): Int
    @JvmStatic external fun nativeCloseTcpBridge(port: Int)
    @JvmStatic external fun nativeOpenUdpBridge(targetAddr: String): Int
    @JvmStatic external fun nativeCloseUdpBridge(port: Int)
}
