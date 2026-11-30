package gamepadtest;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 极简断言 + summary.json（测试计划 §6.3 必填字段的最小集）。 */
public final class TestHarness {
    public final String id;
    public final String layer;
    public final List<String> failed = new ArrayList<String>();
    public int checks = 0;
    public int failures = 0;
    private long t0 = System.currentTimeMillis();

    public TestHarness(String id, String layer) {
        this.id = id;
        this.layer = layer;
    }

    public void section(String name) {
        System.out.println("\n-- " + name + " --");
    }

    public boolean check(String name, boolean ok) {
        checks++;
        if (!ok) {
            failures++;
            failed.add(name);
        }
        System.out.println((ok ? "  ✅ " : "  ❌ ") + name);
        return ok;
    }

    public boolean check(String name, boolean ok, String detail) {
        boolean r = check(name + (detail == null ? "" : " [" + detail + "]"), ok);
        return r;
    }

    public int finish(String artifactDir, String extraJson) {
        long ms = System.currentTimeMillis() - t0;
        System.out.println("\n[" + id + "] " + (failures == 0 ? "PASS" : "FAIL")
                + " checks=" + checks + " failures=" + failures + " duration_ms=" + ms);
        if (artifactDir != null) {
            try {
                writeSummary(artifactDir, extraJson, ms);
            } catch (IOException e) {
                System.out.println("summary 写入失败: " + e);
            }
        }
        return failures == 0 ? 0 : 1;
    }

    private void writeSummary(String dir, String extraJson, long ms) throws IOException {
        File d = new File(dir);
        if (!d.exists()) d.mkdirs();
        StringBuilder sb = new StringBuilder();
        sb.append("{\n  \"id\": \"").append(esc(id)).append("\",\n")
                .append("  \"layer\": \"").append(esc(layer)).append("\",\n")
                .append("  \"pass\": ").append(failures == 0).append(",\n")
                .append("  \"assertions\": ").append(checks).append(",\n")
                .append("  \"failed\": [");
        for (int i = 0; i < failed.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append('"').append(esc(failed.get(i))).append('"');
        }
        sb.append("],\n  \"duration_ms\": ").append(ms);
        if (extraJson != null && extraJson.length() > 0) sb.append(",\n  ").append(extraJson);
        sb.append("\n}\n");
        FileOutputStream out = new FileOutputStream(new File(d, "summary.json"));
        try {
            out.write(sb.toString().getBytes("UTF-8"));
        } finally {
            out.close();
        }
    }

    public static String esc(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ");
    }
}
