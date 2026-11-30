package com.feimi.car.gamepad;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** 从车机 APK assets 读取自研 helper；校验 ELF 魔数，防止把损坏/占位文件推到车机。 */
public final class AssetHelperProvider implements NativeBinDeployer.HelperProvider {
    private final Context ctx;
    private final String assetPath;

    public AssetHelperProvider(Context ctx) {
        this(ctx, "gamepad/arm64-v8a/feimi_uhid_pad");
    }

    public AssetHelperProvider(Context ctx, String assetPath) {
        this.ctx = ctx;
        this.assetPath = assetPath;
    }

    public String name() {
        return "feimi_uhid_pad";
    }

    public byte[] bytes() throws IOException {
        InputStream in = ctx.getAssets().open(assetPath);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            byte[] data = out.toByteArray();
            if (data.length < 4 || data[0] != 0x7F || data[1] != 'E' || data[2] != 'L' || data[3] != 'F') {
                throw new IOException("helper 资产不是 ELF: " + assetPath);
            }
            return data;
        } finally {
            try { in.close(); } catch (Throwable ignored) { }
        }
    }
}
