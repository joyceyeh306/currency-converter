package tw.ajo.bigcard.mobile;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;

import org.json.JSONObject;

public class MainActivity extends Activity {
    private WebView webView;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window w = getWindow();
        w.setStatusBarColor(Color.rgb(255,214,0));
        w.setNavigationBarColor(Color.WHITE);
        w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.WHITE);
        setContentView(webView);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        webView.addJavascriptInterface(new NativeTranslationBridge(), "AjoNative");
        webView.setWebViewClient(new WebViewClient());
        webView.loadUrl("file:///android_asset/index.html");
    }

    private final class NativeTranslationBridge {
        @JavascriptInterface
        public void translate(String requestId, String text, String sourceTag, String targetTag) {
            if (requestId == null || text == null || sourceTag == null || targetTag == null) return;
            final String cleanText = text.trim();
            if (cleanText.isEmpty()) {
                sendTranslationResult(requestId, false, "沒有可翻譯的文字");
                return;
            }
            runOnUiThread(() -> translateOnDevice(requestId, cleanText, sourceTag, targetTag));
        }
    }

    private void translateOnDevice(String requestId, String text, String sourceTag, String targetTag) {
        String sourceLanguage = TranslateLanguage.fromLanguageTag(sourceTag);
        String targetLanguage = TranslateLanguage.fromLanguageTag(targetTag);
        if (sourceLanguage == null || targetLanguage == null) {
            sendTranslationResult(requestId, false, "這個語言目前不支援本機翻譯");
            return;
        }
        if (sourceLanguage.equals(targetLanguage)) {
            sendTranslationResult(requestId, true, text);
            return;
        }

        TranslatorOptions options = new TranslatorOptions.Builder()
                .setSourceLanguage(sourceLanguage)
                .setTargetLanguage(targetLanguage)
                .build();
        final Translator translator = Translation.getClient(options);
        final Runnable slowModelNotice = () -> sendTranslationStatus(requestId, "model");
        mainHandler.postDelayed(slowModelNotice, 450);

        DownloadConditions conditions = new DownloadConditions.Builder().build();
        translator.downloadModelIfNeeded(conditions)
                .addOnSuccessListener(v -> {
                    mainHandler.removeCallbacks(slowModelNotice);
                    sendTranslationStatus(requestId, "translating");
                    translator.translate(text)
                            .addOnSuccessListener(result -> {
                                translator.close();
                                sendTranslationResult(requestId, true, result == null ? "" : result.trim());
                            })
                            .addOnFailureListener(e -> {
                                translator.close();
                                sendTranslationResult(requestId, false, friendlyError(e));
                            });
                })
                .addOnFailureListener(e -> {
                    mainHandler.removeCallbacks(slowModelNotice);
                    translator.close();
                    sendTranslationResult(requestId, false,
                            "離線翻譯模型下載失敗。請確認網路後再試一次；已下載過的語言不需要網路。" + shortMessage(e));
                });
    }

    private String friendlyError(Exception e) {
        return "本機翻譯失敗，請再試一次。" + shortMessage(e);
    }

    private String shortMessage(Exception e) {
        if (e == null || e.getMessage() == null || e.getMessage().trim().isEmpty()) return "";
        String m = e.getMessage().trim();
        if (m.length() > 90) m = m.substring(0, 90);
        return "（" + m + "）";
    }

    private void sendTranslationStatus(String requestId, String phase) {
        evalJs("window.ajoNativeTranslationStatus&&window.ajoNativeTranslationStatus(" +
                JSONObject.quote(requestId) + "," + JSONObject.quote(phase) + ")");
    }

    private void sendTranslationResult(String requestId, boolean ok, String payload) {
        evalJs("window.ajoNativeTranslationResult&&window.ajoNativeTranslationResult(" +
                JSONObject.quote(requestId) + "," + (ok ? "true" : "false") + "," +
                JSONObject.quote(payload == null ? "" : payload) + ")");
    }

    private void evalJs(String js) {
        if (webView == null) return;
        webView.post(() -> {
            if (webView != null) webView.evaluateJavascript(js, null);
        });
    }

    @Override public void onBackPressed() {
        if (webView != null) {
            webView.evaluateJavascript("window.ajoBack && window.ajoBack()", value -> {
                if ("false".equals(value)) MainActivity.super.onBackPressed();
            });
        } else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        if (webView != null) {
            webView.removeJavascriptInterface("AjoNative");
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
