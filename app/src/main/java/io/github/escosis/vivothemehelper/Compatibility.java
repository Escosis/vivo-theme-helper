package io.github.escosis.vivothemehelper;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Descriptive only: never blocks installation, every feature still binds its own exact ABI. */
final class Compatibility {
    private Compatibility() {}

    /** Empty when the exact bound build is detected, otherwise a short human description. Never fatal. */
    static String verify(Context context, boolean allowCache) throws Exception {
        PackageInfo info = context.getPackageManager().getPackageInfo(ModuleInfo.TARGET_PACKAGE, 0);
        if (!ModuleInfo.TARGET_VERSION.equals(info.versionName) || info.getLongVersionCode() != ModuleInfo.TARGET_CODE)
            return "宿主 " + info.versionName + " / " + info.getLongVersionCode()
                    + " 不在绑定表（" + ModuleInfo.TARGET_VERSION + " / " + ModuleInfo.TARGET_CODE
                    + "）内，按各功能方法签名单独探测";
        if (info.applicationInfo == null || info.applicationInfo.sourceDir == null)
            return "无法定位 vivo主题安装包";
        File apk = new File(info.applicationInfo.sourceDir);
        String directory = directoryIdentity(apk);
        SharedPreferences cache = context.getSharedPreferences("dsh_v24_compat", Context.MODE_PRIVATE);
        String key = ModuleInfo.RELEASE + ":" + directory;
        if (allowCache && key.equals(cache.getString("verified", ""))) return "";
        String failure = verifyArchive(apk);
        if (failure.length() == 0 && allowCache) cache.edit().putString("verified", key).apply();
        return failure;
    }

    /** Cache key only: never a verdict. A differing dex simply produces a different key. */
    static String directoryIdentity(File apk) throws Exception {
        StringBuilder result = new StringBuilder(apk.getCanonicalPath())
                .append(':').append(apk.length()).append(':').append(apk.lastModified());
        try (ZipFile zip = new ZipFile(apk)) {
            for (String name : ModuleInfo.DEX_NAMES) {
                ZipEntry entry = zip.getEntry(name);
                if (entry != null) result.append(':').append(entry.getName()).append(':')
                        .append(entry.getSize()).append(':').append(entry.getCrc());
            }
        }
        return hex(MessageDigest.getInstance("SHA-256").digest(result.toString().getBytes(StandardCharsets.UTF_8)));
    }

    /** Empty for the exact bound build; a description otherwise. Callers must not treat it as a gate. */
    static String verifyArchive(File apk) throws Exception {
        try (ZipFile zip = new ZipFile(apk)) {
            byte[] buffer = new byte[65536];
            for (int i = 0; i < ModuleInfo.DEX_NAMES.length; i++) {
                ZipEntry entry = zip.getEntry(ModuleInfo.DEX_NAMES[i]);
                if (entry == null) return "缺少 " + ModuleInfo.DEX_NAMES[i] + "（按各功能方法签名单独探测）";
                if (entry.getSize() != ModuleInfo.DEX_SIZES[i])
                    return ModuleInfo.DEX_NAMES[i] + " 长度与绑定表不同（按各功能方法签名单独探测）";
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                long read = 0;
                try (InputStream input = zip.getInputStream(entry)) {
                    int n;
                    while ((n = input.read(buffer)) != -1) {
                        if (n == 0) continue;
                        read += n;
                        if (read > ModuleInfo.DEX_SIZES[i]) return ModuleInfo.DEX_NAMES[i] + " 长度超出绑定值";
                        digest.update(buffer, 0, n);
                    }
                }
                if (read != ModuleInfo.DEX_SIZES[i] || !ModuleInfo.DEX_SHA256[i].equals(hex(digest.digest())))
                    return ModuleInfo.DEX_NAMES[i] + " 哈希与绑定表不同（按各功能方法签名单独探测）";
            }
        }
        return "";
    }

    private static boolean isDex(String name) { return name.matches("classes(?:[0-9]+)?\\.dex"); }
    private static String hex(byte[] value) {
        StringBuilder out = new StringBuilder(value.length * 2);
        for (byte b : value) out.append(Character.forDigit((b >>> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        return out.toString();
    }
}
