package com.web2apk.core;

import com.android.apksig.ApkSigner;

import java.io.File;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Collections;

/** 使用 apksig 对 APK 做 v1 + v2 签名（Android 7+ 与 11+ 均可安装）。 */
public final class ApkSignerTool {

    private ApkSignerTool() {
    }

    public static void sign(File input, File output, PrivateKey key, X509Certificate certificate,
                            int minSdkVersion) throws Exception {
        ApkSigner.SignerConfig signerConfig = new ApkSigner.SignerConfig.Builder(
                "CERT", key, Collections.singletonList(certificate)).build();
        ApkSigner signer = new ApkSigner.Builder(Collections.singletonList(signerConfig))
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(false)
                .setMinSdkVersion(minSdkVersion)
                .setInputApk(input)
                .setOutputApk(output)
                .build();
        signer.sign();
    }
}
