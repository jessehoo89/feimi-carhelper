package com.feimi.car;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.feimi.car.gamepad.AndroidPrefs;
import com.feimi.car.gamepad.GamepadConfig;
import com.feimi.car.gamepad.GamepadService;
import com.feimi.car.gamepad.GamepadStatus;
import com.feimi.car.gamepad.PadDevice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 车机端多手柄配置页：开关、目标 App 多选、P1/P2 槽位/交换、第 3 柄未分配提示、诊断日志。
 * 全部代码构建 UI；不导出、不新增危险权限；Activity 退出不停止服务。
 */
public final class GamepadActivity extends Activity {

    private static final float S = 2f;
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
    private static final int C_AMBER = 0xFFF5A524;
    private static final int C_RED = 0xFFEF4444;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private GamepadConfig config;
    private ToggleView toggle;
    private TextView banner;
    private TextView targetText;
    private TextView p1Text;
    private TextView p2Text;
    private TextView unassignedText;
    private LinearLayout unassignedBox;
    private TextView diag;
    private TextView logTail;
    private volatile boolean resumed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Geely.bypassHiddenApi();
        config = new GamepadConfig(new AndroidPrefs(this));
        setContentView(buildUi());
        refresh();
    }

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

    private Button action(String label, int color, final Runnable r) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f * S);
        b.setTextColor(color);
        b.setBackground(bgStroke(C_CHIP, 10, C_LINE));
        b.setPadding(dp(14), 0, dp(14), 0);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setLayoutParams(new LinearLayout.LayoutParams(0, dp(40), 1f));
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { r.run(); }
        });
        return b;
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(C_BG);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(16), dp(20), dp(16));
        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        Button back = action("‹ 返回", C_SUB, new Runnable() {
            public void run() { finish(); }
        });
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(88), dp(38)));
        head.addView(back);
        head.addView(dp(12) == 0 ? new View(this) : hgap(12));
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        titleCol.addView(text("多手柄接入", 19f, C_TITLE, true));
        TextView sub = text("2 个玩家槽位 · 仅目标 App 前台时注入 · 默认关闭", 10.5f, C_SUB, false);
        sub.setPadding(0, dp(4), 0, 0);
        titleCol.addView(sub);
        head.addView(titleCol);
        banner = text("未启用", 11f, C_SUB, false);
        banner.setGravity(Gravity.CENTER);
        banner.setPadding(dp(11), dp(6), dp(11), dp(6));
        banner.setBackground(bgStroke(C_BG2, 20, C_LINE));
        head.addView(banner);
        root.addView(head);
        root.addView(gap(14));

        // ---- 开关
        LinearLayout c1 = card();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(text("启用多手柄接入", 15f, C_TITLE, true));
        TextView note = text("打开后本机 App 会连接 127.0.0.1 的 adbd（首次需在车机屏点“允许/始终允许”），"
                + "只用于读取实体手柄与创建虚拟手柄；不使用 root、不改系统。", 10f, C_SUB, false);
        note.setPadding(0, dp(5), dp(14), 0);
        note.setLineSpacing(dp(2), 1f);
        col.addView(note);
        row.addView(col);
        toggle = new ToggleView(this, S);
        toggle.setLayoutParams(new LinearLayout.LayoutParams(dp(52), dp(30)));
        toggle.setChecked(config.enabled(), false);
        toggle.setOnChanged(new ToggleView.OnChanged() {
            public void onChanged(boolean checked) {
                onToggle(checked);
            }
        });
        row.addView(toggle);
        c1.addView(row);
        root.addView(c1);
        root.addView(gap(12));

        // ---- 目标应用
        LinearLayout c2 = card();
        c2.addView(text("目标应用（必须选择，否则不会注入）", 13f, C_TITLE, true));
        targetText = text("未选择", 10.5f, C_SUB, false);
        targetText.setPadding(0, dp(6), 0, dp(8));
        targetText.setLineSpacing(dp(2), 1f);
        c2.addView(targetText);
        LinearLayout trow = new LinearLayout(this);
        trow.setOrientation(LinearLayout.HORIZONTAL);
        trow.addView(action("选择目标应用", C_TEXT, new Runnable() {
            public void run() { pickTargets(); }
        }));
        trow.addView(hgap(8));
        trow.addView(action("重新发现手柄", C_TEXT, new Runnable() {
            public void run() {
                GamepadService.command(GamepadActivity.this, GamepadService.ACTION_RESCAN);
                toast("已请求重新扫描");
            }
        }));
        c2.addView(trow);
        root.addView(c2);
        root.addView(gap(12));

        // ---- 槽位
        LinearLayout c3 = card();
        c3.addView(text("玩家槽位（最多 2 名）", 13f, C_TITLE, true));
        p1Text = text("P1：未分配", 11f, C_TEXT, false);
        p1Text.setPadding(0, dp(7), 0, dp(4));
        p2Text = text("P2：未分配", 11f, C_TEXT, false);
        p2Text.setPadding(0, dp(4), 0, dp(4));
        unassignedText = text("第 3 把起显示“未分配”，不会创建第 3 个虚拟手柄。", 10f, C_DIM, false);
        unassignedText.setPadding(0, dp(4), 0, dp(4));
        c3.addView(p1Text);
        c3.addView(p2Text);
        c3.addView(unassignedText);
        unassignedBox = new LinearLayout(this);
        unassignedBox.setOrientation(LinearLayout.VERTICAL);
        c3.addView(unassignedBox);
        LinearLayout srow = new LinearLayout(this);
        srow.setOrientation(LinearLayout.HORIZONTAL);
        srow.addView(action("交换 P1/P2", C_TEXT, new Runnable() {
            public void run() {
                GamepadService.command(GamepadActivity.this, GamepadService.ACTION_SWAP);
                toast("已交换：两路释放后按新映射重建");
            }
        }));
        srow.addView(hgap(8));
        srow.addView(action("清空 P1 映射", C_SUB, new Runnable() {
            public void run() { GamepadService.clearSlot(GamepadActivity.this, 1); }
        }));
        srow.addView(hgap(8));
        srow.addView(action("清空 P2 映射", C_SUB, new Runnable() {
            public void run() { GamepadService.clearSlot(GamepadActivity.this, 2); }
        }));
        c3.addView(srow);
        root.addView(c3);
        root.addView(gap(12));

        // ---- 诊断
        LinearLayout c4 = card();
        c4.addView(text("诊断（可长按选择文本）", 13f, C_TITLE, true));
        diag = text("服务未运行", 9f, C_TEXT, false);
        diag.setTypeface(Typeface.MONOSPACE);
        diag.setTextIsSelectable(true);
        diag.setPadding(0, dp(8), 0, 0);
        diag.setLineSpacing(dp(2), 1f);
        c4.addView(diag);
        root.addView(c4);
        root.addView(gap(12));

        LinearLayout c5 = card();
        c5.addView(text("最近日志", 13f, C_TITLE, true));
        logTail = text("—", 8.5f, C_DIM, false);
        logTail.setTypeface(Typeface.MONOSPACE);
        logTail.setTextIsSelectable(true);
        logTail.setPadding(0, dp(7), 0, 0);
        c5.addView(logTail);
        root.addView(c5);

        return scroll;
    }

    private View hgap(int w) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(w), 1));
        return v;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        c.setBackground(bgStroke(C_CARD, 14, C_LINE));
        return c;
    }

    private Button miniButton(String label, final Runnable r) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f * S);
        b.setTextColor(C_TEXT);
        b.setBackground(bgStroke(C_CHIP, 8, C_LINE));
        b.setPadding(dp(8), 0, dp(8), 0);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(58), dp(34)));
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { r.run(); }
        });
        return b;
    }

    private void onToggle(boolean checked) {
        if (checked && !noticeAck()) {
            new AlertDialog.Builder(this)
                    .setTitle("启用多手柄接入？")
                    .setMessage("将连接本机 adbd（127.0.0.1:5555/5556），首次需要在车机屏点“允许/始终允许”。\n\n"
                            + "用途：读取实体手柄事件、创建虚拟手柄；只在目标 App 前台时注入。不使用 root，不修改系统。")
                    .setPositiveButton("允许并启用", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            setNoticeAck();
                            config.setEnabled(true);
                            GamepadService.start(GamepadActivity.this);
                            ui.postDelayed(new Runnable() { public void run() { refresh(); } }, 400);
                        }
                    })
                    .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            toggle.setChecked(false, false);
                        }
                    })
                    .show();
            return;
        }
        config.setEnabled(checked);
        if (checked) GamepadService.start(this);
        else GamepadService.stop(this);
        ui.postDelayed(new Runnable() { public void run() { refresh(); } }, 400);
    }

    private void pickTargets() {
        final List<String> pkgs = new ArrayList<String>();
        final List<String> labels = new ArrayList<String>();
        try {
            PackageManager pm = getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> ris = pm.queryIntentActivities(main, 0);
            for (ResolveInfo ri : ris) {
                if (ri == null || ri.activityInfo == null) continue;
                String p = ri.activityInfo.packageName;
                if (p == null || p.equals(getPackageName())) continue;
                if (pkgs.contains(p)) continue;
                pkgs.add(p);
                labels.add(String.valueOf(ri.loadLabel(pm)) + "\n" + p);
            }
            Collections.sort(labels, new Comparator<String>() {
                public int compare(String a, String b) { return a.compareTo(b); }
            });
            // labels 排序后 pkgs 顺序会错位：重新按 package 取 label 并成对排序
            final List<String[]> pairs = new ArrayList<String[]>();
            for (String p : pkgs) {
                String label;
                try { label = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(p, 0))); }
                catch (Throwable t) { label = p; }
                pairs.add(new String[]{p, label + "\n" + p});
            }
            Collections.sort(pairs, new Comparator<String[]>() {
                public int compare(String[] a, String[] b) { return a[1].compareTo(b[1]); }
            });
            pkgs.clear();
            labels.clear();
            for (String[] pr : pairs) { pkgs.add(pr[0]); labels.add(pr[1]); }
            Set<String> cur = config.targets();
            final boolean[] checked = new boolean[pkgs.size()];
            for (int i = 0; i < pkgs.size(); i++) checked[i] = cur.contains(pkgs.get(i));
            new AlertDialog.Builder(this)
                    .setTitle("选择目标应用（可多选）")
                    .setMultiChoiceItems(labels.toArray(new String[0]), checked,
                            new DialogInterface.OnMultiChoiceClickListener() {
                                public void onClick(DialogInterface d, int which, boolean isChecked) {
                                    checked[which] = isChecked;
                                }
                            })
                    .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            LinkedHashSet<String> set = new LinkedHashSet<String>();
                            for (int i = 0; i < pkgs.size(); i++) if (checked[i]) set.add(pkgs.get(i));
                            GamepadService.setTargets(GamepadActivity.this, set);
                            ui.postDelayed(new Runnable() { public void run() { refresh(); } }, 500);
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
        } catch (Throwable t) {
            toast("读取应用列表失败: " + t);
        }
    }

    private SharedPreferences noticePrefs() {
        return getSharedPreferences("feimi_gamepad", MODE_PRIVATE);
    }

    private boolean noticeAck() {
        return noticePrefs().getBoolean("gp_notice_ack", false);
    }

    private void setNoticeAck() {
        noticePrefs().edit().putBoolean("gp_notice_ack", true).apply();
    }

    private void refresh() {
        config.load();
        GamepadStatus st = GamepadService.status();
        boolean on = config.enabled() || (st != null && st.enabled);
        if (toggle.isChecked() != on) toggle.setChecked(on, false);
        if (st == null) {
            banner.setText(on ? "服务未运行" : "未启用");
            banner.setTextColor(on ? C_AMBER : C_SUB);
            targetText.setText(config.targets().isEmpty() ? "未选择（详细状态需服务运行）" : config.targets().toString());
            p1Text.setText("P1：等待服务");
            p2Text.setText("P2：等待服务");
            unassignedText.setText("服务未运行；开启后自动扫描。");
            diag.setText("开关=" + (on ? "开" : "关") + "  目标=" + config.targets()
                    + "\n本机 ADB 与 helper 状态需要服务运行后显示。");
            logTail.setText("—");
            return;
        }
        banner.setText(st.bannerText());
        banner.setTextColor(statusColor(st.state));
        targetText.setText(st.targets.isEmpty() ? "未选择 —— 当前不会创建任何虚拟手柄（fail-closed）"
                : st.targets.toString() + "\n顶层: " + (st.topPkg.length() == 0 ? "无法判定" : st.topPkg)
                + "  门控: " + st.gateState);
        p1Text.setText(st.slots.size() > 0 ? st.slots.get(0).cardText() : "P1：未分配");
        p2Text.setText(st.slots.size() > 1 ? st.slots.get(1).cardText() : "P2：未分配");
        p1Text.setTextColor(st.slots.size() > 0 && st.slots.get(0).degraded ? C_AMBER : C_TEXT);
        p2Text.setTextColor(st.slots.size() > 1 && st.slots.get(1).degraded ? C_AMBER : C_TEXT);
        unassignedText.setText(st.unassigned.isEmpty()
                ? "第 3 把起显示“未分配”，不会创建第 3 个虚拟手柄。"
                : "未分配（可手动指定到 P1/P2）：");
        if (unassignedBox != null) {
            unassignedBox.removeAllViews();
            for (final PadDevice d : st.unassignedDevices) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                TextView label = text(d.label() + " · " + d.shortPath()
                        + (d.ambiguous ? "（同型号）" : ""), 9.5f, C_DIM, false);
                label.setLayoutParams(new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(label);
                row.addView(miniButton("→P1", new Runnable() {
                    public void run() { GamepadService.assignDevice(GamepadActivity.this, 1, d.path); }
                }));
                row.addView(hgap(6));
                row.addView(miniButton("→P2", new Runnable() {
                    public void run() { GamepadService.assignDevice(GamepadActivity.this, 2, d.path); }
                }));
                unassignedBox.addView(row);
            }
        }
        diag.setText(st.diagnosticText());
        logTail.setText(st.logTail);
    }

    private int statusColor(String state) {
        if ("RUNNING".equals(state)) return C_ACCENT;
        if ("SUSPENDED".equals(state) || "TARGET_LOST".equals(state) || "ARMED".equals(state)) return C_AMBER;
        if ("ERROR".equals(state) || "AUTH_FAILED".equals(state) || "PAD_DEGRADED".equals(state)) return C_RED;
        return C_SUB;
    }

    private void toast(String s) {
        try { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) { }
    }

    private final Runnable poll = new Runnable() {
        public void run() {
            if (!resumed) return;
            refresh();
            ui.postDelayed(this, 1000L);
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        refresh();
        ui.removeCallbacks(poll);
        ui.postDelayed(poll, 1000L);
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
        super.onDestroy();
    }
}
