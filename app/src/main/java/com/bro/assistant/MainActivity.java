package com.bro.assistant;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Locale;

public class MainActivity extends Activity {
    private WebView web;
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private static final int MIC_REQUEST = 71;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(android.graphics.Color.rgb(8,11,22));
        getWindow().setNavigationBarColor(android.graphics.Color.rgb(8,11,22));
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient());
        web.addJavascriptInterface(new BroBridge(), "BroNative");
        tts = new TextToSpeech(this, status -> { if (status == TextToSpeech.SUCCESS) { ttsReady = true; tts.setLanguage(Locale.getDefault()); } });
        web.loadUrl("file:///android_asset/index.html");
    }

    private void callback(String function, String value) {
        if (web != null) web.post(() -> web.evaluateJavascript("window." + function + " && window." + function + "(" + org.json.JSONObject.quote(value) + ")", null));
    }

    private void startRecognition(String language) {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { callback("broSpeechError", "Speech recognition is not available on this device"); return; }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC_REQUEST); return;
        }
        if (recognizer != null) { recognizer.destroy(); recognizer = null; }
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new RecognitionListener() {
            public void onReadyForSpeech(Bundle p) { callback("broSpeechStatus", "Listening..."); }
            public void onBeginningOfSpeech() {}
            public void onRmsChanged(float r) {}
            public void onBufferReceived(byte[] b) {}
            public void onEndOfSpeech() { callback("broSpeechStatus", "Processing..."); }
            public void onError(int e) { callback("broSpeechError", "Speech error: " + e); }
            public void onResults(Bundle b) { ArrayList<String> a = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION); if (a != null && !a.isEmpty()) callback("broSpeechResult", a.get(0)); }
            public void onPartialResults(Bundle b) {}
            public void onEvent(int t, Bundle p) {}
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, language == null || language.isEmpty() ? Locale.getDefault().toLanguageTag() : language);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
        recognizer.startListening(i);
    }

    public class BroBridge {
        @JavascriptInterface public void startSpeech(String language) { runOnUiThread(() -> startRecognition(language)); }
        @JavascriptInterface public void stopSpeech() { runOnUiThread(() -> { if (recognizer != null) recognizer.cancel(); callback("broSpeechStatus", "Stopped"); }); }
        @JavascriptInterface public void speak(String text, String language) {
            runOnUiThread(() -> { if (!ttsReady) { callback("broSpeechError", "Text-to-speech is not ready"); return; }
                if (language != null && !language.isEmpty()) tts.setLanguage(Locale.forLanguageTag(language));
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "BRO_UTTERANCE");
            });
        }
        @JavascriptInterface public String battery() { return DeviceTools.battery(MainActivity.this); }
        @JavascriptInterface public void openSettings() { runOnUiThread(() -> DeviceTools.openSettings(MainActivity.this)); }
        @JavascriptInterface public void openApp(String packageName) {
            runOnUiThread(() -> { try { Intent launch = getPackageManager().getLaunchIntentForPackage(packageName); if (launch != null) startActivity(launch); else Toast.makeText(MainActivity.this, "App not installed", Toast.LENGTH_SHORT).show(); } catch (Exception e) { Toast.makeText(MainActivity.this, e.getMessage(), Toast.LENGTH_SHORT).show(); } });
        }
        @JavascriptInterface public void dial(String number) { runOnUiThread(() -> { Intent i = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number))); startActivity(i); }); }
        @JavascriptInterface public void composeSms(String number, String message) { runOnUiThread(() -> { Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number))); i.putExtra("sms_body", message); startActivity(i); }); }
        @JavascriptInterface public void vibrate() { runOnUiThread(() -> { android.os.Vibrator v = (android.os.Vibrator)getSystemService(VIBRATOR_SERVICE); if (v != null) v.vibrate(android.os.VibrationEffect.createOneShot(180, android.os.VibrationEffect.DEFAULT_AMPLITUDE)); }); }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == MIC_REQUEST && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startRecognition(Locale.getDefault().toLanguageTag());
        else if (requestCode == MIC_REQUEST) callback("broSpeechError", "Microphone permission denied");
    }
    @Override public void onBackPressed() { if (web != null && web.canGoBack()) web.goBack(); else super.onBackPressed(); }
    @Override protected void onDestroy() { if (recognizer != null) recognizer.destroy(); if (tts != null) { tts.stop(); tts.shutdown(); } if (web != null) { web.removeJavascriptInterface("BroNative"); web.destroy(); } super.onDestroy(); }
}
