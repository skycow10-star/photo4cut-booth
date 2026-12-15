package kr.photo4cut.booth;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.YuvImage;
import android.graphics.pdf.PdfDocument;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbInterface;
import android.net.Uri;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.print.pdf.PrintedPdfDocument;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Log;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.herohan.uvcapp.CameraException;
import com.herohan.uvcapp.CameraHelper;
import com.herohan.uvcapp.ICameraHelper;
import com.serenegiant.usb.IFrameCallback;
import com.serenegiant.usb.Size;
import com.serenegiant.usb.UVCCamera;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.List;

/**
 * 네컷 포토부스 앱.
 * 화면은 웹사이트(GitHub Pages)를 그대로 띄우고, 앱은 USB 캡처카드 읽기 · 인쇄 · 갤러리 저장만 맡는다.
 * 웹 쪽에서는 window.BoothApp 으로 이 기능들을 부른다.
 */
public class MainActivity extends AppCompatActivity {
    static final String TAG = "Booth";
    static final String HOST = "skycow10-star.github.io";
    static final String HOME = "https://" + HOST + "/photo4cut-booth/";

    WebView web;
    final Handler ui = new Handler(Looper.getMainLooper());

    // 파일 고르기(로고) · 권한
    ValueCallback<Uri[]> fileCb;
    PermissionRequest pendingWebPerm;
    ActivityResultLauncher<Intent> pickLauncher;
    ActivityResultLauncher<String> camPermLauncher;

    // USB 캡처카드
    ICameraHelper cam;
    volatile boolean devAttached = false, camOpen = false;
    volatile String devName = "";
    volatile int camW = 0, camH = 0, wantW = 1920, wantH = 1080;
    volatile byte[] lastJpeg;
    volatile int seq = 0;
    volatile String lastErr = "";
    long lastEnc = 0;
    byte[] nv;
    final ByteArrayOutputStream jpgBuf = new ByteArrayOutputStream(512 * 1024);
    long backAt = 0;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

        pickLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
            Uri[] res = WebChromeClient.FileChooserParams.parseResult(r.getResultCode(), r.getData());
            if (fileCb != null) fileCb.onReceiveValue(res);
            fileCb = null;
        });
        camPermLauncher = registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (pendingWebPerm != null) {
                if (granted) pendingWebPerm.grant(pendingWebPerm.getResources());
                else pendingWebPerm.deny();
                pendingWebPerm = null;
            }
            startUsb();
        });

        WebView.setWebContentsDebuggingEnabled(true);
        web = new WebView(this);
        web.setBackgroundColor(0xff000000);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setUserAgentString(s.getUserAgentString() + " Photo4cutApp/1");
        web.addJavascriptInterface(new Bridge(), "BoothApp");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (HOST.equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError err) {
                if (req.isForMainFrame()) {
                    String html = "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'></head>"
                            + "<body style='background:#111;color:#eee;font-family:sans-serif;display:flex;flex-direction:column;"
                            + "align-items:center;justify-content:center;height:100vh;margin:0;text-align:center;font-size:20px'>"
                            + "<p>포토부스 화면을 불러오지 못했어요.</p>"
                            + "<p style='font-size:16px;color:#aaa'>처음 한 번은 인터넷(와이파이)에 연결해서 열어 주세요.<br>그다음부터는 인터넷 없이도 열려요.</p>"
                            + "<button style='font-size:20px;padding:14px 28px;border-radius:14px;border:0;margin-top:16px' "
                            + "onclick=\"location.href='" + HOME + "'\">다시 시도</button></body></html>";
                    v.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
                }
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest req) {
                ui.post(() -> {
                    if (ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.CAMERA)
                            == PackageManager.PERMISSION_GRANTED) {
                        req.grant(req.getResources());
                    } else {
                        pendingWebPerm = req;
                        camPermLauncher.launch(Manifest.permission.CAMERA);
                    }
                });
            }

            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("image/*");
                try {
                    pickLauncher.launch(i);
                } catch (Exception e) {
                    fileCb = null;
                    return false;
                }
                return true;
            }
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                long now = SystemClock.uptimeMillis();
                if (now - backAt < 2000) {
                    finish();
                } else {
                    backAt = now;
                    Toast.makeText(MainActivity.this, "한 번 더 누르면 앱을 닫아요", Toast.LENGTH_SHORT).show();
                }
            }
        });

        web.loadUrl(HOME);

        // USB 캡처카드를 쓰려면 안드로이드 10부터 카메라 권한이 있어야 한다
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startUsb();
        } else {
            camPermLauncher.launch(Manifest.permission.CAMERA);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
            c.hide(WindowInsetsCompat.Type.systemBars());
            c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    @Override
    protected void onDestroy() {
        if (cam != null) {
            try { cam.release(); } catch (Exception ignored) { }
            cam = null;
        }
        if (web != null) web.destroy();
        super.onDestroy();
    }

    /* ---------------- USB 캡처카드 ---------------- */

    static boolean isVideo(UsbDevice d) {
        if (d.getDeviceClass() == 14) return true;
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface it = d.getInterface(i);
            if (it.getInterfaceClass() == 14) return true;
        }
        return false;
    }

    void js(String state) {
        ui.post(() -> {
            if (web != null) web.evaluateJavascript("window.onBoothUsb&&window.onBoothUsb('" + state + "')", null);
        });
    }

    void startUsb() {
        if (cam != null) return;
        try {
            cam = new CameraHelper();
        } catch (Throwable t) {
            Log.e(TAG, "CameraHelper", t);
            lastErr = "init: " + t;
            return;
        }
        cam.setStateCallback(new ICameraHelper.StateCallback() {
            @Override
            public void onAttach(UsbDevice d) {
                if (!isVideo(d)) return;
                devAttached = true;
                devName = d.getProductName() != null ? d.getProductName() : "USB 캡처카드";
                js("attach");
                cam.selectDevice(d); // 처음이면 '허용' 창이 뜬다
            }

            @Override
            public void onDeviceOpen(UsbDevice d, boolean isFirstOpen) {
                cam.openCamera();
            }

            @Override
            public void onCameraOpen(UsbDevice d) {
                applySize();
                camOpen = true;
                js("open");
            }

            @Override
            public void onCameraClose(UsbDevice d) {
                camOpen = false;
                js("close");
            }

            @Override
            public void onDeviceClose(UsbDevice d) { }

            @Override
            public void onDetach(UsbDevice d) {
                if (!isVideo(d)) return;
                devAttached = false;
                camOpen = false;
                lastJpeg = null;
                js("detach");
            }

            @Override
            public void onCancel(UsbDevice d) {
                lastErr = "denied";
                js("denied");
            }

            @Override
            public void onError(UsbDevice d, CameraException e) {
                Log.e(TAG, "camera error", e);
                lastErr = "error: " + e.getMessage();
                js("error");
            }
        });
    }

    /** 원하는 해상도에 가장 가까운 MJPEG 크기를 골라 미리보기를 시작한다. */
    void applySize() {
        if (cam == null) return;
        try {
            List<Size> list = cam.getSupportedSizeList();
            Size pick = null;
            if (list != null) {
                // 1) MJPEG 중 딱 맞는 크기 2) MJPEG 중 원하는 너비 이상에서 가장 작은 것 3) 아무거나 가장 큰 것
                for (Size z : list) if (z.type == UVCCamera.UVC_VS_FRAME_MJPEG && z.width == wantW && z.height == wantH) pick = z;
                if (pick == null) for (Size z : list)
                    if (z.type == UVCCamera.UVC_VS_FRAME_MJPEG && z.width >= wantW && (pick == null || z.width < pick.width)) pick = z;
                if (pick == null) for (Size z : list)
                    if (z.type == UVCCamera.UVC_VS_FRAME_MJPEG && (pick == null || z.width > pick.width)) pick = z;
                if (pick == null) for (Size z : list)
                    if (pick == null || z.width * z.height > pick.width * pick.height) pick = z;
            }
            try { cam.stopPreview(); } catch (Exception ignored) { }
            if (pick != null) cam.setPreviewSize(pick);
            Size cur = cam.getPreviewSize();
            if (cur != null) { camW = cur.width; camH = cur.height; }
            else if (pick != null) { camW = pick.width; camH = pick.height; }
            cam.setFrameCallback(frameCb, UVCCamera.PIXEL_FORMAT_NV21);
            cam.startPreview();
        } catch (Exception e) {
            Log.e(TAG, "applySize", e);
            lastErr = "size: " + e;
        }
    }

    /** 캡처카드에서 들어온 화면을 JPEG로 바꿔 둔다. 웹이 BoothApp.frame()으로 가져간다. */
    final IFrameCallback frameCb = new IFrameCallback() {
        @Override
        public void onFrame(ByteBuffer frame) {
            long now = SystemClock.uptimeMillis();
            int w = camW, h = camH;
            int minGap = (w * h > 1280 * 720) ? 45 : 30; // 1080p는 초당 약 20장, 720p는 약 30장
            if (now - lastEnc < minGap || w == 0) return;
            int n = frame.remaining();
            if (n < w * h * 3 / 2) return;
            if (nv == null || nv.length != n) nv = new byte[n];
            frame.get(nv);
            try {
                YuvImage yi = new YuvImage(nv, ImageFormat.NV21, w, h, null);
                jpgBuf.reset();
                yi.compressToJpeg(new Rect(0, 0, w, h), 88, jpgBuf);
                lastJpeg = jpgBuf.toByteArray();
                seq++;
                lastEnc = now;
            } catch (Exception e) {
                lastErr = "jpeg: " + e;
            }
        }
    };

    /* ---------------- 웹에서 부르는 기능 ---------------- */

    class Bridge {
        @JavascriptInterface
        public String info() {
            try {
                JSONObject o = new JSONObject();
                o.put("device", devAttached);
                o.put("open", camOpen);
                o.put("name", devName);
                o.put("w", camW);
                o.put("h", camH);
                o.put("seq", seq);
                o.put("err", lastErr);
                o.put("version", BuildConfigHelper.version(MainActivity.this));
                return o.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public int seq() { return seq; }

        @JavascriptInterface
        public String frame() {
            byte[] b = lastJpeg;
            return b == null ? "" : Base64.encodeToString(b, Base64.NO_WRAP);
        }

        @JavascriptInterface
        public void setSize(int w, int h) {
            if (w <= 0 || h <= 0 || (w == wantW && h == wantH)) return;
            wantW = w;
            wantH = h;
            if (camOpen) ui.post(MainActivity.this::applySize);
        }

        @JavascriptInterface
        public void reconnect() {
            ui.post(() -> {
                if (cam == null) { startUsb(); return; }
                try {
                    List<UsbDevice> l = cam.getDeviceList();
                    if (l != null) for (UsbDevice d : l) if (isVideo(d)) { cam.selectDevice(d); break; }
                } catch (Exception e) {
                    lastErr = "reconnect: " + e;
                }
            });
        }

        @JavascriptInterface
        public boolean saveImage(String b64, String name, String mime) {
            try {
                byte[] data = Base64.decode(b64, Base64.DEFAULT);
                ContentValues v = new ContentValues();
                v.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                v.put(MediaStore.Images.Media.MIME_TYPE, mime);
                v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/네컷포토부스");
                Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                if (uri == null) return false;
                try (OutputStream o = getContentResolver().openOutputStream(uri)) {
                    o.write(data);
                }
                return true;
            } catch (Exception e) {
                Log.e(TAG, "save", e);
                return false;
            }
        }

        /** 같은 와이파이의 프린터 찾기(약 5초). 결과는 window.onBoothPrinters(JSON 문자열) */
        @JavascriptInterface
        public void findPrinters() { ui.post(MainActivity.this::discoverPrinters); }

        /** 프린터 연결 확인. 결과는 window.onBoothPrinterCheck(ok, 이름, 주소) */
        @JavascriptInterface
        public void checkPrinter(String url) {
            new Thread(() -> {
                try {
                    Ipp.Resp r = Ipp.getAttributes(url);
                    String name = r.first("printer-make-and-model");
                    if (name.isEmpty()) name = r.first("printer-info");
                    if (name.isEmpty()) name = r.first("printer-name");
                    jsCall("onBoothPrinterCheck", "true," + JSONObject.quote(name) + "," + JSONObject.quote(url));
                } catch (Exception e) {
                    Log.e(TAG, "checkPrinter", e);
                    jsCall("onBoothPrinterCheck", "false," + JSONObject.quote(String.valueOf(e.getMessage())) + "," + JSONObject.quote(url));
                }
            }).start();
        }

        /** 인쇄 창 없이 프린터로 바로 보내기. 결과는 window.onBoothPrint(ok, 메시지) */
        @JavascriptInterface
        public void printDirect(String b64, boolean a4, String url) {
            new Thread(() -> {
                String msg;
                boolean ok = false;
                try {
                    byte[] png = Base64.decode(b64, Base64.DEFAULT);
                    Bitmap bmp = BitmapFactory.decodeByteArray(png, 0, png.length);
                    if (bmp == null) throw new IOException("그림을 읽지 못했어요");
                    Ipp.Resp caps = Ipp.getAttributes(url);
                    List<String> fmts = caps.strs("document-format-supported");
                    byte[] doc;
                    String fmt;
                    if (fmts.isEmpty() || fmts.contains("image/jpeg")) {
                        ByteArrayOutputStream bo = new ByteArrayOutputStream();
                        bmp.compress(Bitmap.CompressFormat.JPEG, 95, bo);
                        doc = bo.toByteArray();
                        fmt = "image/jpeg";
                    } else if (fmts.contains("application/pdf")) {
                        doc = bitmapPdf(bmp, a4);
                        fmt = "application/pdf";
                    } else {
                        throw new IOException("이 프린터는 바로 인쇄 형식을 지원하지 않아요");
                    }
                    Ipp.Resp r = Ipp.printJob(url, doc, fmt, a4, caps);
                    ok = r.ok();
                    msg = ok ? "" : ("프린터 응답 " + Integer.toHexString(r.status) + " " + r.first("status-message"));
                } catch (Exception e) {
                    Log.e(TAG, "printDirect", e);
                    msg = String.valueOf(e.getMessage());
                }
                jsCall("onBoothPrint", ok + "," + JSONObject.quote(msg));
            }).start();
        }

        @JavascriptInterface
        public void printImage(String b64, boolean a4) {
            try {
                byte[] data = Base64.decode(b64, Base64.DEFAULT);
                Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
                if (bmp == null) return;
                ui.post(() -> doPrint(bmp, a4));
            } catch (Exception e) {
                Log.e(TAG, "print", e);
            }
        }
    }

    /* ---------------- 인쇄 ---------------- */

    void jsCall(String fn, String args) {
        ui.post(() -> {
            if (web != null) web.evaluateJavascript("window." + fn + "&&window." + fn + "(" + args + ")", null);
        });
    }

    static byte[] bitmapPdf(Bitmap bmp, boolean a4) throws IOException {
        int pw = a4 ? 595 : 288, ph = a4 ? 842 : 432; // 1/72인치 단위
        PdfDocument doc = new PdfDocument();
        try {
            PdfDocument.Page page = doc.startPage(new PdfDocument.PageInfo.Builder(pw, ph, 1).create());
            float bw = bmp.getWidth(), bh = bmp.getHeight();
            float k = Math.min(pw / bw, ph / bh);
            float dx = (pw - bw * k) / 2f, dy = (ph - bh * k) / 2f;
            page.getCanvas().drawBitmap(bmp, null, new RectF(dx, dy, dx + bw * k, dy + bh * k), new Paint(Paint.FILTER_BITMAP_FLAG));
            doc.finishPage(page);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            doc.writeTo(bo);
            return bo.toByteArray();
        } finally {
            doc.close();
        }
    }

    /* 와이파이 프린터 찾기 (mDNS, _ipp._tcp) */
    NsdManager nsd;
    NsdManager.DiscoveryListener discL;
    final ArrayDeque<NsdServiceInfo> resolveQ = new ArrayDeque<>();
    boolean resolving = false;
    JSONArray foundPrinters;

    void discoverPrinters() {
        if (discL != null) return; // 이미 찾는 중
        nsd = (NsdManager) getSystemService(NSD_SERVICE);
        foundPrinters = new JSONArray();
        resolveQ.clear();
        resolving = false;
        discL = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String t, int e) { Log.e(TAG, "nsd start " + e); }
            @Override public void onStopDiscoveryFailed(String t, int e) { }
            @Override public void onDiscoveryStarted(String t) { }
            @Override public void onDiscoveryStopped(String t) { }
            @Override public void onServiceFound(NsdServiceInfo si) { ui.post(() -> { resolveQ.add(si); resolveNext(); }); }
            @Override public void onServiceLost(NsdServiceInfo si) { }
        };
        try {
            nsd.discoverServices("_ipp._tcp", NsdManager.PROTOCOL_DNS_SD, discL);
        } catch (Exception e) {
            Log.e(TAG, "discover", e);
        }
        ui.postDelayed(() -> {
            try { nsd.stopServiceDiscovery(discL); } catch (Exception ignored) { }
            discL = null;
            jsCall("onBoothPrinters", JSONObject.quote(foundPrinters.toString()));
        }, 6000);
    }

    @SuppressWarnings("deprecation")
    void resolveNext() {
        if (resolving || resolveQ.isEmpty() || nsd == null) return;
        resolving = true;
        NsdServiceInfo si = resolveQ.poll();
        try {
            nsd.resolveService(si, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo s, int e) {
                    ui.post(() -> { resolving = false; resolveNext(); });
                }

                @Override
                public void onServiceResolved(NsdServiceInfo s) {
                    ui.post(() -> {
                        try {
                            InetAddress h = s.getHost();
                            if (h != null) {
                                String host = h.getHostAddress();
                                if (h instanceof Inet6Address) {
                                    int pct = host.indexOf('%');
                                    if (pct > 0) host = host.substring(0, pct);
                                    host = "[" + host + "]";
                                }
                                String rp = "ipp/print";
                                byte[] rpb = s.getAttributes() != null ? s.getAttributes().get("rp") : null;
                                if (rpb != null && rpb.length > 0) rp = new String(rpb, "UTF-8");
                                String url = "http://" + host + ":" + s.getPort() + "/" + rp;
                                boolean dup = false;
                                for (int i = 0; i < foundPrinters.length(); i++)
                                    if (foundPrinters.getJSONObject(i).getString("name").equals(s.getServiceName())) dup = true;
                                if (!dup && !(h instanceof Inet6Address && hasV4(s.getServiceName()))) {
                                    JSONObject o = new JSONObject();
                                    o.put("name", s.getServiceName());
                                    o.put("host", host);
                                    o.put("url", url);
                                    foundPrinters.put(o);
                                }
                            }
                        } catch (Exception e) {
                            Log.e(TAG, "resolve", e);
                        }
                        resolving = false;
                        resolveNext();
                    });
                }
            });
        } catch (Exception e) {
            resolving = false;
        }
    }

    boolean hasV4(String name) {
        try {
            for (int i = 0; i < foundPrinters.length(); i++)
                if (foundPrinters.getJSONObject(i).getString("name").equals(name)) return true;
        } catch (Exception ignored) { }
        return false;
    }

    void doPrint(Bitmap bmp, boolean a4) {
        PrintManager pm = (PrintManager) getSystemService(PRINT_SERVICE);
        PrintAttributes attrs = new PrintAttributes.Builder()
                .setMediaSize(a4 ? PrintAttributes.MediaSize.ISO_A4 : PrintAttributes.MediaSize.NA_INDEX_4X6)
                .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .build();
        pm.print("네컷사진", new BitmapAdapter(bmp), attrs);
    }

    class BitmapAdapter extends PrintDocumentAdapter {
        final Bitmap bmp;
        PrintAttributes at;

        BitmapAdapter(Bitmap b) { bmp = b; }

        @Override
        public void onLayout(PrintAttributes oldAttributes, PrintAttributes newAttributes,
                             CancellationSignal cs, LayoutResultCallback cb, Bundle extras) {
            at = newAttributes;
            if (cs.isCanceled()) { cb.onLayoutCancelled(); return; }
            cb.onLayoutFinished(new PrintDocumentInfo.Builder("photo4cut.pdf")
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_PHOTO)
                    .setPageCount(1).build(), true);
        }

        @Override
        public void onWrite(PageRange[] pages, ParcelFileDescriptor dest, CancellationSignal cs, WriteResultCallback cb) {
            PrintedPdfDocument doc = new PrintedPdfDocument(MainActivity.this, at);
            try {
                PdfDocument.Page page = doc.startPage(0);
                Canvas c = page.getCanvas();
                float pw = page.getInfo().getPageWidth(), ph = page.getInfo().getPageHeight();
                float bw = bmp.getWidth(), bh = bmp.getHeight();
                float k = Math.min(pw / bw, ph / bh);
                float dx = (pw - bw * k) / 2f, dy = (ph - bh * k) / 2f;
                c.drawBitmap(bmp, null, new RectF(dx, dy, dx + bw * k, dy + bh * k), new Paint(Paint.FILTER_BITMAP_FLAG));
                doc.finishPage(page);
                try (FileOutputStream o = new FileOutputStream(dest.getFileDescriptor())) {
                    doc.writeTo(o);
                }
                cb.onWriteFinished(new PageRange[]{PageRange.ALL_PAGES});
            } catch (IOException e) {
                cb.onWriteFailed(e.toString());
            } finally {
                doc.close();
            }
        }
    }
}
