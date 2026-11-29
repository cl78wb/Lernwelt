package de.tubeplus.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.TextView;
import android.widget.Toast;
import android.app.PictureInPictureParams;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Rational;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final String HOME = "https://m.youtube.com/";
    private static WeakReference<MainActivity> current = new WeakReference<>(null);

    private FrameLayout root;
    private WebView web;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private String injectJs = "";
    private volatile boolean playing;
    private TextView downloadBtn;
    private String currentVideoId;

    /**
     * WebView, die sich nie als „unsichtbar“ meldet. Sonst pausiert Chromium das Video,
     * sobald die App in den Hintergrund geht oder der Bildschirm ausgeht.
     */
    static final class BackgroundWebView extends WebView {
        BackgroundWebView(Context c) { super(c); }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(View.VISIBLE);
        }

        @Override
        protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, View.VISIBLE);
        }
    }

    /** Steuerbefehl aus Benachrichtigung / Sperrbildschirm an den Player weiterreichen. */
    static void control(final String cmd) {
        final MainActivity a = current.get();
        if (a == null || a.web == null) return;
        a.runOnUiThread(new Runnable() {
            @Override public void run() {
                a.web.evaluateJavascript("window.__tubePlusCtl && window.__tubePlusCtl." + cmd + ";", null);
            }
        });
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        current = new WeakReference<>(this);
        injectJs = readAsset("inject.js");

        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        web = new BackgroundWebView(this);
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        addDownloadButton();
        setContentView(root);

        setupWebView();

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 2);
        }

        if (savedInstanceState != null) {
            web.restoreState(savedInstanceState);
        } else {
            String url = urlFromIntent(getIntent());
            web.loadUrl(url != null ? url : HOME);
        }
    }

    private void setupWebView() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportMultipleWindows(false);
        // "wv"-Kennung entfernen, damit YouTube/Google die App wie Chrome behandeln
        String ua = s.getUserAgentString()
                .replace("; wv)", ")")
                .replaceAll("Version/\\d+\\.\\d+ ", "");
        s.setUserAgentString(ua);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);

        web.addJavascriptInterface(new Bridge(), "TubePlus");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (AdBlocker.shouldBlock(request.getUrl())) return AdBlocker.emptyResponse();
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                String scheme = u.getScheme() == null ? "" : u.getScheme();
                String host = u.getHost() == null ? "" : u.getHost();
                if (scheme.equals("intent") || scheme.equals("vnd.youtube")) {
                    String url = extractYoutubeUrl(u.toString());
                    if (url != null) view.loadUrl(url);
                    return true;
                }
                if (!scheme.startsWith("http")) return true;
                if (host.endsWith("youtube.com") || host.endsWith("youtu.be") || host.endsWith("google.com")
                        || host.endsWith("google.de") || host.endsWith("gstatic.com") || host.endsWith("youtube-nocookie.com")) {
                    return false;
                }
                // fremde Links im normalen Browser öffnen
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                } catch (ActivityNotFoundException ignored) {}
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                view.evaluateJavascript(injectJs, null);
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                view.evaluateJavascript(injectJs, null);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(injectJs, null);
                updateDownloadButton(url);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                // YouTube wechselt Seiten ohne Neuladen -> hier die Video-ID mitverfolgen
                updateDownloadButton(url);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) { callback.onCustomViewHidden(); return; }
                customView = view;
                customViewCallback = callback;
                web.setVisibility(View.GONE);
                downloadBtn.setVisibility(View.GONE);
                root.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                setFullscreenUi(true);
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            }

            @Override
            public void onHideCustomView() {
                if (customView == null) return;
                root.removeView(customView);
                customView = null;
                web.setVisibility(View.VISIBLE);
                updateDownloadButton(web.getUrl());
                setFullscreenUi(false);
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                if (customViewCallback != null) customViewCallback.onCustomViewHidden();
                customViewCallback = null;
            }
        });
    }

    private void setFullscreenUi(boolean on) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            if (on) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            } else {
                c.show(WindowInsets.Type.systemBars());
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(on
                    ? View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    : View.SYSTEM_UI_FLAG_VISIBLE);
        }
    }

    /** Wird vom eingeschleusten Skript aufgerufen, wenn das Video startet/pausiert. */
    private class Bridge {
        @JavascriptInterface
        public void onState(final boolean isPlaying, final String title) {
            runOnUiThread(new Runnable() { @Override public void run() {
                boolean changed = isPlaying != playing;
                playing = isPlaying;
                web.setKeepScreenOn(isPlaying);
                if (isPlaying || changed) PlaybackService.update(MainActivity.this, isPlaying, title);
                if (Build.VERSION.SDK_INT >= 31) {
                    // Bild-im-Bild automatisch beim Verlassen, solange ein Video im Vollbild läuft
                    try {
                        setPictureInPictureParams(pipParams(isPlaying && customView != null));
                    } catch (Exception ignored) {}
                }
            }});
        }
    }

    private PictureInPictureParams pipParams(boolean autoEnter) {
        PictureInPictureParams.Builder b = new PictureInPictureParams.Builder().setAspectRatio(new Rational(16, 9));
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(autoEnter).setSeamlessResizeEnabled(true);
        return b.build();
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        // Wie Brave: Vollbild-Video -> Bild-im-Bild, sonst läuft der Ton im Hintergrund weiter
        if (playing && customView != null && Build.VERSION.SDK_INT < 31) {
            try { enterPictureInPictureMode(pipParams(false)); } catch (Exception ignored) {}
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip, Configuration newConfig) {
        super.onPictureInPictureModeChanged(inPip, newConfig);
        if (!inPip && customView == null) setFullscreenUi(false);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (web != null) web.evaluateJavascript("window.__tubePlusCtl && window.__tubePlusCtl.setBackground(false);", null);
    }

    @Override
    protected void onStop() {
        super.onStop();
        // App geht in den Hintergrund: Wiedergabe absichern
        web.evaluateJavascript("window.__tubePlusCtl && window.__tubePlusCtl.setBackground(true);", null);
        web.onResume();
        web.resumeTimers();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Bewusst KEIN web.onPause()/pauseTimers(): so läuft die Wiedergabe im Hintergrund weiter.
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String url = urlFromIntent(intent);
        if (url != null) web.loadUrl(url);
    }

    @Override
    public void onBackPressed() {
        if (customView != null) {
            web.getWebChromeClient().onHideCustomView();
        } else if (web.canGoBack()) {
            web.goBack();
        } else {
            moveTaskToBack(true); // App nicht beenden -> Musik läuft weiter
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        web.saveState(outState);
    }

    @Override
    protected void onDestroy() {
        if (isFinishing()) PlaybackService.stop(this);
        if (current.get() == this) current = new WeakReference<>(null);
        root.removeAllViews();
        web.destroy();
        super.onDestroy();
    }

    // ---------- Download ----------

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void addDownloadButton() {
        downloadBtn = new TextView(this);
        downloadBtn.setText("⬇");
        downloadBtn.setTextSize(24);
        downloadBtn.setTextColor(Color.WHITE);
        downloadBtn.setGravity(Gravity.CENTER);
        downloadBtn.setContentDescription("Herunterladen");
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0xFFE52D27);
        downloadBtn.setBackground(bg);
        downloadBtn.setElevation(dp(6));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM | Gravity.END);
        lp.setMargins(0, 0, dp(16), dp(72));
        downloadBtn.setVisibility(View.GONE);
        downloadBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startDownloadFlow(); }
        });
        root.addView(downloadBtn, lp);
    }

    private void updateDownloadButton(String url) {
        currentVideoId = videoIdOf(url);
        if (downloadBtn != null) {
            downloadBtn.setVisibility(currentVideoId != null && customView == null ? View.VISIBLE : View.GONE);
        }
    }

    static String videoIdOf(String url) {
        if (url == null) return null;
        Matcher m = Pattern.compile("(?:[?&]v=|/shorts/|youtu\\.be/|/live/)([\\w-]{11})").matcher(url);
        return m.find() ? m.group(1) : null;
    }

    private void startDownloadFlow() {
        final String id = currentVideoId;
        if (id == null) return;
        final AlertDialog loading = new AlertDialog.Builder(this)
                .setTitle("Herunterladen")
                .setMessage("Verfügbare Formate werden geladen …")
                .setCancelable(true)
                .show();
        web.evaluateJavascript("window.__tubePlusCtl ? window.__tubePlusCtl.visitorData() : ''",
                new android.webkit.ValueCallback<String>() {
                    @Override public void onReceiveValue(String raw) {
                        final String visitor = raw == null ? "" : raw.replace("\"", "");
                        new Thread(new Runnable() {
                            @Override public void run() {
                                try {
                                    final YtExtractor.Result r = YtExtractor.fetch(id, visitor);
                                    runOnUiThread(new Runnable() { @Override public void run() {
                                        if (!loading.isShowing()) return;
                                        loading.dismiss();
                                        chooseFormat(r);
                                    }});
                                } catch (final Exception e) {
                                    runOnUiThread(new Runnable() { @Override public void run() {
                                        loading.dismiss();
                                        new AlertDialog.Builder(MainActivity.this)
                                                .setTitle("Download nicht möglich")
                                                .setMessage(String.valueOf(e.getMessage()))
                                                .setPositiveButton("OK", null)
                                                .show();
                                    }});
                                }
                            }
                        }).start();
                    }
                });
    }

    private void chooseFormat(final YtExtractor.Result r) {
        String[] labels = new String[r.options.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = r.options.get(i).label;
        new AlertDialog.Builder(this)
                .setTitle(r.title)
                .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        DownloadService.start(MainActivity.this, r.title, r.options.get(which));
                        Toast.makeText(MainActivity.this, "Download gestartet – Fortschritt in der Benachrichtigung",
                                Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    // ---------- Hilfsfunktionen ----------

    private String urlFromIntent(Intent intent) {
        if (intent == null) return null;
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            return normalize(intent.getData().toString());
        }
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            String text = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (text != null) {
                Matcher m = Pattern.compile("https?://\\S+").matcher(text);
                if (m.find()) return normalize(m.group());
            }
        }
        return null;
    }

    private static String normalize(String url) {
        Matcher shortLink = Pattern.compile("youtu\\.be/([\\w-]{6,})").matcher(url);
        if (shortLink.find()) return "https://m.youtube.com/watch?v=" + shortLink.group(1);
        return url.replace("://www.youtube.com", "://m.youtube.com").replace("://youtube.com", "://m.youtube.com");
    }

    private static String extractYoutubeUrl(String raw) {
        Matcher v = Pattern.compile("[?&/]v[=/]([\\w-]{6,})|watch\\?v=([\\w-]{6,})|vnd\\.youtube:([\\w-]{6,})").matcher(raw);
        if (v.find()) {
            for (int i = 1; i <= v.groupCount(); i++) {
                if (v.group(i) != null) return "https://m.youtube.com/watch?v=" + v.group(i);
            }
        }
        Matcher fb = Pattern.compile("S\\.browser_fallback_url=([^;]+)").matcher(raw);
        if (fb.find()) return Uri.decode(fb.group(1));
        return null;
    }

    private String readAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } catch (Exception e) {
            return "";
        }
    }
}
