package cn.jietuqingcang.app;

import android.Manifest;
import android.app.Activity;
import android.content.ContentUris;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import org.json.JSONObject;

/** 外壳：列出图片、提供缩略图，并请系统把选中的图片移进回收站。应用没有联网权限。 */
public class MainActivity extends Activity {
    private static final String BASE = "https://app.jietuqingcang.invalid/";
    private static final int PHOTOS = 1, TRASH = 2;
    private WebView web;
    private boolean fellBack;
    private volatile String insets = "28,0";
    /** 同时认几张图：留一半核心给界面 */
    private static final int LANES = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
    private final ExecutorService worker = Executors.newFixedThreadPool(LANES);
    private final ExecutorService thumbs = Executors.newFixedThreadPool(3);
    /** 最近用过的缩略图，每张约 20 KB */
    private final LruCache<String, FutureTask<byte[]>> recent = new LruCache<String, FutureTask<byte[]>>(500);
    private Reader reader;

    private byte[] page() throws IOException {
        return asset("index.html");
    }

    private byte[] asset(String name) throws IOException {
        InputStream in = getAssets().open(name);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        web.setBackgroundColor(0xffffffff);
        web.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setTextZoom(100);
        web.addJavascriptInterface(new Bridge(), "Native");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                String scheme = r.getUrl().getScheme();
                if ("blob".equals(scheme) || "data".equals(scheme)) return null;
                String path = r.getUrl().toString().startsWith(BASE) ? r.getUrl().getPath() : "";
                try {
                    if ("/".equals(path)) return reply("text/html", page());
                    if (path.matches("/art/[a-z-]+\\.jpg")) return reply("image/jpeg", asset(path.substring(1)));
                    if ("/art/girl.png".equals(path)) return reply("image/png", asset("art/girl.png"));
                    if ("/trash".equals(path)) return reply("application/json", trashed().getBytes("UTF-8"));
                    if ("/list".equals(path)) return reply("application/json", list().getBytes("UTF-8"));
                    if (path.startsWith("/thumb/")) return reply("image/jpeg", thumb(path.substring(7)));
                    if (path.startsWith("/full/")) {
                        return new WebResourceResponse("image/*", null, getContentResolver().openInputStream(uri(path.substring(6))));
                    }
                } catch (IOException | RuntimeException e) {
                    // 图片可能刚被别的应用删掉：当作没有
                }
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, new ByteArrayInputStream(new byte[0]));
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return true;
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (!r.isForMainFrame() || fellBack) return;
                fellBack = true;
                try {
                    v.loadDataWithBaseURL(BASE, new String(page(), "UTF-8"), "text/html", "utf-8", null);
                } catch (IOException ignored) {
                }
            }
        });
        // 画面铺满整个屏幕，状态栏和导航栏的高度告诉页面，由页面自己避开
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarContrastEnforced(false);
        web.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets w) {
                Insets i = w.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                float d = getResources().getDisplayMetrics().density;
                insets = Math.round(i.top / d) + "," + Math.round(i.bottom / d);
                js("window.onInsets&&onInsets('" + insets + "')");
                return WindowInsets.CONSUMED;
            }
        });
        setContentView(web);
        web.loadUrl(BASE);
    }

    private static WebResourceResponse reply(String mime, byte[] body) {
        return new WebResourceResponse(mime, "utf-8", new ByteArrayInputStream(body));
    }

    /** 编号前带 v 的是视频，不带的是图片 */
    private static Uri uri(String id) {
        return id.startsWith("v")
                ? ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, Long.parseLong(id.substring(1)))
                : ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, Long.parseLong(id));
    }

    private boolean canSeeVideos() {
        return has(Build.VERSION.SDK_INT < 33 ? Manifest.permission.READ_EXTERNAL_STORAGE : "android.permission.READ_MEDIA_VIDEO");
    }

    private static boolean isShot(String path, String name) {
        String p = path.toLowerCase(Locale.ROOT), n = name.toLowerCase(Locale.ROOT);
        return p.contains("screenshot") || p.contains("截屏") || p.contains("截图")
                || n.startsWith("screenshot") || n.startsWith("截屏") || n.startsWith("截图");
    }

    /** 每行：[编号, 文件名, 时间毫秒, 字节数, 是否收藏, 是否截图, 文件夹名]，视频再多一项时长毫秒 */
    private String list() {
        StringBuilder b = new StringBuilder("[");
        append(b, false);
        if (canSeeVideos()) append(b, true);
        return b.append(']').toString();
    }

    private void append(StringBuilder b, boolean video) {
        String[] cols = {"_id", "_display_name", "datetaken", "date_added", "_size", "is_favorite", "relative_path", "bucket_display_name", video ? "duration" : "_id"};
        Cursor c = getContentResolver().query(video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cols, null, null, null);
        if (c == null) throw new IllegalStateException("no cursor");
        try {
            while (c.moveToNext()) {
                if (b.length() > 1) b.append(',');
                long t = c.getLong(2) > 0 ? c.getLong(2) : c.getLong(3) * 1000;
                String name = c.getString(1) == null ? "" : c.getString(1);
                String path = c.getString(6) == null ? "" : c.getString(6);
                String dir = c.getString(7) == null ? "" : c.getString(7);
                b.append('[').append(c.getLong(0)).append(',').append(JSONObject.quote(name)).append(',')
                        .append(t).append(',').append(c.getLong(4)).append(',').append(c.getInt(5)).append(',')
                        .append(!video && isShot(path, name) ? 1 : 0).append(',').append(JSONObject.quote(dir));
                if (video) b.append(',').append(c.getLong(8));
                b.append(']');
            }
        } finally {
            c.close();
        }
    }

    /** 缩略图几张同时准备，准备过的直接用 */
    private FutureTask<byte[]> prepare(final String id) {
        synchronized (recent) {
            FutureTask<byte[]> t = recent.get(id);
            if (t == null) {
                t = new FutureTask<byte[]>(new Callable<byte[]>() {
                    @Override
                    public byte[] call() throws Exception {
                        return makeThumb(id);
                    }
                });
                recent.put(id, t);
                thumbs.execute(t);
            }
            return t;
        }
    }

    /** 系统回收站里的东西，每行：[编号, 文件名, 到期时间毫秒, 字节数] */
    private String trashed() {
        StringBuilder b = new StringBuilder("[");
        for (int k = 0; k < 2; k++) {
            boolean video = k == 1;
            if (video && !canSeeVideos()) continue;
            Bundle q = new Bundle();
            q.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY);
            Cursor c = getContentResolver().query(video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    new String[]{"_id", "_display_name", "date_expires", "_size"}, q, null);
            if (c == null) throw new IllegalStateException("no cursor");
            try {
                while (c.moveToNext()) {
                    if (b.length() > 1) b.append(',');
                    b.append("[\"").append(video ? "v" : "").append(c.getLong(0)).append("\",")
                            .append(JSONObject.quote(c.getString(1) == null ? "" : c.getString(1))).append(',')
                            .append(c.getLong(2) * 1000).append(',').append(c.getLong(3)).append(']');
                }
            } finally {
                c.close();
            }
        }
        return b.append(']').toString();
    }

    private byte[] thumb(String id) throws IOException {
        try {
            return prepare(id).get();
        } catch (ExecutionException | InterruptedException e) {
            recent.remove(id);
            throw new IOException(e);
        }
    }

    private byte[] makeThumb(String id) throws IOException {
        Bitmap m = getContentResolver().loadThumbnail(uri(id), new Size(320, 320), null);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        m.compress(Bitmap.CompressFormat.JPEG, 80, out);
        m.recycle();
        return out.toByteArray();
    }

    private synchronized Reader reader() throws Exception {
        if (reader == null) reader = new Reader(asset("ocr/det.onnx"), asset("ocr/rec.onnx"), 1);
        return reader;
    }

    /** 认出图片里的字。短边缩到 640，太长的截图分段看，最多四段。 */
    private String readText(String id) throws Exception {
        Bitmap m = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), uri(id)), new ImageDecoder.OnHeaderDecodedListener() {
            @Override
            public void onHeaderDecoded(ImageDecoder d, ImageDecoder.ImageInfo info, ImageDecoder.Source s) {
                int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                float k = Math.min(1, 640f / Math.min(w, h));
                k = Math.min(k, 8000f / Math.max(w, h));
                d.setTargetSize(Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)));
                d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            }
        });
        try {
            int w = m.getWidth(), h = m.getHeight(), step = 1600;
            StringBuilder out = new StringBuilder();
            for (int y = 0, n = 0; y < h && n < 4; y += step - 80, n++) {
                int part = Math.min(step, h - y);
                if (n > 0 && part <= 80) break;
                int[] px = new int[w * part];
                m.getPixels(px, 0, w, 0, y, w, part);
                out.append(reader().read(px, w, part));
            }
            return out.toString();
        } finally {
            m.recycle();
        }
    }

    private void js(final String code) {
        web.post(new Runnable() {
            @Override
            public void run() {
                web.evaluateJavascript(code, null);
            }
        });
    }

    private boolean has(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (code == PHOTOS) js("onAccess()");
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (code == TRASH) js("onTrash(" + (result == RESULT_OK) + ")");
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.onBack?window.onBack():false", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String handled) {
                if (!"true".equals(handled)) finish();
            }
        });
    }

    @Override
    protected void onPause() {
        web.onPause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        thumbs.shutdownNow();
        web.destroy();
        super.onDestroy();
    }

    private class Bridge {
        /** 0 没有权限，1 只能看部分照片，2 全部 */
        @JavascriptInterface
        public int access() {
            if (Build.VERSION.SDK_INT < 33) return has(Manifest.permission.READ_EXTERNAL_STORAGE) ? 2 : 0;
            if (has("android.permission.READ_MEDIA_IMAGES")) return 2;
            return Build.VERSION.SDK_INT >= 34 && has("android.permission.READ_MEDIA_VISUAL_USER_SELECTED") ? 1 : 0;
        }

        @JavascriptInterface
        public void ask() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    String p = Build.VERSION.SDK_INT < 33 ? Manifest.permission.READ_EXTERNAL_STORAGE : "android.permission.READ_MEDIA_IMAGES";
                    requestPermissions(Build.VERSION.SDK_INT < 33 ? new String[]{p} : new String[]{p, "android.permission.READ_MEDIA_VIDEO"}, PHOTOS);
                }
            });
        }

        /** 状态栏图标用深色还是浅色 */
        @JavascriptInterface
        public void tint(final boolean darkIcons) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    View v = getWindow().getDecorView();
                    int f = v.getSystemUiVisibility(), light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    v.setSystemUiVisibility(darkIcons ? f | light : f & ~light);
                }
            });
        }

        /** "上,下"：状态栏和导航栏的高度 */
        @JavascriptInterface
        public String insets() {
            return insets;
        }

        /** 找重要截图时不让屏幕熄灭 */
        @JavascriptInterface
        public void awake(final boolean on) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
            });
        }

        @JavascriptInterface
        public boolean hasTrash() {
            return true;
        }

        @JavascriptInterface
        public int lanes() {
            return LANES;
        }

        /** 提前准备这些缩略图 */
        @JavascriptInterface
        public void warm(String ids) {
            if (ids.length() == 0) return;
            for (String id : ids.split(",")) prepare(id);
        }

        /** 安装包里有没有带识别模型 */
        @JavascriptInterface
        public boolean canRead() {
            try {
                return getAssets().list("ocr").length == 2;
            } catch (IOException e) {
                return false;
            }
        }

        /** 认字，结果通过 onRead(编号, 文字) 返回。文字为 null 是这张没看清，为 false 是这台手机用不了。 */
        @JavascriptInterface
        public void read(final String id) {
            worker.execute(new Runnable() {
                @Override
                public void run() {
                    String out;
                    try {
                        Process.setThreadPriority(5);
                        reader();
                        try {
                            out = JSONObject.quote(readText(id));
                        } catch (Exception | OutOfMemoryError e) {
                            out = "null";
                        }
                    } catch (Throwable e) {
                        out = "false";
                    }
                    js("window.onRead&&onRead(" + JSONObject.quote(id) + "," + out + ")");
                }
            });
        }

        @JavascriptInterface
        public boolean videoAccess() {
            return canSeeVideos();
        }

        @JavascriptInterface
        public void askVideo() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    requestPermissions(new String[]{"android.permission.READ_MEDIA_VIDEO"}, PHOTOS);
                }
            });
        }

        /** 用手机自带的播放器打开 */
        @JavascriptInterface
        public boolean play(int id) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri("v" + id), "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                return true;
            } catch (RuntimeException e) {
                return false;
            }
        }

        /** 只移进系统回收站（或移回来），从不直接删除；系统会弹窗让用户确认。 */
        @JavascriptInterface
        public boolean trash(String ids, boolean restore) {
            try {
                List<Uri> uris = new ArrayList<Uri>();
                for (String x : ids.split(",")) uris.add(uri(x));
                startIntentSenderForResult(MediaStore.createTrashRequest(getContentResolver(), uris, !restore).getIntentSender(), TRASH, null, 0, 0, 0);
                return true;
            } catch (IntentSender.SendIntentException | RuntimeException e) {
                return false;
            }
        }
    }
}
