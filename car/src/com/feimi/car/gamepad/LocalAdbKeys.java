package com.feimi.car.gamepad;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import com.feimi.common.adb.AdbClient;

/**
 * 车机端独立 ADB 密钥：私钥只存 app 私有 SharedPreferences，不进日志、不导出。
 * 一次授权后持久复用；卸载/清数据才会重新弹授权框。
 */
public final class LocalAdbKeys implements AdbClient.KeyProvider {

    private static final String PREFS = "feimi_gamepad_adb";
    private static final String K_PRIV = "priv_b64";
    private static final String K_PUB = "pub_b64";

    private final SharedPreferences sp;
    private volatile Runnable authPrompt;

    public LocalAdbKeys(Context ctx) {
        this.sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public void setAuthPrompt(Runnable r) {
        this.authPrompt = r;
    }

    public synchronized byte[] loadPrivate() {
        return decode(sp.getString(K_PRIV, null));
    }

    public synchronized byte[] loadPublic() {
        return decode(sp.getString(K_PUB, null));
    }

    public synchronized void save(byte[] priv, byte[] pub) {
        sp.edit()
                .putString(K_PRIV, Base64.encodeToString(priv, Base64.NO_WRAP))
                .putString(K_PUB, Base64.encodeToString(pub, Base64.NO_WRAP))
                .apply();
    }

    public void onAuthRequested() {
        Runnable r = authPrompt;
        if (r != null) r.run();
    }

    public synchronized void clear() {
        sp.edit().remove(K_PRIV).remove(K_PUB).apply();
    }

    private static byte[] decode(String s) {
        if (s == null || s.length() == 0) return null;
        try {
            return Base64.decode(s, Base64.NO_WRAP);
        } catch (Throwable t) {
            return null;
        }
    }
}
