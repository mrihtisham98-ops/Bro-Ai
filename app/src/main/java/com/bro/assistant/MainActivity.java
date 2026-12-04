
package com.bro.assistant;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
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

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends Activity {

    private WebView web;
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;

    private boolean ttsReady = false;

    private static final int MIC_REQUEST = 71;

    private static final String PREFS_NAME = "bro_apps";
    private static final String SELECTED_APPS = "selected_packages";

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);

        getWindow().setStatusBarColor(
            android.graphics.Color.rgb(8, 11, 22)
        );

        getWindow().setNavigationBarColor(
            android.graphics.Color.rgb(8, 11, 22)
        );

        web = new WebView(this);
        setContentView(web);

        WebSettings settings = web.getSettings();

        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setMediaPlaybackRequiresUserGesture(false);

        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient());

        web.addJavascriptInterface(
            new BroBridge(),
            "BroNative"
        );

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true;
                tts.setLanguage(Locale.getDefault());
            }
        });

        web.loadUrl("file:///android_asset/index.html");
    }

    // --------------------------------------------------
    // JAVASCRIPT CALLBACK
    // --------------------------------------------------

    private void callback(String function, String value) {

        if (web == null) return;

        web.post(() -> {
            String safeValue = JSONObject.quote(value);

            web.evaluateJavascript(
                "window." + function +
                " && window." + function +
                "(" + safeValue + ")",
                null
            );
        });
    }

    private void callbackBoolean(String function, boolean value) {

        if (web == null) return;

        web.post(() -> {
            web.evaluateJavascript(
                "window." + function +
                " && window." + function +
                "(" + value + ")",
                null
            );
        });
    }

    // --------------------------------------------------
    // SPEECH RECOGNITION
    // --------------------------------------------------

    private void startRecognition(String language) {

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            callback(
                "broSpeechError",
                "Speech recognition is not available on this device"
            );
            return;
        }

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {

            requestPermissions(
                new String[]{Manifest.permission.RECORD_AUDIO},
                MIC_REQUEST
            );

            return;
        }

        if (recognizer != null) {
            recognizer.destroy();
            recognizer = null;
        }

        recognizer = SpeechRecognizer.createSpeechRecognizer(this);

        recognizer.setRecognitionListener(new RecognitionListener() {

            @Override
            public void onReadyForSpeech(Bundle params) {
                callback("broSpeechStatus", "Listening...");
            }

            @Override
            public void onBeginningOfSpeech() {}

            @Override
            public void onRmsChanged(float rmsdB) {}

            @Override
            public void onBufferReceived(byte[] buffer) {}

            @Override
            public void onEndOfSpeech() {
                callback("broSpeechStatus", "Processing...");
            }

            @Override
            public void onError(int error) {
                callback(
                    "broSpeechError",
                    "Speech error: " + error
                );
            }

            @Override
            public void onResults(Bundle results) {

                ArrayList<String> matches =
                    results.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION
                    );

                if (matches != null && !matches.isEmpty()) {
                    callback("broSpeechResult", matches.get(0));
                }
            }

            @Override
            public void onPartialResults(Bundle results) {}

            @Override
            public void onEvent(int eventType, Bundle params) {}
        });

        Intent intent = new Intent(
            RecognizerIntent.ACTION_RECOGNIZE_SPEECH
        );

        intent.putExtra(
            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
        );

        intent.putExtra(
            RecognizerIntent.EXTRA_LANGUAGE,
            language == null || language.isEmpty()
                ? Locale.getDefault().toLanguageTag()
                : language
        );

        intent.putExtra(
            RecognizerIntent.EXTRA_PARTIAL_RESULTS,
            false
        );

        recognizer.startListening(intent);
    }

    // --------------------------------------------------
    // INSTALLED APP MANAGEMENT
    // --------------------------------------------------

    private SharedPreferences getAppPreferences() {

        return getSharedPreferences(
            PREFS_NAME,
            MODE_PRIVATE
        );
    }

    private Set<String> getSelectedPackages() {

        Set<String> saved = getAppPreferences().getStringSet(
            SELECTED_APPS,
            Collections.emptySet()
        );

        return new HashSet<>(saved);
    }

    private boolean isLaunchableApp(String packageName) {

        if (packageName == null || packageName.trim().isEmpty()) {
            return false;
        }

        Intent launchIntent =
            getPackageManager().getLaunchIntentForPackage(packageName);

        return launchIntent != null;
    }

    private String getApplicationName(String packageName) {

        try {

            PackageManager pm = getPackageManager();

            return pm.getApplicationLabel(
                pm.getApplicationInfo(packageName, 0)
            ).toString();

        } catch (Exception error) {

            return packageName;
        }
    }

    private JSONArray buildInstalledAppsList() {

        JSONArray apps = new JSONArray();

        Intent launcherIntent = new Intent(
            Intent.ACTION_MAIN,
            null
        );

        launcherIntent.addCategory(
            Intent.CATEGORY_LAUNCHER
        );

        PackageManager pm = getPackageManager();

        List<ResolveInfo> results =
            pm.queryIntentActivities(launcherIntent, 0);

        Set<String> selected = getSelectedPackages();

        Set<String> addedPackages = new HashSet<>();

        for (ResolveInfo info : results) {

            if (info.activityInfo == null) continue;

            String packageName =
                info.activityInfo.packageName;

            if (packageName == null) continue;

            if (packageName.equals(getPackageName())) continue;

            if (!addedPackages.add(packageName)) continue;

            try {

                JSONObject app = new JSONObject();

                app.put(
                    "name",
                    info.loadLabel(pm).toString()
                );

                app.put(
                    "packageName",
                    packageName
                );

                app.put(
                    "selected",
                    selected.contains(packageName)
                );

                apps.put(app);

            } catch (Exception ignored) {}
        }

        return apps;
    }

    private boolean saveSelectedApp(String packageName) {

        if (!isLaunchableApp(packageName)) {
            return false;
        }

        Set<String> selected = getSelectedPackages();

        selected.add(packageName);

        return getAppPreferences()
            .edit()
            .putStringSet(SELECTED_APPS, selected)
            .commit();
    }

    private boolean removeSelectedApp(String packageName) {

        Set<String> selected = getSelectedPackages();

        selected.remove(packageName);

        return getAppPreferences()
            .edit()
            .putStringSet(SELECTED_APPS, selected)
            .commit();
    }

    private boolean isSelectedApp(String packageName) {

        return getSelectedPackages().contains(packageName);
    }

    private void launchApp(String packageName) {

        try {

            Intent launchIntent =
                getPackageManager().getLaunchIntentForPackage(packageName);

            if (launchIntent == null) {

                Toast.makeText(
                    this,
                    "App not installed or unavailable",
                    Toast.LENGTH_SHORT
                ).show();

                return;
            }

            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

            startActivity(launchIntent);

        } catch (Exception error) {

            Toast.makeText(
                this,
                "Cannot open app: " + error.getMessage(),
                Toast.LENGTH_SHORT
            ).show();
        }
    }

    // --------------------------------------------------
    // ACCESSIBILITY STATUS AND SETTINGS
    // --------------------------------------------------

    private boolean isBroAccessibilityEnabled() {

        String enabledServices;

        try {

            enabledServices = Settings.Secure.getString(
                getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            );

        } catch (Exception error) {

            return false;
        }

        if (enabledServices == null) return false;

        ComponentName component = new ComponentName(
            this,
            BroAccessibilityService.class
        );

        String expected = component.flattenToString();

        for (String service : enabledServices.split(":")) {

            if (expected.equalsIgnoreCase(service)) {
                return true;
            }
        }

        return false;
    }

    private void openAccessibilitySettings() {

        try {

            Intent intent = new Intent(
                Settings.ACTION_ACCESSIBILITY_SETTINGS
            );

            startActivity(intent);

        } catch (Exception error) {

            Toast.makeText(
                this,
                "Accessibility settings unavailable",
                Toast.LENGTH_SHORT
            ).show();
        }
    }

    // --------------------------------------------------
    // JAVASCRIPT BRIDGE
    // --------------------------------------------------

    public class BroBridge {

        // Voice recognition
        @JavascriptInterface
        public void startSpeech(String language) {

            runOnUiThread(() ->
                startRecognition(language)
            );
        }

        @JavascriptInterface
        public void stopSpeech() {

            runOnUiThread(() -> {

                if (recognizer != null) {
                    recognizer.cancel();
                }

                callback(
                    "broSpeechStatus",
                    "Stopped"
                );
            });
        }

        // Voice output
        @JavascriptInterface
        public void speak(String text, String language) {

            runOnUiThread(() -> {

                if (!ttsReady) {

                    callback(
                        "broSpeechError",
                        "Text-to-speech is not ready"
                    );

                    return;
                }

                if (language != null && !language.isEmpty()) {
                    tts.setLanguage(
                        Locale.forLanguageTag(language)
                    );
                }

                tts.speak(
                    text,
                    TextToSpeech.QUEUE_FLUSH,
                    null,
                    "BRO_UTTERANCE"
                );
            });
        }

        // Battery
        @JavascriptInterface
        public String battery() {

            return DeviceTools.battery(MainActivity.this);
        }

        // Android settings
        @JavascriptInterface
        public void openSettings() {

            runOnUiThread(() ->
                DeviceTools.openSettings(MainActivity.this)
            );
        }

        // Existing unrestricted app launcher
        @JavascriptInterface
        public void openApp(String packageName) {

            runOnUiThread(() ->
                launchApp(packageName)
            );
        }

        // Get installed launcher apps as JSON
        @JavascriptInterface
        public String getInstalledApps() {

            return buildInstalledAppsList().toString();
        }

        // Get only apps added to BRO
        @JavascriptInterface
        public String getSelectedApps() {

            JSONArray result = new JSONArray();

            Set<String> selected = getSelectedPackages();

            for (String packageName : selected) {

                try {

                    if (!isLaunchableApp(packageName)) continue;

                    JSONObject app = new JSONObject();

                    app.put(
                        "name",
                        getApplicationName(packageName)
                    );

                    app.put(
                        "packageName",
                        packageName
                    );

                    result.put(app);

                } catch (Exception ignored) {}
            }

            return result.toString();
        }

        // Add app to BRO
        @JavascriptInterface
        public boolean addApp(String packageName) {

            return saveSelectedApp(packageName);
        }

        // Remove app from BRO
        @JavascriptInterface
        public boolean removeApp(String packageName) {

            return removeSelectedApp(packageName);
        }

        // Check whether app is added to BRO
        @JavascriptInterface
        public boolean isAppSelected(String packageName) {

            return isSelectedApp(packageName);
        }

        // Open only an app selected in BRO
        @JavascriptInterface
        public void openSelectedApp(String packageName) {

            runOnUiThread(() -> {

                if (!isSelectedApp(packageName)) {

                    callback(
                        "broAppError",
                        "This app has not been added to BRO."
                    );

                    return;
                }

                launchApp(packageName);
            });
        }

        // Accessibility status
        @JavascriptInterface
        public boolean isAccessibilityEnabled() {

            return isBroAccessibilityEnabled();
        }

        // Open Android Accessibility settings
        @JavascriptInterface
        public void openAccessibilitySettings() {

            runOnUiThread(() ->
                openAccessibilitySettings()
            );
        }

        // Ask the accessibility service to click visible text.
        // A true result means request accepted, not click verified.
        @JavascriptInterface
        public boolean clickAppText(String text) {

            if (!isBroAccessibilityEnabled()) {
                return false;
            }

            if (text == null || text.trim().isEmpty()) {
                return false;
            }

            if (!BroAccessibilityService.isConnected()) {
                return false;
            }

            BroAccessibilityService.clickText(text);

            return true;
        }

        // Go back in supported app screen
        @JavascriptInterface
        public void appGoBack() {

            runOnUiThread(() -> {

                if (BroAccessibilityService.isConnected()) {
                    BroAccessibilityService.goBack();
                }
            });
        }

        // Dial phone number
        @JavascriptInterface
        public void dial(String number) {

            runOnUiThread(() -> {

                Intent intent = new Intent(
                    Intent.ACTION_DIAL,
                    Uri.parse("tel:" + Uri.encode(number))
                );

                startActivity(intent);
            });
        }

        // Compose SMS
        @JavascriptInterface
        public void composeSms(String number, String message) {

            runOnUiThread(() -> {

                Intent intent = new Intent(
                    Intent.ACTION_SENDTO,
                    Uri.parse("smsto:" + Uri.encode(number))
                );

                intent.putExtra(
                    "sms_body",
                    message
                );

                startActivity(intent);
            });
        }

        // Vibrate
        @JavascriptInterface
        public void vibrate() {

            runOnUiThread(() -> {

                android.os.Vibrator vibrator =
                    (android.os.Vibrator)
                    getSystemService(VIBRATOR_SERVICE);

                if (vibrator != null) {

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

                        vibrator.vibrate(
                            android.os.VibrationEffect.createOneShot(
                                180,
                                android.os.VibrationEffect.DEFAULT_AMPLITUDE
                            )
                        );

                    } else {

                        vibrator.vibrate(180);
                    }
                }
            });
        }
    }

    // --------------------------------------------------
    // PERMISSION RESULT
    // --------------------------------------------------

    @Override
    public void onRequestPermissionsResult(
        int requestCode,
        String[] permissions,
        int[] results
    ) {

        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            results
        );

        if (
            requestCode == MIC_REQUEST &&
            results.length > 0 &&
            results[0] == PackageManager.PERMISSION_GRANTED
        ) {

            startRecognition(
                Locale.getDefault().toLanguageTag()
            );

        } else if (requestCode == MIC_REQUEST) {

            callback(
                "broSpeechError",
                "Microphone permission denied"
            );
        }
    }

    // --------------------------------------------------
    // BACK BUTTON
    // --------------------------------------------------

    @Override
    public void onBackPressed() {

        if (web != null && web.canGoBack()) {
            web.goBack();
        } else {
            super.onBackPressed();
        }
    }

    // --------------------------------------------------
    // CLEANUP
    // --------------------------------------------------

    @Override
    protected void onDestroy() {

        if (recognizer != null) {
            recognizer.destroy();
            recognizer = null;
        }

        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }

        if (web != null) {
            web.removeJavascriptInterface("BroNative");
            web.destroy();
            web = null;
        }

        super.onDestroy();
    }
}
