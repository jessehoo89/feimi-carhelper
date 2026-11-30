package com.feimi.car;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 车机端本地偏好：目前只有「万物全屏」悬浮球开关。
 */
public final class CarPrefs {

    private static final String PREF = "feimi_car";
    private static final String K_BALL = "ball_enabled";

    private CarPrefs() {
    }

    /** 「万物全屏」悬浮球是否常驻（默认关闭）。 */
    public static boolean ballEnabled(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getBoolean(K_BALL, false);
    }

    public static void setBallEnabled(Context c, boolean b) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putBoolean(K_BALL, b).apply();
    }
}
