package com.web2apk.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 由模板 APK 生成一个新的网站封装 APK：改清单、写配置、换图标、重签名。 */
public final class ApkFactory {

    private ApkFactory() {
    }

    public static void build(File template, File output, String url, String appName,
                             String packageName, Map<String, byte[]> iconOverrides,
                             PrivateKey key, X509Certificate certificate) throws Exception {
        byte[] manifest = readEntry(template, "AndroidManifest.xml");
        if (manifest == null) {
            throw new IOException("模板 APK 中缺少 AndroidManifest.xml");
        }

        Map<String, byte[]> overrides = new HashMap<>();
        if (iconOverrides != null) {
            overrides.putAll(iconOverrides);
        }
        overrides.put("AndroidManifest.xml",
                AxmlEditor.patch(manifest, appName, packageName));
        overrides.put("assets/config.properties",
                ("url=" + url + "\n").getBytes(StandardCharsets.UTF_8));

        File unsigned = new File(output.getParentFile(), output.getName() + ".unsigned");
        try {
            ApkRebuilder.rebuild(template, unsigned, overrides);
            ApkSignerTool.sign(unsigned, output, key, certificate, 23);
        } finally {
            if (unsigned.exists() && !unsigned.delete()) {
                unsigned.deleteOnExit();
            }
        }
    }

    private static byte[] readEntry(File apk, String name) throws IOException {
        ZipFile zip = new ZipFile(apk);
        try {
            ZipEntry entry = zip.getEntry(name);
            if (entry == null) {
                return null;
            }
            try (InputStream in = zip.getInputStream(entry)) {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int read;
                while ((read = in.read(chunk)) != -1) {
                    buffer.write(chunk, 0, read);
                }
                return buffer.toByteArray();
            }
        } finally {
            zip.close();
        }
    }
}
