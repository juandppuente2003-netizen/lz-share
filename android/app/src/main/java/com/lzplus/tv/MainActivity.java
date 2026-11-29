package com.lzplus.tv;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.view.View;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;
import android.os.Build;
import android.provider.Settings;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Pantalla principal de LZ-SHARE para Android TV.
 * Carga la app (assets/index.html) en un WebView sin las restricciones de un navegador:
 * puede leer listas, servidores Xtream y complementos de cualquier sitio.
 * Las películas y series se abren en el reproductor nativo (PlayerActivity).
 */
public class MainActivity extends Activity {
    private WebView web;
    private InlinePlayer inline;
    private boolean inlineWas = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);

        WebView.setWebContentsDebuggingEnabled(true);   // permite revisar errores desde una computadora
        lastExitNotice();
        // Si la app se llega a cerrar por un error, se guarda el motivo para avisarte la próxima vez que la abras
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    java.io.StringWriter sw = new java.io.StringWriter(); e.printStackTrace(new java.io.PrintWriter(sw));
                    FileOutputStream fo = new FileOutputStream(new File(getFilesDir(), "ultimo-cierre.txt"));
                    fo.write(sw.toString().getBytes("UTF-8")); fo.close();
                } catch (Exception x) {}
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
        web = new WebView(this);
        web.setBackgroundColor(Color.TRANSPARENT);   // transparente: el video de la vista previa se ve por el hueco que deja la página
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);   // sin bloqueos de CORS
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setUserAgentString(s.getUserAgentString() + (getPackageName().endsWith(".movil") ? " LZPLUS-MOVIL/1.0" : " LZPLUS-TV/1.0"));   // la app de teléfono usa el diseño de celular
        s.setTextZoom(100);              // ignora el tamaño de letra del sistema (si no, la app se sale de la pantalla)
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);

        web.addJavascriptInterface(new Bridge(), "LZ");
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (url.startsWith("file:")) return false;
                if (url.startsWith("http:") || url.startsWith("https:")) { openExternal(url, null); return true; }
                if (url.startsWith("vlc://")) { openExternal(url.substring(6), "video/*"); return true; }
                return true;
            }
            // Si Android cierra la parte web (por falta de memoria mientras ves una película), la app se recupera sola en vez de cerrarse
            @Override
            public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                try { ((android.view.ViewGroup) view.getParent()).removeView(view); } catch (Exception e) {}
                try { view.destroy(); } catch (Exception e) {}
                new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() { public void run() { recreate(); } });
                return true;
            }
        });
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(7, 6, 14));   // mismo color de fondo que la app
        root.addView(web, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);
        inline = new InlinePlayer(this, root, web);
        web.requestFocus();
        web.loadUrl("file:///android_asset/index.html");
    }

    @Override
    public void onBackPressed() {
        // El botón Regresar del control lo maneja la app (cierra ventanas, sale de pantalla completa, etc.)
        web.evaluateJavascript("window.lzBack ? (lzBack(), 1) : 0", null);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 7 && data != null) {
            long pos = data.getLongExtra("pos", 0), dur = data.getLongExtra("dur", 0);
            if (data.getBooleanExtra("sleep", false)) { finish(); return; }   // temporizador para dormir: se apaga la app
            if (data.getBooleanExtra("pick", false)) { web.evaluateJavascript("window.lzProgress && lzProgress(" + pos + "," + dur + ",false," + data.getIntExtra("idx", -1) + "," + data.getLongExtra("startMs", -1) + "); window.lzPick && lzPick(" + pos + ")", null); return; }
            if (data.getBooleanExtra("failed", false)) web.evaluateJavascript("window.lzFailed && lzFailed()", null);
            else web.evaluateJavascript("window.lzProgress && lzProgress(" + pos + "," + dur + "," + data.getBooleanExtra("ended", false) + "," + data.getIntExtra("idx", -1) + "," + data.getLongExtra("startMs", -1) + ")", null);
        }
    }

    @Override
    protected void onPause() { super.onPause(); inlineWas = inline != null && inline.active; if (inline != null) inline.stop(); web.onPause(); }

    @Override
    protected void onResume() { super.onResume(); web.onResume(); if (inlineWas) { inlineWas = false; web.evaluateJavascript("window.lzInline && lzInline('resume',0)", null); } }

    @Override
    protected void onDestroy() { if (inline != null) inline.release(); web.destroy(); super.onDestroy(); }

    private void js(final String code) {
        runOnUiThread(new Runnable() { public void run() { web.evaluateJavascript(code, null); } });
    }

    private void downloadAndInstall(String url) {
        try {
            File dir = new File(getCacheDir(), "upd"); dir.mkdirs();
            File out = new File(dir, "LZ-SHARE.apk");
            HttpURLConnection c = null;
            for (int i = 0; i < 6; i++) {   // sigue las redirecciones de GitHub
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(15000); c.setReadTimeout(30000);
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) { url = c.getHeaderField("Location"); c.disconnect(); continue; }
                if (code != 200) throw new Exception("HTTP " + code);
                break;
            }
            long total = c.getContentLength(), done = 0; int last = -1;
            InputStream in = c.getInputStream(); FileOutputStream fo = new FileOutputStream(out);
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) {
                fo.write(buf, 0, n); done += n;
                int pct = total > 0 ? (int) (done * 100 / total) : -1;
                if (pct != last && pct % 5 == 0) { last = pct; js("window.lzUpdProgress && lzUpdProgress(" + pct + ")"); }
            }
            fo.close(); in.close(); c.disconnect();
            final File apk = out;
            runOnUiThread(new Runnable() { public void run() { install(apk); } });
        } catch (Exception e) {
            js("window.lzUpdProgress && lzUpdProgress(-2)");
        }
    }

    private void install(File apk) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                Toast.makeText(this, "Permite que LZ-SHARE instale apps y vuelve a intentar", Toast.LENGTH_LONG).show();
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
                js("window.lzUpdProgress && lzUpdProgress(-3)");
                return;
            }
            Intent i = new Intent(Intent.ACTION_VIEW);
            Uri u = Build.VERSION.SDK_INT >= 24 ? FileProvider.getUriForFile(this, getPackageName() + ".files", apk) : Uri.fromFile(apk);
            i.setDataAndType(u, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            js("window.lzUpdProgress && lzUpdProgress(101)");
        } catch (Exception e) {
            js("window.lzUpdProgress && lzUpdProgress(-2)");
        }
    }

    private void openExternal(String url, String type) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            if (type != null) i.setDataAndType(Uri.parse(url), type); else i.setData(Uri.parse(url));
            startActivity(Intent.createChooser(i, "Abrir con"));
        } catch (Exception e) {
            Toast.makeText(this, "No hay una app para abrir esto (instala VLC)", Toast.LENGTH_LONG).show();
        }
    }

    /** Funciones que la app web puede llamar como window.LZ.xxx() */
    private class Bridge {
        @JavascriptInterface
        public boolean isNative() { return true; }

        /** Descarga la APK nueva y abre el instalador de Android */
        @JavascriptInterface
        public void update(final String url) {
            new Thread(new Runnable() { public void run() { downloadAndInstall(url); } }).start();
        }

        /** TV en vivo dentro de la vista previa. json: {"opts": [{"url","ref","ua"}]} */
        @JavascriptInterface
        public void inlinePlay(final String json) { runOnUiThread(new Runnable() { public void run() { inline.play(json); } }); }

        @JavascriptInterface
        public void inlineRect(final double x, final double y, final double w, final double h, final double vw, final double vh) {
            runOnUiThread(new Runnable() { public void run() {
                // de medidas de la página a pixeles reales de la pantalla
                double sx = vw > 0 ? web.getWidth() / vw : 1, sy = vh > 0 ? web.getHeight() / vh : 1;
                inline.rect((int) Math.round(x * sx), (int) Math.round(y * sy), (int) Math.round(w * sx), (int) Math.round(h * sy));
            } });
        }

        @JavascriptInterface
        public void inlineStop() { runOnUiThread(new Runnable() { public void run() { inline.stop(); } }); }

        @JavascriptInterface
        public void exit() { runOnUiThread(new Runnable() { public void run() { finish(); } }); }

        @JavascriptInterface
        public void openExternal(final String url) {
            runOnUiThread(new Runnable() { public void run() { MainActivity.this.openExternal(url, "video/*"); } });
        }

        /** json: {"title": "...", "opts": [{"url": "...", "ref": "...", "ua": "..."}], "sub": "url", "subLang": "es"} */
        @JavascriptInterface
        public void play(final String json) {
            runOnUiThread(new Runnable() {
                public void run() {
                    if (inline != null) inline.stop();   // un solo reproductor a la vez
                    Intent i = new Intent(MainActivity.this, PlayerActivity.class);
                    PlayerActivity.pending = json;   // por memoria: con subtítulos el texto es grande y Android cierra la app si va en el Intent (límite ~1 MB)
                    i.putExtra("data", "");
                    startActivityForResult(i, 7);
                }
            });
        }
    }

    // Aviso al abrir: por qué se cerró la última vez (error, memoria o congelada)
    private void lastExitNotice() {
        String msg = null;
        try {
            File f = new File(getFilesDir(), "ultimo-cierre.txt");
            if (f.exists()) {
                byte[] buf = new byte[(int) Math.min(f.length(), 4000)];
                java.io.FileInputStream in = new java.io.FileInputStream(f); int n = in.read(buf); in.close(); f.delete();
                String s = new String(buf, 0, Math.max(0, n), "UTF-8"); String[] ls = s.split("\n");
                msg = "La app se cerró la última vez por un error:\n" + ls[0] + (ls.length > 1 ? "\n" + ls[1].trim() : "");
            }
        } catch (Exception e) {}
        if (msg == null && Build.VERSION.SDK_INT >= 30) {
            try {
                android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
                java.util.List<android.app.ApplicationExitInfo> l = am.getHistoricalProcessExitReasons(getPackageName(), 0, 1);
                android.content.SharedPreferences sp = getSharedPreferences("lz", MODE_PRIVATE);
                if (l != null && !l.isEmpty() && l.get(0).getTimestamp() > sp.getLong("exitSeen", 0)) {
                    android.app.ApplicationExitInfo x = l.get(0);
                    sp.edit().putLong("exitSeen", x.getTimestamp()).apply();
                    int r = x.getReason();
                    if (r == android.app.ApplicationExitInfo.REASON_LOW_MEMORY) msg = "La app se cerró la última vez porque el aparato se quedó sin memoria.";
                    else if (r == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE) msg = "La app se cerró la última vez por un error del sistema (" + x.getDescription() + ").";
                    else if (r == android.app.ApplicationExitInfo.REASON_ANR) msg = "La app se cerró la última vez porque se congeló.";
                    else if (r == android.app.ApplicationExitInfo.REASON_CRASH) msg = "La app se cerró la última vez por un error (" + x.getDescription() + ").";
                }
            } catch (Exception e) {}
        }
        if (msg != null) { final String m2 = msg; new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() { public void run() { Toast.makeText(MainActivity.this, m2 + "\nToma foto de este aviso.", Toast.LENGTH_LONG).show(); } }, 2500); }
    }
}
