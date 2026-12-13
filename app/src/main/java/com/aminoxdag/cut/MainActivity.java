package com.aminoxdag.cut;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.webkit.WebViewAssetLoader;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

public class MainActivity extends Activity {
    private static final int FILE_CHOOSER_REQUEST = 1001;
    private static final String APP_URL =
            "https://appassets.androidplatform.net/assets/index.html";

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        WebViewAssetLoader assetLoader = new WebViewAssetLoader.Builder()
                .setDomain("appassets.androidplatform.net")
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        webView = new WebView(this);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

        webView.addJavascriptInterface(new Bridge(), "AndroidBridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(
                    WebView view, WebResourceRequest request) {
                return assetLoader.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(
                    WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                if ("appassets.androidplatform.net".equals(url.getHost())) {
                    return false;
                }
                startActivity(new Intent(Intent.ACTION_VIEW, url));
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (APP_URL.equals(url)) {
                    view.evaluateJavascript(BRIDGE_SCRIPT, null);
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(
                    WebView view,
                    ValueCallback<Uri[]> callback,
                    FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                Intent intent = params.createIntent();
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try {
                    startActivityForResult(intent, FILE_CHOOSER_REQUEST);
                    return true;
                } catch (Exception e) {
                    filePathCallback = null;
                    return false;
                }
            }
        });

        webView.loadUrl(APP_URL);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != FILE_CHOOSER_REQUEST || filePathCallback == null) {
            return;
        }
        Uri[] result = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
        filePathCallback.onReceiveValue(result);
        filePathCallback = null;
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    private void toast(String message) {
        runOnUiThread(() -> Toast.makeText(this, message, Toast.LENGTH_LONG).show());
    }

    private class Bridge {
        private OutputStream output;
        private Uri pendingUri;
        private File shareFile;
        private String mode = "save";

        @JavascriptInterface
        public synchronized void begin(String filename, String requestedMode) {
            closeQuietly();
            mode = "share".equals(requestedMode) ? "share" : "save";
            String safeName = filename == null || filename.trim().isEmpty()
                    ? "mix.mp4"
                    : new File(filename).getName();
            try {
                if ("share".equals(mode)) {
                    File dir = new File(getCacheDir(), "shared");
                    if (!dir.exists() && !dir.mkdirs()) {
                        throw new IllegalStateException("Could not create share directory");
                    }
                    shareFile = new File(dir, safeName);
                    output = new FileOutputStream(shareFile);
                } else {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Downloads.DISPLAY_NAME, safeName);
                    values.put(MediaStore.Downloads.MIME_TYPE, "video/mp4");
                    values.put(
                            MediaStore.Downloads.RELATIVE_PATH,
                            Environment.DIRECTORY_DOWNLOADS + "/Cut");
                    values.put(MediaStore.Downloads.IS_PENDING, 1);
                    ContentResolver resolver = getContentResolver();
                    pendingUri = resolver.insert(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (pendingUri == null) {
                        throw new IllegalStateException("Could not create download");
                    }
                    output = resolver.openOutputStream(pendingUri);
                }
            } catch (Exception e) {
                fail();
                toast("تعذّر بدء حفظ الفيديو");
            }
        }

        @JavascriptInterface
        public synchronized void append(String base64Chunk) {
            if (output == null || base64Chunk == null) {
                return;
            }
            try {
                output.write(Base64.decode(base64Chunk, Base64.DEFAULT));
            } catch (Exception e) {
                fail();
                toast("تعذّر حفظ الفيديو");
            }
        }

        @JavascriptInterface
        public synchronized void finish() {
            try {
                if (output != null) {
                    output.flush();
                    output.close();
                    output = null;
                }
                if ("share".equals(mode) && shareFile != null) {
                    Uri uri = FileProvider.getUriForFile(
                            MainActivity.this,
                            getPackageName() + ".fileprovider",
                            shareFile);
                    Intent share = new Intent(Intent.ACTION_SEND);
                    share.setType("video/mp4");
                    share.putExtra(Intent.EXTRA_STREAM, uri);
                    share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    runOnUiThread(() -> startActivity(
                            Intent.createChooser(share, "حفظ في الصور")));
                } else if (pendingUri != null) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Downloads.IS_PENDING, 0);
                    getContentResolver().update(pendingUri, values, null, null);
                    pendingUri = null;
                    toast("حُفظ الفيديو في التنزيلات/Cut");
                }
            } catch (Exception e) {
                fail();
                toast("تعذّر إكمال حفظ الفيديو");
            }
        }

        @JavascriptInterface
        public synchronized void fail() {
            closeQuietly();
            if (pendingUri != null) {
                getContentResolver().delete(pendingUri, null, null);
                pendingUri = null;
            }
            if (shareFile != null && shareFile.exists()) {
                shareFile.delete();
            }
        }

        private void closeQuietly() {
            if (output != null) {
                try {
                    output.close();
                } catch (Exception ignored) {
                }
                output = null;
            }
        }
    }

    private static final String BRIDGE_SCRIPT = """
            (() => {
              if (window.__cutBridgeInstalled) return;
              window.__cutBridgeInstalled = true;
              const send = async (mode) => {
                const link = document.getElementById('dl');
                if (!link || !link.href) return;
                const blob = await (await fetch(link.href)).blob();
                AndroidBridge.begin(link.download || 'mix.mp4', mode);
                const reader = blob.stream().getReader();
                while (true) {
                  const {done, value} = await reader.read();
                  if (done) break;
                  let binary = '';
                  for (let i = 0; i < value.length; i += 32768) {
                    binary += String.fromCharCode(...value.subarray(i, i + 32768));
                  }
                  AndroidBridge.append(btoa(binary));
                }
                AndroidBridge.finish();
              };
              const download = document.getElementById('dl');
              if (download) {
                download.addEventListener('click', (event) => {
                  event.preventDefault();
                  send('save').catch(() => AndroidBridge.fail());
                }, true);
              }
              const share = document.getElementById('share');
              if (share) {
                share.hidden = false;
                share.addEventListener('click', (event) => {
                  event.preventDefault();
                  event.stopImmediatePropagation();
                  send('share').catch(() => AndroidBridge.fail());
                }, true);
              }
            })();
            """;
}
