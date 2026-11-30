package com.feimi.car.gamepad;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.Process;

import com.feimi.car.GamepadActivity;
import com.feimi.car.R;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * 多手柄前台服务（exported=false）：持有引擎与独立 ADB 通道，30ms 投帧、300ms 状态机。
 * 不导出 Binder；UI 只读静态快照。默认关闭，只有用户显式开启或开机偏好为开才启动。
 */
public final class GamepadService extends Service {

    public static final String ACTION_ENABLE = "com.feimi.car.gamepad.ENABLE";
    public static final String ACTION_DISABLE = "com.feimi.car.gamepad.DISABLE";
    public static final String ACTION_RESCAN = "com.feimi.car.gamepad.RESCAN";
    public static final String ACTION_SWAP = "com.feimi.car.gamepad.SWAP";
    public static final String ACTION_SET_TARGETS = "com.feimi.car.gamepad.SET_TARGETS";
    public static final String ACTION_CLEAR_SLOT = "com.feimi.car.gamepad.CLEAR_SLOT";
    public static final String ACTION_ASSIGN_DEVICE = "com.feimi.car.gamepad.ASSIGN_DEVICE";
    public static final String EXTRA_SLOT = "slot";
    public static final String EXTRA_DEVICE_PATH = "device_path";
    public static final String EXTRA_TARGETS = "targets";
    private static final int NOTIF_ID = 1001;
    private static final String CHANNEL = "feimi_gamepad";

    private static volatile GamepadService instance;

    private GamepadConfig config;
    private GamepadLog log;
    private LocalAdbSession session;
    private GamepadEngine engine;
    private ScheduledExecutorService exec;
    private OwnerLockGate lockGate;
    private String token;
    private int tickCount;
    private String lastNotifText = "";

    public static GamepadStatus status() {
        GamepadService s = instance;
        return s == null || s.engine == null ? null : s.engine.snapshot();
    }

    public static void start(Context ctx) {
        Intent i = new Intent(ctx, GamepadService.class).setAction(ACTION_ENABLE);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    public static void stop(Context ctx) {
        ctx.startService(new Intent(ctx, GamepadService.class).setAction(ACTION_DISABLE));
    }

    public static void command(Context ctx, String action) {
        ctx.startService(new Intent(ctx, GamepadService.class).setAction(action));
    }

    public static void setTargets(Context ctx, Set<String> targets) {
        Intent i = new Intent(ctx, GamepadService.class).setAction(ACTION_SET_TARGETS);
        i.putStringArrayListExtra(EXTRA_TARGETS, new ArrayList<String>(targets));
        ctx.startService(i);
    }

    public static void clearSlot(Context ctx, int slot) {
        Intent i = new Intent(ctx, GamepadService.class).setAction(ACTION_CLEAR_SLOT).putExtra(EXTRA_SLOT, slot);
        ctx.startService(i);
    }

    public static void assignDevice(Context ctx, int slot, String eventPath) {
        Intent i = new Intent(ctx, GamepadService.class).setAction(ACTION_ASSIGN_DEVICE)
                .putExtra(EXTRA_SLOT, slot).putExtra(EXTRA_DEVICE_PATH, eventPath);
        ctx.startService(i);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        config = new GamepadConfig(new AndroidPrefs(this));
        log = new GamepadLog(200);
        token = randomToken();
        LocalAdbKeys keys = new LocalAdbKeys(this);
        keys.setAuthPrompt(new Runnable() {
            public void run() {
                log.add("等待车机屏 ADB 授权：请点“允许/始终允许”");
            }
        });
        session = new LocalAdbSession(keys, log);
        String baseDir = "/data/local/tmp/feimi-carhelper/u" + Process.myUid() + "/gamepad";
        // 跨用户空间全局锁：路径不能带 u<uid>；stale 30s，每 5s 续租/复查
        String lockPath = "/data/local/tmp/feimi-carhelper/owner.lock";
        TargetGate.Clock clock = new TargetGate.Clock() {
            public long nowMs() { return System.currentTimeMillis(); }
        };
        lockGate = new OwnerLockGate(
                new OwnerLock(new OwnerLeaseStore(session, log), lockPath, 30000),
                token, 5000, clock);

        GamepadEngine.Deps d = new GamepadEngine.Deps();
        d.config = config;
        d.log = log;
        d.gate = new TargetGate(new GeelyTopPkgSource(session, log), clock, 3000);
        d.discovery = new AndroidDiscovery(session, log);
        d.readers = session;
        d.writers = session;
        d.session = session;
        d.deployer = new NativeBinDeployer(new AssetHelperProvider(this), new ShellRemote(session), baseDir, log);
        d.clock = clock;
        d.lockGate = lockGate;
        d.abi = firstAbi();
        d.abiSupported = isArm64(d.abi);
        d.token = token;
        engine = new GamepadEngine(d);
        engine.start();

        exec = Executors.newScheduledThreadPool(2, new ThreadFactory() {
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "feimi-gamepad-tick");
                t.setDaemon(true);
                return t;
            }
        });
        // 30ms：只投状态帧（单 I/O worker 在 AdbStream 内，ticker 不碰 socket）
        exec.scheduleAtFixedRate(new Runnable() {
            public void run() {
                try {
                    engine.tickUhids();
                } catch (Throwable t) {
                    log.add("uhid tick 异常: " + LocalAdbSession.oneLine(t.toString()));
                }
            }
        }, 0, 30, TimeUnit.MILLISECONDS);
        // 300ms：状态机 + owner lock + 通知
        exec.scheduleAtFixedRate(new Runnable() {
            public void run() {
                try {
                    engine.tick();
                    if (tickCount % 4 == 0) updateNotification();
                } catch (Throwable t) {
                    log.add("engine tick 异常: " + LocalAdbSession.oneLine(t.toString()));
                }
            }
        }, 0, 300, TimeUnit.MILLISECONDS);
        log.add("GamepadService 已创建（uid=" + Process.myUid() + " abi=" + d.abi + "）");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ensureForeground();
        String action = intent == null ? ACTION_ENABLE : intent.getAction();
        log.add("onStartCommand: " + action);
        try {
            if (ACTION_DISABLE.equals(action)) {
                engine.setEnabled(false);
                engine.stop();
                stopForeground(true);
                stopSelf();
                return START_NOT_STICKY;
            }
            if (ACTION_SET_TARGETS.equals(action)) {
                ArrayList<String> list = intent.getStringArrayListExtra(EXTRA_TARGETS);
                LinkedHashSet<String> set = new LinkedHashSet<String>();
                if (list != null) set.addAll(list);
                engine.setTargets(set);
            } else if (ACTION_CLEAR_SLOT.equals(action)) {
                engine.clearMapping(intent.getIntExtra(EXTRA_SLOT, 0));
            } else if (ACTION_ASSIGN_DEVICE.equals(action)) {
                engine.assignDeviceToSlot(intent.getIntExtra(EXTRA_SLOT, 0),
                        intent.getStringExtra(EXTRA_DEVICE_PATH));
            } else if (ACTION_RESCAN.equals(action)) {
                engine.rescan();
            } else if (ACTION_SWAP.equals(action)) {
                engine.swapSlots();
            } else {
                engine.setEnabled(true);
                engine.start();
            }
        } catch (Throwable t) {
            log.add("命令处理失败: " + LocalAdbSession.oneLine(t.toString()));
        }
        updateNotification();
        return START_NOT_STICKY;
    }

    private void ensureForeground() {
        try {
            Notification n = buildNotification();
            startForeground(NOTIF_ID, n);
        } catch (Throwable t) {
            log.add("startForeground 失败: " + t);
        }
    }

    private void updateNotification() {
        try {
            Notification n = buildNotification();
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, n);
        } catch (Throwable ignored) {
        }
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "多手柄接入",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        GamepadStatus st = engine == null ? null : engine.snapshot();
        String text = st == null ? "正在启动" : st.bannerText();
        if (text.length() == 0) text = "运行中";
        lastNotifText = text;
        Intent open = new Intent(this, GamepadActivity.class);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) piFlags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent content = PendingIntent.getActivity(this, 0, open, piFlags);
        Intent stop = new Intent(this, GamepadService.class).setAction(ACTION_DISABLE);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop, piFlags);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CHANNEL);
        else b = new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_app)
                .setContentTitle("飞谧多手柄接入")
                .setContentText(text)
                .setContentIntent(content)
                .setOngoing(true)
                .addAction(0, "停止", stopPi);
        if (Build.VERSION.SDK_INT >= 16) b.setStyle(new Notification.BigTextStyle().bigText(text));
        return b.build();
    }

    @Override
    public void onDestroy() {
        log.add("GamepadService 销毁，开始清理虚拟柄与通道");
        try {
            if (exec != null) exec.shutdownNow();
            if (engine != null) engine.stop();
            if (session != null) session.closeAll();
        } catch (Throwable t) {
            log.add("销毁清理异常: " + t);
        }
        instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;   // 不导出 Binder
    }

    public static String firstAbi() {
        String[] abis = Build.SUPPORTED_ABIS;
        if (abis != null && abis.length > 0) return abis[0];
        return Build.CPU_ABI == null ? "unknown" : Build.CPU_ABI;
    }

    public static boolean isArm64(String abi) {
        String[] abis = Build.SUPPORTED_ABIS;
        if (abis != null) for (String a : abis) if ("arm64-v8a".equals(a)) return true;
        return "arm64-v8a".equals(abi);
    }

    private static String randomToken() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }
}
