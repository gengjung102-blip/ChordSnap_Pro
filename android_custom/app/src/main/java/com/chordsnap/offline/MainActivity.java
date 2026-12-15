package com.chordsnap.offline;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.ContextMenu;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.getcapacitor.BridgeActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;

public class MainActivity extends BridgeActivity {

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureWebViewForLongPress();
        handleIncomingIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    private void configureWebViewForLongPress() {
        WebView webView = getBridge().getWebView();
        if (webView == null) return;

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);

        CookieManager.getInstance().setAcceptCookie(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
        }

        // เปิดให้กดค้างบน WebView (รวมถึงหน้าค้นหาคอร์ดออนไลน์และรูปภาพ) เพื่อคัดลอก/บันทึกรูปได้
        webView.setLongClickable(true);
        webView.setHapticFeedbackEnabled(true);
        registerForContextMenu(webView);
    }

    @Override
    public void onCreateContextMenu(ContextMenu menu, View v, ContextMenu.ContextMenuInfo menuInfo) {
        super.onCreateContextMenu(menu, v, menuInfo);
        if (!(v instanceof WebView)) return;

        WebView webView = (WebView) v;
        WebView.HitTestResult result = webView.getHitTestResult();
        if (result == null) return;

        int type = result.getType();
        final String extra = result.getExtra();

        if (extra == null || extra.isEmpty()) return;

        if (type == WebView.HitTestResult.IMAGE_TYPE || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
            new AlertDialog.Builder(this)
                .setTitle("ตัวเลือกรูปภาพคอร์ด")
                .setItems(new String[]{
                    "📋 คัดลอกรูปภาพ (Copy Image)",
                    "💾 บันทึกรูปลงเครื่อง (Save Image)",
                    "➕ นำเข้ารูปนี้เข้า ChordSnap ทันที"
                }, (dialog, which) -> {
                    if (which == 0) {
                        copyImageToClipboard(extra);
                    } else if (which == 1) {
                        saveImageToGallery(extra);
                    } else if (which == 2) {
                        importImageDirectlyToApp(extra);
                    }
                })
                .show();
        } else if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE) {
            new AlertDialog.Builder(this)
                .setTitle("ตัวเลือกลิงก์")
                .setItems(new String[]{
                    "📋 คัดลอกลิงก์",
                    "🌐 เปิดในเบราว์เซอร์ภายนอก"
                }, (dialog, which) -> {
                    if (which == 0) {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("URL", extra));
                            Toast.makeText(this, "คัดลอกลิงก์แล้ว", Toast.LENGTH_SHORT).show();
                        }
                    } else if (which == 1) {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(extra)));
                    }
                })
                .show();
        }
    }

    private Bitmap fetchBitmapFromSource(String src) throws Exception {
        if (src.startsWith("data:image")) {
            String base64Part = src.substring(src.indexOf(",") + 1);
            byte[] decoded = Base64.decode(base64Part, Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(decoded, 0, decoded.length);
        } else {
            URL url = new URL(src);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36");
            conn.connect();
            try (InputStream is = conn.getInputStream()) {
                return BitmapFactory.decodeStream(is);
            }
        }
    }

    private void copyImageToClipboard(String imageSrc) {
        new Thread(() -> {
            try {
                Bitmap bmp = fetchBitmapFromSource(imageSrc);
                if (bmp == null) throw new Exception("โหลดรูปไม่สำเร็จ");

                File cacheDir = new File(getCacheDir(), "shared_images");
                if (!cacheDir.exists()) cacheDir.mkdirs();
                File imgFile = new File(cacheDir, "copied_chord_" + System.currentTimeMillis() + ".png");
                try (FileOutputStream fos = new FileOutputStream(imgFile)) {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
                }

                Uri contentUri = FileProvider.getUriForFile(
                    this,
                    getPackageName() + ".fileprovider",
                    imgFile
                );

                runOnUiThread(() -> {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    ClipData clip = ClipData.newUri(getContentResolver(), "Chord Image", contentUri);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(clip);
                        Toast.makeText(this, "✅ คัดลอกรูปภาพลงคลิปบอร์ดแล้ว กดวางในแอปได้ทันที", Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "❌ คัดลอกรูปไม่สำเร็จ: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private void saveImageToGallery(String imageSrc) {
        new Thread(() -> {
            try {
                Bitmap bmp = fetchBitmapFromSource(imageSrc);
                if (bmp == null) throw new Exception("โหลดรูปไม่สำเร็จ");

                String fileName = "ChordSnap_" + System.currentTimeMillis() + ".jpg";
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ChordSnap");
                }

                Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri != null) {
                    try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                        if (os != null) bmp.compress(Bitmap.CompressFormat.JPEG, 92, os);
                    }
                }

                runOnUiThread(() -> Toast.makeText(this, "✅ บันทึกรูปลงแกลเลอรี (Pictures/ChordSnap) แล้ว", Toast.LENGTH_SHORT).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "❌ บันทึกรูปไม่สำเร็จ: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private void importImageDirectlyToApp(String imageSrc) {
        new Thread(() -> {
            try {
                Bitmap bmp = fetchBitmapFromSource(imageSrc);
                if (bmp == null) throw new Exception("โหลดรูปไม่สำเร็จ");

                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, baos);
                String dataUrl = "data:image/jpeg;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);

                JSONObject payload = new JSONObject();
                payload.put("title", "คอร์ดเพลงใหม่");
                payload.put("text", "");
                payload.put("base64Images", new JSONArray().put(dataUrl));

                String js = "if(window.ChordSnapReceiveBase64Share){window.ChordSnapReceiveBase64Share(" + payload.toString() + ");}";
                runOnUiThread(() -> {
                    WebView wv = getBridge().getWebView();
                    if (wv != null) wv.evaluateJavascript(js, null);
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "❌ นำเข้ารูปไม่สำเร็จ: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        String type = intent.getType();
        if (type == null) return;

        if (Intent.ACTION_SEND.equals(action) || Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            new Thread(() -> {
                try {
                    String sharedText = intent.getStringExtra(Intent.EXTRA_TEXT);
                    String sharedSubject = intent.getStringExtra(Intent.EXTRA_SUBJECT);
                    JSONArray imgArray = new JSONArray();

                    ArrayList<Uri> uris = new ArrayList<>();
                    if (Intent.ACTION_SEND.equals(action)) {
                        Uri u = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                        if (u != null) uris.add(u);
                    } else {
                        ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                        if (list != null) uris.addAll(list);
                    }

                    for (Uri uri : uris) {
                        try (InputStream is = getContentResolver().openInputStream(uri)) {
                            Bitmap bmp = BitmapFactory.decodeStream(is);
                            if (bmp != null) {
                                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                                bmp.compress(Bitmap.CompressFormat.JPEG, 86, baos);
                                String b64 = "data:image/jpeg;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                                imgArray.put(b64);
                            }
                        }
                    }

                    JSONObject payload = new JSONObject();
                    payload.put("title", sharedSubject != null ? sharedSubject : "");
                    payload.put("text", sharedText != null ? sharedText : "");
                    payload.put("base64Images", imgArray);

                    String js = "setTimeout(function(){ if(window.ChordSnapReceiveBase64Share){ window.ChordSnapReceiveBase64Share(" + payload.toString() + "); } }, 600);";
                    runOnUiThread(() -> {
                        WebView wv = getBridge().getWebView();
                        if (wv != null) wv.evaluateJavascript(js, null);
                    });
                } catch (Exception ignored) {}
            }).start();
        }
    }
}
