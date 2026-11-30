package com.feimi.car;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

import com.feimi.car.gamepad.AndroidPrefs;
import com.feimi.car.gamepad.GamepadConfig;
import com.feimi.car.gamepad.GamepadService;

/**
 * 开机自启：按用户偏好恢复多手柄与全屏悬浮球。
 *
 * 两项都默认关闭，只有用户显式打开过才会在开机后拉起。
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String a = intent == null ? "null" : String.valueOf(intent.getAction());
        U.log("BootReceiver: " + a);
        try {
            // 多手柄默认关闭：只有用户显式开过才自启；开机不改变原行为
            if (new GamepadConfig(new AndroidPrefs(context)).enabled()) {
                GamepadService.start(context);
                U.log("多手柄偏好为开，已自启");
            }
            // 悬浮球默认不启用：只有用户打开过（偏好为 true）才自启
            if (CarPrefs.ballEnabled(context)) {
                if (Build.VERSION.SDK_INT < 23
                        || Settings.canDrawOverlays(context)) {
                    context.startService(new Intent(context, FullscreenService.class));
                    U.log("悬浮球偏好为开，已自启");
                } else {
                    U.log("悬浮球偏好为开，但悬浮窗权限没了，不拉起");
                }
            }
        } catch (Throwable t) {
            U.log("开机自启失败: " + t);
        }
    }
}
