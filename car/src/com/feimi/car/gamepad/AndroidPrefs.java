package com.feimi.car.gamepad;

import android.content.Context;
import android.content.SharedPreferences;

/** GamepadConfig 的 SharedPreferences 适配（生产用；纯逻辑类本身不依赖 Android）。 */
public final class AndroidPrefs implements GamepadConfig.Prefs {
    private final SharedPreferences sp;

    public AndroidPrefs(Context ctx) {
        this.sp = ctx.getSharedPreferences("feimi_gamepad", Context.MODE_PRIVATE);
    }

    public String getString(String key, String def) { return sp.getString(key, def); }

    public boolean getBoolean(String key, boolean def) { return sp.getBoolean(key, def); }

    public int getInt(String key, int def) { return sp.getInt(key, def); }

    public void putString(String key, String value) { sp.edit().putString(key, value).apply(); }

    public void putBoolean(String key, boolean value) { sp.edit().putBoolean(key, value).apply(); }

    public void putInt(String key, int value) { sp.edit().putInt(key, value).apply(); }
}
