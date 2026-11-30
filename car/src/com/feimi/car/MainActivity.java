package com.feimi.car;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.feimi.car.gamepad.AndroidPrefs;
import com.feimi.car.gamepad.GamepadConfig;
import com.feimi.car.gamepad.GamepadService;
import com.feimi.car.gamepad.GamepadStatus;

/**
 * 飞谧车机助手 · 车机端控制台。
 *
 * 三块主功能：
 *   1) 万物全屏（默认关闭）—— 悬浮球把当前页面搬到全屏区（系统限制：不支持的 App 会自动回滚）；
 *   2) 手机上传安装（实验）—— 本地网页服务接收 APK 后走系统安装流程；
 *   3) 多手柄接入（2.1.0 实验，默认关闭）—— 入口在底部状态条，点击进入独立配置页。
 *
 * UI 全部代码构建：车机工程没有 AndroidX / Material，用自绘卡片 + 自绘开关保证观感统一。
 * 画布 2560×1600（density=160，1dp=1px），所以尺寸基准再乘 S=2 —— 视觉上等于在 1280×800 上设计。
 */
public class MainActivity extends Activity {

    /** 画布缩放：density=160 的 2560×1600 屏，按 2× 出图才符合正常观感 */
    private static final float S = 2f;

    // ------------------------------------------------------------------ 配色
    private static final int C_BG = 0xFF080B0F;
    private static final int C_BG2 = 0xFF0C1116;
    private static final int C_CARD = 0xFF11171E;
    private static final int C_CHIP = 0xFF0B1015;
    private static final int C_LINE = 0xFF1E2833;
    private static final int C_TITLE = 0xFFF2F5F8;
    private static final int C_TEXT = 0xFFC7D1DB;
    private static final int C_SUB = 0xFF7B8794;
    private static final int C_DIM = 0xFF54606C;
    private static final int C_ACCENT = 0xFF34D399;
    private static final int C_BLUE = 0xFF3B82F6;
    private static final int C_AMBER = 0xFFF5A524;
    private static final int C_RED = 0xFFEF4444;

    private final Handler ui = new Handler(Looper.getMainLooper());

    // 全屏
    private TextView fullStatus;
    private TextView pillBall;
    private TextView pillPad;
    private ToggleView ballToggle;

    // 上传
    private TextView upUrl;
    private TextView upStatus;
    private UploadServer uploadServer;
    private String uploadToken = "";

    // 底部
    private TextView msg;

    private volatile boolean resumed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);   // 不要系统 ActionBar
        Geely.bypassHiddenApi();
        setContentView(buildUi());

        // 多手柄默认关闭；只有用户开过（偏好为 true）才在进应用时拉起
        if (new GamepadConfig(new AndroidPrefs(this)).enabled()) {
            GamepadService.start(this);
        }
        // 悬浮球默认不启用（偏好）；关着的时候顺手清掉上次可能残留的悬浮球
        if (CarPrefs.ballEnabled(this)) {
            if (canOverlay()) {
                startService(new Intent(this, FullscreenService.class));
            }
        } else {
            try {
                stopService(new Intent(this, FullscreenService.class));
            } catch (Throwable ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ 尺寸 / 绘制小工具

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density * S + 0.5f);
    }

    private GradientDrawable bg(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    private GradientDrawable bgStroke(int color, float radius, int stroke) {
        GradientDrawable d = bg(color, radius);
        d.setStroke(dp(1), stroke);
        return d;
    }

    private TextView text(String s, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size * S);
        t.setTextColor(color);
        if (bold) t.setTypeface(t.getTypeface(), Typeface.BOLD);
        return t;
    }

    private View gap(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }

    private View hgap(int w) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(w), 1));
        return v;
    }

    /** 弹性占位（把后面的内容推到右边）。 */
    private View flex() {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        return v;
    }

    private View divider() {
        View v = new View(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        lp.topMargin = dp(12);
        lp.bottomMargin = dp(12);
        v.setLayoutParams(lp);
        v.setBackgroundColor(C_LINE);
        return v;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout card() {
        LinearLayout c = column();
        c.setBackground(bg(C_CARD, 16));
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        return c;
    }

    private Button action(String label, int bgColor, int textColor, boolean bold, final Runnable r) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f * S);
        b.setTextColor(textColor);
        if (bold) b.setTypeface(b.getTypeface(), Typeface.BOLD);
        b.setBackground(bg(bgColor, 10));
        b.setPadding(dp(4), 0, dp(4), 0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                r.run();
            }
        });
        b.setLayoutParams(new LinearLayout.LayoutParams(0, dp(38), 1f));
        return b;
    }

    private Button outline(String label, int color, final Runnable r) {
        Button b = action(label, C_CHIP, color, false, r);
        b.setBackground(bgStroke(C_CHIP, 10, C_LINE));
        return b;
    }

    private TextView pill(TextView out, String s) {
        out.setText(s);
        out.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f * S);
        out.setTextColor(C_SUB);
        out.setGravity(Gravity.CENTER);
        out.setPadding(dp(11), dp(6), dp(11), dp(6));
        out.setBackground(bgStroke(C_BG2, 20, C_LINE));
        return out;
    }

    // ------------------------------------------------------------------ 界面

    private View buildUi() {
        LinearLayout root = column();
        root.setBackgroundColor(C_BG);
        root.setPadding(dp(20), dp(14), dp(20), dp(12));

        root.addView(header());
        root.addView(gap(12));

        // 两栏：左 = 万物全屏，右 = 手机上传安装
        LinearLayout cols = row();
        cols.setGravity(Gravity.TOP);
        root.addView(cols, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout left = column();
        left.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1.05f));
        left.addView(fullscreenCard(), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));

        LinearLayout right = column();
        right.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 0.95f));
        right.addView(uploadCard(), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));

        cols.addView(left);
        cols.addView(hgap(14));
        cols.addView(right);

        root.addView(footer());
        return root;
    }

    private View header() {
        LinearLayout h = row();
        h.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(50)));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_app);
        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        icon.setBackground(bg(C_CARD, 12));
        icon.setClipToOutline(true);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(42), dp(42)));
        h.addView(icon);
        h.addView(hgap(12));

        LinearLayout titleCol = column();
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        titleCol.addView(text("飞谧车机助手", 19f, C_TITLE, true));
        TextView s = text("万物全屏 · 上传安装 · 多手柄", 11f, C_SUB, false);
        s.setPadding(0, dp(3), 0, 0);
        titleCol.addView(s);
        h.addView(titleCol);

        pillBall = new TextView(this);
        pill(pillBall, "悬浮球：—");
        h.addView(pillBall);
        return h;
    }

    // ---------------------------------------------------------------- 万物全屏卡片

    private View fullscreenCard() {
        LinearLayout c = card();

        LinearLayout head = row();
        LinearLayout titleCol = column();
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout nameRow = row();
        View dot = new View(this);
        dot.setBackground(bg(C_BLUE, 3));
        dot.setLayoutParams(new LinearLayout.LayoutParams(dp(6), dp(6)));
        nameRow.addView(dot);
        nameRow.addView(hgap(8));
        nameRow.addView(text("万物全屏", 15.5f, C_TITLE, true));
        titleCol.addView(nameRow);

        TextView sub = text("在任何 App 里点屏幕边缘的圆球，把那个 App 搬到全屏区；再点一次还原。", 10.5f, C_SUB, false);
        sub.setPadding(0, dp(6), dp(12), 0);
        sub.setLineSpacing(dp(2), 1f);
        titleCol.addView(sub);
        head.addView(titleCol);

        ballToggle = new ToggleView(this, S);
        ballToggle.setChecked(CarPrefs.ballEnabled(this), false);
        ballToggle.setOnChanged(new ToggleView.OnChanged() {
            @Override
            public void onChanged(boolean checked) {
                setBallEnabled(checked);
            }
        });
        head.addView(ballToggle);
        c.addView(head);

        c.addView(divider());

        fullStatus = text("检查中…", 11f, C_TEXT, false);
        fullStatus.setLineSpacing(dp(4), 1f);
        c.addView(fullStatus);

        c.addView(gap(12));

        LinearLayout tip = column();
        tip.setBackground(bg(C_CHIP, 10));
        tip.setPadding(dp(12), dp(9), dp(12), dp(10));
        TextView tipText = text("悬浮球会一直浮在屏幕上，默认关闭；开关状态会记住，重启车机后按这个偏好恢复。\n"
                + "桌面 / 系统界面不能搬；不受支持的应用搬过去后会在 800ms 内自动回滚。", 9.5f, C_DIM, false);
        tipText.setLineSpacing(dp(3), 1f);
        tip.addView(tipText);
        c.addView(tip);

        c.addView(flex());
        c.addView(gap(8));

        LinearLayout b1 = row();
        b1.addView(action("授权悬浮窗", C_BLUE, 0xFFFFFFFF, true, new Runnable() {
            public void run() {
                askOverlay();
            }
        }));
        b1.addView(hgap(8));
        b1.addView(outline("退出全屏 / 还原", C_TEXT, new Runnable() {
            public void run() {
                exitFullscreen();
            }
        }));
        c.addView(b1);
        return c;
    }

    // ---------------------------------------------------------------- 上传安装卡片

    private View uploadCard() {
        LinearLayout c = card();
        LinearLayout head = row();
        head.addView(text("手机上传安装", 15.5f, C_TITLE, true));
        head.addView(flex());
        head.addView(text("实验", 10.5f, C_AMBER, false));
        c.addView(head);

        TextView sub = text("手机连同一热点 → 浏览器打开网址 → 上传 APK → 车机走系统安装流程。", 10.5f, C_SUB, false);
        sub.setPadding(0, dp(6), 0, dp(8));
        sub.setLineSpacing(dp(2), 1f);
        c.addView(sub);

        upUrl = text("（点「启动上传」生成网址）", 12f, C_ACCENT, false);
        upUrl.setTextIsSelectable(true);
        upUrl.setBackground(bg(C_CHIP, 8));
        upUrl.setPadding(dp(10), dp(8), dp(10), dp(8));
        upUrl.setSingleLine(true);
        upUrl.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        c.addView(upUrl);

        upStatus = text("未启动。", 10f, C_DIM, false);
        upStatus.setPadding(0, dp(6), 0, 0);
        c.addView(upStatus);

        c.addView(flex());
        c.addView(gap(10));
        LinearLayout b = row();
        b.addView(action("启动上传", C_CHIP, C_TEXT, false, new Runnable() {
            public void run() {
                startUpload();
            }
        }));
        b.addView(hgap(8));
        b.addView(outline("停止", C_SUB, new Runnable() {
            public void run() {
                stopUpload();
            }
        }));
        c.addView(b);
        return c;
    }

    private View footer() {
        LinearLayout f = row();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(30));
        lp.topMargin = dp(8);
        f.setLayoutParams(lp);
        msg = text("就绪。", 10.5f, C_DIM, false);
        msg.setSingleLine(true);
        msg.setEllipsize(TextUtils.TruncateAt.END);
        msg.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        f.addView(msg);
        f.addView(hgap(8));
        pillPad = new TextView(this);
        pill(pillPad, "多手柄：—");
        pillPad.setClickable(true);
        pillPad.setFocusable(true);
        pillPad.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    startActivity(new Intent(MainActivity.this, GamepadActivity.class));
                } catch (Throwable t) {
                    toast("打开多手柄页失败: " + t);
                }
            }
        });
        f.addView(pillPad);
        return f;
    }

    // ------------------------------------------------------------------ 全屏动作

    private boolean canOverlay() {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
    }

    private void askOverlay() {
        say("正在打开悬浮窗权限设置…");
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) {
            say("无法打开设置页：" + t.getMessage());
        }
    }

    /** 悬浮球开关：写偏好 + 起停服务。关掉会先还原分屏。 */
    private void setBallEnabled(boolean on) {
        if (on && !canOverlay()) {
            CarPrefs.setBallEnabled(this, false);
            if (ballToggle != null) ballToggle.setChecked(false, false);
            say("需要先授予「显示在其他应用上层」权限，再来打开悬浮球。");
            askOverlay();
            return;
        }
        CarPrefs.setBallEnabled(this, on);
        if (on) {
            startService(new Intent(this, FullscreenService.class));
            say("悬浮球已开启：切到任意 App，点屏幕边缘的圆球即可全屏 / 还原。");
        } else {
            startService(new Intent(this, FullscreenService.class)
                    .setAction(FullscreenService.ACTION_EXIT));
            stopService(new Intent(this, FullscreenService.class));
            say("悬浮球已关闭（已还原分屏），重启车机后也不会自启。");
        }
        ui.postDelayed(new Runnable() {
            public void run() {
                refresh();
            }
        }, 800);
    }

    private void exitFullscreen() {
        startService(new Intent(this, FullscreenService.class)
                .setAction(FullscreenService.ACTION_EXIT));
        say("已下发还原。");
        ui.postDelayed(new Runnable() {
            public void run() {
                refresh();
            }
        }, 900);
    }

    // ------------------------------------------------------------------ 上传安装

    private String localIp() {
        try {
            java.util.Enumeration<java.net.NetworkInterface> es = java.net.NetworkInterface.getNetworkInterfaces();
            String best = null;
            while (es != null && es.hasMoreElements()) {
                java.net.NetworkInterface ni = es.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (java.net.InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    java.net.InetAddress a = ia.getAddress();
                    if (a instanceof java.net.Inet4Address) {
                        String ip = a.getHostAddress();
                        if (ip.startsWith("172.") || ip.startsWith("192.168.")) return ip;
                        if (best == null && !ip.startsWith("127.")) best = ip;
                    }
                }
            }
            return best == null ? "127.0.0.1" : best;
        } catch (Throwable t) {
            return "127.0.0.1";
        }
    }

    private String uploadUrlText() {
        return "http://" + localIp() + ":" + (uploadServer == null ? 8766 : uploadServer.port())
                + "/?token=" + uploadToken;
    }

    private void startUpload() {
        if (uploadServer != null && uploadServer.isRunning()) {
            say("上传服务已在运行：" + uploadUrlText());
            return;
        }
        uploadToken = randomToken();
        for (int port : new int[]{8766, 8767, 8768, 8769}) {
            try {
                uploadServer = new UploadServer(port, uploadToken, "飞谧车机助手 · 上传安装",
                        new UploadServer.Handler() {
                            public String onUpload(java.io.InputStream body, long len,
                                                   String name, boolean install) throws Exception {
                                return handleUpload(body, len, name, install);
                            }
                        });
                uploadServer.start();
                upUrl.setText(uploadUrlText());
                upStatus.setText("已启动，端口 " + port + "。");
                say("上传服务已启动：" + uploadUrlText());
                return;
            } catch (Throwable t) {
                U.log("端口 " + port + " 启动失败: " + t);
            }
        }
        upStatus.setText("启动失败：8766~8769 都被占用");
        say("上传服务启动失败：端口被占用");
    }

    private void stopUpload() {
        if (uploadServer != null) uploadServer.stop();
        upStatus.setText("已停止。");
        say("上传服务已停止");
    }

    private static String randomToken() {
        String chars = "abcdefghjkmnpqrstuvwxyz23456789";
        StringBuilder sb = new StringBuilder();
        java.util.Random r = new java.util.Random();
        for (int i = 0; i < 4; i++) sb.append(chars.charAt(r.nextInt(chars.length())));
        return sb.toString();
    }

    /** 收到手机上传：落盘 → 可选走 PackageInstaller 安装。 */
    private String handleUpload(java.io.InputStream body, long len, String name, boolean install) throws Exception {
        java.io.File dir = new java.io.File(getCacheDir(), "uploads");
        dir.mkdirs();
        String safe = name.replaceAll("[^A-Za-z0-9._-]", "_");
        final java.io.File f = new java.io.File(dir, System.currentTimeMillis() + "-" + safe);
        java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
        long total = 0;
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = body.read(buf)) > 0) {
                fos.write(buf, 0, n);
                total += n;
                if (len > 0 && total >= len) break;
            }
        } finally {
            try {
                fos.close();
            } catch (Exception ignored) {
            }
        }
        U.log("收到上传 " + name + " " + total + " 字节 → " + f);
        if (total <= 0) {
            upStatus.setText("收到空文件");
            return "没收到数据（0 字节）";
        }
        final String head = name + "（" + (total / 1048576) + " MB）";
        ui.post(new Runnable() {
            public void run() {
                upStatus.setText("已收到 " + head + "，正在提交安装…");
            }
        });
        if (!install) {
            upStatus.setText("已保存 " + head);
            return "已保存到车机：" + f.getAbsolutePath() + "\n大小 " + total + " 字节（未安装）";
        }
        String r = ApkInstaller.install(this, f);
        upStatus.setText(head + " → " + r);
        return r + "\n文件：" + f.getAbsolutePath() + "（" + total + " 字节）";
    }

    // ------------------------------------------------------------------ 状态刷新

    private void refresh() {
        new Thread(new Runnable() {
            public void run() {
                final boolean svcOk = Geely.svcBinder() != null;
                final String csd = Geely.topPkg(Geely.AREA_CSD);
                final String fullTop = Geely.topPkg(Geely.AREA_FULL);
                final boolean overlay = canOverlay();
                final boolean ballOn = CarPrefs.ballEnabled(MainActivity.this);
                final GamepadStatus padStatus = GamepadService.status();

                runOnUiThread(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;

                        pillBall.setText(!overlay ? "悬浮球 · 待授权"
                                : (ballOn ? "悬浮球 · 已开启" : "悬浮球 · 已关闭"));
                        pillBall.setTextColor(ballOn && overlay ? C_ACCENT : (overlay ? C_SUB : C_AMBER));

                        if (pillPad != null) {
                            if (padStatus == null) {
                                pillPad.setText("多手柄 · 关");
                                pillPad.setTextColor(C_SUB);
                            } else if ("RUNNING".equals(padStatus.state)) {
                                pillPad.setText("多手柄 · 运行中");
                                pillPad.setTextColor(C_ACCENT);
                            } else if ("SUSPENDED".equals(padStatus.state)
                                    || "TARGET_LOST".equals(padStatus.state)
                                    || "ARMED".equals(padStatus.state)) {
                                pillPad.setText("多手柄 · 等待");
                                pillPad.setTextColor(C_AMBER);
                            } else if ("ERROR".equals(padStatus.state)
                                    || "AUTH_FAILED".equals(padStatus.state)
                                    || "PAD_DEGRADED".equals(padStatus.state)) {
                                pillPad.setText("多手柄 · 异常");
                                pillPad.setTextColor(C_RED);
                            } else {
                                pillPad.setText("多手柄 · 关");
                                pillPad.setTextColor(C_SUB);
                            }
                        }

                        StringBuilder sb = new StringBuilder();
                        sb.append("悬浮窗权限：").append(overlay ? "已授予" : "未授予");
                        sb.append("　·　服务：").append(svcOk ? "正常" : "不可用");
                        sb.append("\n全屏状态：").append(FullscreenService.active
                                ? "全屏中 · " + FullscreenService.lastLabel : "未全屏");
                        sb.append("\n中控顶层：").append(nz(csd));
                        sb.append("\n全屏区顶层：").append(nz(fullTop));
                        fullStatus.setText(sb.toString());

                        if (ballToggle != null && ballToggle.isChecked() != ballOn) {
                            ballToggle.setChecked(ballOn, false);
                        }
                    }
                });
            }
        }, "ui-refresh").start();
    }

    private static String nz(String s) {
        return (s == null || s.length() == 0) ? "—" : s;
    }

    private void say(final String s) {
        ui.post(new Runnable() {
            public void run() {
                if (msg != null) msg.setText(s);
            }
        });
    }

    private void toast(String s) {
        try {
            Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    private final Runnable poll = new Runnable() {
        public void run() {
            if (!resumed) return;
            refresh();
            ui.postDelayed(this, 1500L);
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        refresh();
        ui.removeCallbacks(poll);
        ui.postDelayed(poll, 1500L);
    }

    @Override
    protected void onPause() {
        resumed = false;
        ui.removeCallbacks(poll);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (uploadServer != null) uploadServer.stop();
        super.onDestroy();
    }
}
