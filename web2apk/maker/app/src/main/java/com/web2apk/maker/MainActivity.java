package com.web2apk.maker;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.web2apk.core.ApkFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final int REQ_PICK_ICON = 101;
    private static final String KEYSTORE_ASSET = "sign.p12";
    private static final String KEYSTORE_PASSWORD = "web2apk2026";
    private static final String KEY_ALIAS = "web2apk";
    private static final Pattern PACKAGE_PATTERN =
            Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$");

    private EditText etUrl;
    private EditText etName;
    private EditText etPackage;
    private ImageView ivIcon;
    private Button btnPickIcon;
    private Button btnGenerate;
    private Button btnInstall;
    private Button btnShare;
    private ProgressBar progress;
    private TextView tvStatus;

    private Bitmap iconBitmap;
    private File lastApk;
    private boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        etUrl = findViewById(R.id.etUrl);
        etName = findViewById(R.id.etName);
        etPackage = findViewById(R.id.etPackage);
        ivIcon = findViewById(R.id.ivIcon);
        btnPickIcon = findViewById(R.id.btnPickIcon);
        btnGenerate = findViewById(R.id.btnGenerate);
        btnInstall = findViewById(R.id.btnInstall);
        btnShare = findViewById(R.id.btnShare);
        progress = findViewById(R.id.progress);
        tvStatus = findViewById(R.id.tvStatus);

        etUrl.setText("http://");
        etUrl.setSelection(etUrl.getText().length());

        btnPickIcon.setOnClickListener(v -> pickIcon());
        btnGenerate.setOnClickListener(v -> generate());
        btnInstall.setOnClickListener(v -> installApk());
        btnShare.setOnClickListener(v -> shareApk());
    }

    private void pickIcon() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try {
            startActivityForResult(intent, REQ_PICK_ICON);
        } catch (ActivityNotFoundException e) {
            toast("未找到图片选择器");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_ICON && resultCode == RESULT_OK && data != null
                && data.getData() != null) {
            try {
                Bitmap bitmap = decodeBitmap(data.getData());
                if (bitmap == null) {
                    toast("无法读取该图片");
                    return;
                }
                iconBitmap = bitmap;
                ivIcon.setImageBitmap(bitmap);
                ivIcon.setPadding(0, 0, 0, 0);
            } catch (Exception e) {
                toast("无法读取该图片");
            }
        }
    }

    private Bitmap decodeBitmap(Uri uri) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        int sample = 1;
        int longest = Math.max(bounds.outWidth, bounds.outHeight);
        while (longest / sample > 1024) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            return BitmapFactory.decodeStream(in, null, options);
        }
    }

    private void generate() {
        if (busy) {
            return;
        }
        String url = etUrl.getText().toString().trim();
        if (TextUtils.isEmpty(url) || url.equals("http://") || url.equals("https://")) {
            toast("请输入网址");
            return;
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "http://" + url;
        }
        String appName = etName.getText().toString().trim();
        if (TextUtils.isEmpty(appName)) {
            String host = Uri.parse(url).getHost();
            appName = TextUtils.isEmpty(host) ? "我的应用" : host;
        }
        String packageName = etPackage.getText().toString().trim();
        if (TextUtils.isEmpty(packageName)) {
            packageName = autoPackage(url, appName);
        }
        if (!PACKAGE_PATTERN.matcher(packageName).matches()) {
            toast("包名格式不正确，例如 com.example.app");
            return;
        }

        final String finalUrl = url;
        final String finalName = appName;
        final String finalPackage = packageName;
        setBusy(true);
        updateStatus("正在生成，请稍候…");

        new Thread(() -> {
            try {
                File template = copyAsset("template.apk", new File(getCacheDir(), "template.apk"));
                Map<String, byte[]> icons = iconBitmap == null ? null : IconGenerator.generate(iconBitmap);

                KeyStore keyStore = KeyStore.getInstance("PKCS12");
                try (InputStream in = getAssets().open(KEYSTORE_ASSET)) {
                    keyStore.load(in, KEYSTORE_PASSWORD.toCharArray());
                }
                PrivateKey key = (PrivateKey) keyStore.getKey(KEY_ALIAS, KEYSTORE_PASSWORD.toCharArray());
                X509Certificate certificate = (X509Certificate) keyStore.getCertificate(KEY_ALIAS);

                File dir = getExternalFilesDir(null);
                File outputDir = new File(dir != null ? dir : getFilesDir(), "apk");
                if (!outputDir.exists() && !outputDir.mkdirs()) {
                    throw new IOException("无法创建输出目录");
                }
                File output = new File(outputDir, safeFileName(finalName) + ".apk");
                if (output.exists() && !output.delete()) {
                    throw new IOException("无法覆盖旧文件");
                }

                ApkFactory.build(template, output, finalUrl, finalName, finalPackage,
                        icons, key, certificate);

                lastApk = output;
                final String message = "生成成功：" + output.getName()
                        + "\n包名：" + finalPackage
                        + "\n网址：" + finalUrl
                        + "\n路径：" + output.getAbsolutePath();
                runOnUiThread(() -> {
                    setBusy(false);
                    updateStatus(message);
                    btnInstall.setEnabled(true);
                    btnShare.setEnabled(true);
                });
            } catch (Throwable t) {
                String reason = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                runOnUiThread(() -> {
                    setBusy(false);
                    updateStatus("生成失败：" + reason);
                    toast("生成失败，请重试");
                });
            }
        }, "apk-generator").start();
    }

    private String autoPackage(String url, String appName) {
        String host = Uri.parse(url).getHost();
        String base = host == null ? "app" : host.toLowerCase(Locale.US).replaceAll("[^a-z0-9]", "");
        if (base.isEmpty() || Character.isDigit(base.charAt(0))) {
            base = "app" + base;
        }
        if (base.length() > 24) {
            base = base.substring(0, 24);
        }
        String suffix = Integer.toHexString((appName + url).hashCode());
        return "com.web2apk." + base + "." + suffix;
    }

    private void installApk() {
        if (lastApk == null || !lastApk.exists()) {
            toast("请先生成 APK");
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(this)
                    .setTitle("需要安装权限")
                    .setMessage("请允许本应用安装未知来源的应用，然后重试。")
                    .setPositiveButton("去设置", (dialog, which) -> {
                        Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + getPackageName()));
                        try {
                            startActivity(intent);
                        } catch (ActivityNotFoundException e) {
                            toast("请到系统设置中开启安装权限");
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(this,
                    BuildConfig.APPLICATION_ID + ".fileprovider", lastApk);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            toast("无法启动安装器");
        }
    }

    private void shareApk() {
        if (lastApk == null || !lastApk.exists()) {
            toast("请先生成 APK");
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(this,
                    BuildConfig.APPLICATION_ID + ".fileprovider", lastApk);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("application/vnd.android.package-archive");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, "分享 APK"));
        } catch (Exception e) {
            toast("分享失败");
        }
    }

    private void setBusy(boolean value) {
        busy = value;
        btnGenerate.setEnabled(!value);
        progress.setVisibility(value ? View.VISIBLE : View.GONE);
        if (value) {
            btnInstall.setEnabled(false);
            btnShare.setEnabled(false);
        }
    }

    private void updateStatus(String text) {
        tvStatus.setText(text);
    }

    private File copyAsset(String name, File target) throws IOException {
        if (target.exists() && target.length() > 0) {
            return target;
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建缓存目录");
        }
        try (InputStream in = getAssets().open(name);
             OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
        return target;
    }

    private String safeFileName(String name) {
        String value = name.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        return value.isEmpty() ? "app" : value;
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
