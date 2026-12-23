package com.chordsnap.pro;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.KeyEvent;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import androidx.activity.OnBackPressedCallback;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import com.getcapacitor.BridgeActivity;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class MainActivity extends BridgeActivity {
    private WebView appWebView;
    private long lastBackHandledAt = 0L;
    private AlertDialog fallbackExitDialog;
    private OnBackInvokedCallback predictiveBackCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().setStatusBarColor(Color.parseColor("#090d16"));
        getWindow().setNavigationBarColor(Color.parseColor("#090d16"));
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        hideSystemBars();

        WebView webView = getBridge() != null ? getBridge().getWebView() : null;
        if (webView == null) return;
        this.appWebView = webView;

        webView.setBackgroundColor(Color.parseColor("#090d16"));
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setOverScrollMode(WebView.OVER_SCROLL_NEVER);

        webView.addJavascriptInterface(new ChordSnapNativeBridge(webView), "ChordSnapNative");

        webView.setOnLongClickListener(v -> {
            WebView.HitTestResult result = webView.getHitTestResult();
            if (result == null) return false;

            int type = result.getType();
            if (type == WebView.HitTestResult.IMAGE_TYPE
                    || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {

                String imageUrl = result.getExtra();
                if (imageUrl != null && !imageUrl.trim().isEmpty()) {
                    String safeUrl = JSONObject.quote(imageUrl.trim());
                    String js = "(function(){"
                            + "if(window.ChordSnapImageBridge && typeof window.ChordSnapImageBridge.open==='function'){"
                            + "window.ChordSnapImageBridge.open(" + safeUrl + ", 'รูปคอร์ดจากเว็บ');"
                            + "}})();";
                    webView.post(() -> webView.evaluateJavascript(js, null));
                    return true;
                }
            }
            return false;
        });

        // Android 12 and below + fallback callback
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                dispatchBackToWeb();
            }
        });

        // Android 13 / 14 / 15 / 16+ Predictive Back (edge-swipe gesture navigation)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            predictiveBackCallback = this::dispatchBackToWeb;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_OVERLAY,
                    predictiveBackCallback
            );
        }
    }

    @Override
    public void onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && predictiveBackCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(predictiveBackCallback);
            predictiveBackCallback = null;
        }
        super.onDestroy();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event != null
                && event.getKeyCode() == KeyEvent.KEYCODE_BACK
                && event.getAction() == KeyEvent.ACTION_UP
                && !event.isCanceled()) {
            dispatchBackToWeb();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void dispatchBackToWeb() {
        long now = System.currentTimeMillis();
        if (now - lastBackHandledAt < 250L) return;
        lastBackHandledAt = now;

        WebView webView = appWebView != null
                ? appWebView
                : (getBridge() != null ? getBridge().getWebView() : null);
        if (webView == null) {
            showFallbackExitDialog();
            return;
        }

        String js = "(function(){"
                + "try{"
                + "if(typeof window.ChordSnapHandleBack==='function'){"
                + "return window.ChordSnapHandleBack() ? 'HANDLED' : 'NOT_HANDLED';"
                + "}"
                + "return 'NO_HANDLER';"
                + "}catch(e){return 'ERROR';}"
                + "})();";

        webView.post(() -> webView.evaluateJavascript(js, result -> {
            if (result != null && result.contains("HANDLED")) {
                return;
            }
            // If index.html is older/missing ChordSnapHandleBack or threw an error,
            // never exit silently — show a confirmation dialog instead.
            showFallbackExitDialog();
        }));
    }

    private void showFallbackExitDialog() {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (fallbackExitDialog != null && fallbackExitDialog.isShowing()) {
                fallbackExitDialog.dismiss();
                return;
            }
            fallbackExitDialog = new AlertDialog.Builder(this)
                    .setTitle("ออกจาก ChordSnap Pro?")
                    .setMessage("ข้อมูลคอร์ดเพลงและคิวเล่นสดถูกบันทึกไว้ในเครื่องเรียบร้อยแล้ว")
                    .setNegativeButton("อยู่ต่อ", (dialog, which) -> dialog.dismiss())
                    .setPositiveButton("ออกจากแอป", (dialog, which) -> finish())
                    .setCancelable(true)
                    .create();
            fallbackExitDialog.show();
        });
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    private void hideSystemBars() {
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (controller == null) return;
        controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        );
        controller.hide(WindowInsetsCompat.Type.statusBars() | WindowInsetsCompat.Type.navigationBars());
    }

    private byte[] downloadBytes(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36");
        conn.setRequestProperty("Referer", urlStr);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.connect();
        try (InputStream in = conn.getInputStream();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) != -1) out.write(buf, 0, len);
            return out.toByteArray();
        } finally {
            conn.disconnect();
        }
    }

    private class ChordSnapNativeBridge {
        private final WebView webView;

        ChordSnapNativeBridge(WebView webView) {
            this.webView = webView;
        }

        @JavascriptInterface
        public void exitApp() {
            runOnUiThread(() -> finish());
        }

        @JavascriptInterface
        public void fetchImageForAction(String urlStr, String title, String mode) {
            new Thread(() -> {
                try {
                    byte[] data = downloadBytes(urlStr);
                    String lower = urlStr.toLowerCase();
                    String mime = lower.contains(".png") ? "image/png"
                            : lower.contains(".webp") ? "image/webp" : "image/jpeg";
                    String b64 = "data:" + mime + ";base64," + Base64.encodeToString(data, Base64.NO_WRAP);
                    String js = "window.ChordSnapNativeBridge && window.ChordSnapNativeBridge.onImageFetched("
                            + JSONObject.quote(b64) + ","
                            + JSONObject.quote(title == null ? "" : title) + ","
                            + JSONObject.quote(mode == null ? "add-song" : mode) + ");";
                    webView.post(() -> webView.evaluateJavascript(js, null));
                } catch (Exception e) {
                    String js = "window.ChordSnapNativeBridge && window.ChordSnapNativeBridge.onImageFetched('',"
                            + JSONObject.quote(title == null ? "" : title) + ","
                            + JSONObject.quote(mode == null ? "add-song" : mode) + ");";
                    webView.post(() -> webView.evaluateJavascript(js, null));
                }
            }).start();
        }

        @JavascriptInterface
        public void saveImageToGallery(String urlStr, String filename) {
            new Thread(() -> {
                try {
                    byte[] data = downloadBytes(urlStr);
                    String cleanName = (filename == null || filename.trim().isEmpty())
                            ? "ChordSnap_" + System.currentTimeMillis() + ".jpg"
                            : filename.trim();
                    String lower = urlStr.toLowerCase();
                    String mime = lower.contains(".png") ? "image/png" : "image/jpeg";
                    if (lower.contains(".png") && !cleanName.endsWith(".png")) cleanName += ".png";
                    if (!lower.contains(".png") && cleanName.endsWith(".png")) {
                        cleanName = cleanName.substring(0, cleanName.length() - 4) + ".jpg";
                    }

                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Images.Media.DISPLAY_NAME, cleanName);
                    values.put(MediaStore.Images.Media.MIME_TYPE, mime);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        values.put(MediaStore.Images.Media.RELATIVE_PATH,
                                Environment.DIRECTORY_PICTURES + "/ChordSnap Pro");
                    }

                    Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                    if (uri == null) throw new Exception("MediaStore insert failed");
                    try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                        os.write(data);
                    }
                    String msg = "💾 บันทึกรูปลงแกลเลอรี (Pictures/ChordSnap Pro) แล้ว!";
                    String js = "window.ChordSnapNativeBridge && window.ChordSnapNativeBridge.onSaveResult(true,"
                            + JSONObject.quote(msg) + ");";
                    webView.post(() -> webView.evaluateJavascript(js, null));
                } catch (Exception e) {
                    String msg = "บันทึกรูปลงแกลเลอรีไม่สำเร็จ";
                    String js = "window.ChordSnapNativeBridge && window.ChordSnapNativeBridge.onSaveResult(false,"
                            + JSONObject.quote(msg) + ");";
                    webView.post(() -> webView.evaluateJavascript(js, null));
                }
            }).start();
        }

        @JavascriptInterface
        public void saveJsonToDownloads(String jsonText, String filename) {
            new Thread(() -> {
                try {
                    String cleanName = (filename == null || filename.trim().isEmpty())
                            ? "ChordSnapPro_Backup_" + System.currentTimeMillis() + ".json"
                            : filename.trim();
                    if (!cleanName.endsWith(".json")) cleanName += ".json";
                    byte[] bytes = (jsonText == null ? "{}" : jsonText).getBytes(StandardCharsets.UTF_8);

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ContentValues values = new ContentValues();
                        values.put(MediaStore.Downloads.DISPLAY_NAME, cleanName);
                        values.put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream");
                        values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                        Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                        if (uri == null) throw new Exception("MediaStore Downloads insert failed");
                        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                            os.write(bytes);
                        }
                    } else {
                        File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                        if (!dir.exists()) dir.mkdirs();
                        File outFile = new File(dir, cleanName);
                        try (FileOutputStream fos = new FileOutputStream(outFile)) {
                            fos.write(bytes);
                        }
                    }

                    String msg = "💾 บันทึกไฟล์สำรองลง Downloads/" + cleanName + " แล้ว!";
                    String js = "window.ChordSnapNativeBridge && window.ChordSnapNativeBridge.onSaveResult(true,"
                            + JSONObject.quote(msg) + ");";
                    webView.post(() -> webView.evaluateJavascript(js, null));
                } catch (Exception e) {
                    try {
                        String cleanName = (filename == null || filename.trim().isEmpty())
                                ? "ChordSnapPro_Backup_" + System.currentTimeMillis() + ".json"
                                : filename.trim();
                        if (!cleanName.endsWith(".json")) cleanName += ".json";
                        byte[] bytes = (jsonText == null ? "{}" : jsonText).getBytes(StandardCharsets.UTF_8);
                        File fallbackDir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                        if (fallbackDir != null && !fallbackDir.exists()) fallbackDir.mkdirs();
                        File outFile = new File(fallbackDir, cleanName);
                        try (FileOutputStream fos = new FileOutputStream(outFile)) {
                            fos.write(bytes);
                        }
                        String msg = "💾 บันทึกไฟล์แล้ว: " + outFile.getAbsolutePath();
                        String js = "window.ChordSnapNativeBridge && window.ChordSnapNativeBridge.onSaveResult(true,"
                                + JSONObject.quote(msg) + ");";
                        webView.post(() -> webView.evaluateJavascript(js, null));
                    } catch (Exception e2) {
                        String msg = "บันทึกไฟล์ .json ไม่สำเร็จ: " + e.getMessage();
                        String js = "window.ChordSnapNativeBridge && window.ChordSnapNativeBridge.onSaveResult(false,"
                                + JSONObject.quote(msg) + ");";
                        webView.post(() -> webView.evaluateJavascript(js, null));
                    }
                }
            }).start();
        }
    }
}