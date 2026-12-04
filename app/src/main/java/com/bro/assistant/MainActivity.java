
package com.bro.assistant;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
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
    private boolean wakeReceiverRegistered = false;
    private boolean wakeCommandActive = false;

    private static final int MIC_REQUEST = 71;
    private static final int WAKE_PERMISSION_REQUEST = 72;

    private static final String PREFS_NAME = "bro_apps";
    private static final String SELECTED_APPS = "selected_packages";

    private static final String WAKE_PREFS = "bro_wake";
    private static final String WAKE_ENABLED = "wake_enabled";

    private static final String ACTION_START =
            "com.bro.assistant.WAKE_START";

    private static final String ACTION_STOP =
            "com.bro.assistant.WAKE_STOP";

    private static final String ACTION_RESUME =
            "com.bro.assistant.WAKE_RESUME";

    private static final String ACTION_DETECTED =
            "com.bro.assistant.WAKE_DETECTED";

    private static final String ACTION_STATUS =
            "com.bro.assistant.WAKE_STATUS";

    // --------------------------------------------------
    // WAKE WORD BROADCAST RECEIVER
    // --------------------------------------------------

    private final BroadcastReceiver wakeReceiver =
            new BroadcastReceiver() {

        @Override
        public void onReceive(Context context, Intent intent) {

            if (intent == null) return;

            String action = intent.getAction();

            if (ACTION_DETECTED.equals(action)) {

                String transcript =
                        intent.getStringExtra("transcript");

                if (transcript == null) {
                    transcript = "BRO detected";
                }

                wakeCommandActive = true;

                callback("broWakeDetected", transcript);

                callback(
                        "broWakeStatus",
                        "BRO detected. Listening..."
                );

                startRecognition(
                        Locale.getDefault().toLanguageTag()
                );

            } else if (ACTION_STATUS.equals(action)) {

                String status =
                        intent.getStringExtra("status");

                if (status == null) {
                    status = "Ready";
                }

                callback("broWakeStatus", status);
            }
        }
    };

    // --------------------------------------------------
    // ACTIVITY CREATE
    // --------------------------------------------------

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);

        getWindow().setStatusBarColor(
                Color.rgb(8, 11, 22)
        );

        getWindow().setNavigationBarColor(
                Color.rgb(8, 11, 22)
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

        registerWakeReceiver();

        initializeTTS();

        web.loadUrl("file:///android_asset/index.html");
    }

    // --------------------------------------------------
    // TEXT TO SPEECH
    // --------------------------------------------------

    private void initializeTTS() {

        tts = new TextToSpeech(this, status -> {

            if (status == TextToSpeech.SUCCESS) {

                ttsReady = true;

                tts.setLanguage(Locale.getDefault());

                tts.setOnUtteranceProgressListener(
                        new UtteranceProgressListener() {

                    @Override
                    public void onStart(String utteranceId) {
                    }

                    @Override
                    public void onDone(String utteranceId) {

                        if (!"BRO_UTTERANCE".equals(utteranceId)) {
                            return;
                        }

                        runOnUiThread(() -> {

                            if (
                                    wakeCommandActive &&
                                    isWakeListeningEnabled()
                            ) {
                                resumeWakeService();
                            }
                        });
                    }

                    @Override
                    public void onError(String utteranceId) {

                        if (!"BRO_UTTERANCE".equals(utteranceId)) {
                            return;
                        }

                        runOnUiThread(() -> {

                            if (
                                    wakeCommandActive &&
                                    isWakeListeningEnabled()
                            ) {
                                resumeWakeService();
                            }
                        });
                    }
                });
            }
        });
    }

    // --------------------------------------------------
    // JAVASCRIPT CALLBACK
    // --------------------------------------------------

    private void callback(String function, String value) {

        if (web == null) return;

        web.post(() -> {

            if (web == null) return;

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

            if (web == null) return;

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

            try {
                recognizer.destroy();
            } catch (Exception ignored) {
            }

            recognizer = null;
        }

        recognizer = SpeechRecognizer.createSpeechRecognizer(this);

        recognizer.setRecognitionListener(
                new RecognitionListener() {

            @Override
            public void onReadyForSpeech(Bundle params) {
                callback("broSpeechStatus", "Listening...");
            }

            @Override
            public void onBeginningOfSpeech() {
            }

            @Override
            public void onRmsChanged(float rmsdB) {
            }

            @Override
            public void onBufferReceived(byte[] buffer) {
            }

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

                callback(
                        "broWakeStatus",
                        "Speech recognition failed"
                );

                // JavaScript can speak an error response.
                // Wake listening resumes after BRO_UTTERANCE finishes.
            }

            @Override
            public void onResults(Bundle results) {

                ArrayList<String> matches =
                        results.getStringArrayList(
                                SpeechRecognizer.RESULTS_RECOGNITION
                        );

                if (matches != null && !matches.isEmpty()) {

                    callback(
                            "broSpeechResult",
                            matches.get(0)
                    );

                } else {

                    callback(
                            "broSpeechError",
                            "I could not understand your command. Please try again."
                    );

                    // Do not resume here.
                    // JavaScript/TTS handles the recovery response.
                }
            }

            @Override
            public void onPartialResults(Bundle results) {
            }

            @Override
            public void onEvent(int eventType, Bundle params) {
            }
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

        try {

            recognizer.startListening(intent);

        } catch (Exception error) {

            callback(
                    "broSpeechError",
                    "Could not start speech recognition: "
                            + error.getMessage()
            );

            // Let JavaScript handle the error response.
        }
    }

    // --------------------------------------------------
    // ENCRYPTED API KEY STORAGE
    // --------------------------------------------------

    public static class ApiKeyVault {

        private static final String PREFS =
                "bro_secure_api_keys";

        private static final String KEY_ALIAS =
                "BRO_API_KEY_ENCRYPTION";

        private static final String ANDROID_KEYSTORE =
                "AndroidKeyStore";

        private static SecretKey getSecretKey() throws Exception {

            KeyStore keyStore =
                    KeyStore.getInstance(ANDROID_KEYSTORE);

            keyStore.load(null);

            if (keyStore.containsAlias(KEY_ALIAS)) {

                return (SecretKey) keyStore.getKey(
                        KEY_ALIAS,
                        null
                );
            }

            KeyGenerator generator =
                    KeyGenerator.getInstance(
                            KeyProperties.KEY_ALGORITHM_AES,
                            ANDROID_KEYSTORE
                    );

            KeyGenParameterSpec spec =
                    new KeyGenParameterSpec.Builder(
                            KEY_ALIAS,
                            KeyProperties.PURPOSE_ENCRYPT
                                    | KeyProperties.PURPOSE_DECRYPT
                    )
                    .setBlockModes(
                            KeyProperties.BLOCK_MODE_GCM
                    )
                    .setEncryptionPaddings(
                            KeyProperties.ENCRYPTION_PADDING_NONE
                    )
                    .setRandomizedEncryptionRequired(true)
                    .build();

            generator.init(spec);

            return generator.generateKey();
        }

        private static String encrypt(String value)
                throws Exception {

            Cipher cipher = Cipher.getInstance(
                    "AES/GCM/NoPadding"
            );

            cipher.init(
                    Cipher.ENCRYPT_MODE,
                    getSecretKey()
            );

            byte[] encrypted =
                    cipher.doFinal(
                            value.getBytes(StandardCharsets.UTF_8)
                    );

            byte[] iv = cipher.getIV();

            String encodedIV =
                    Base64.encodeToString(
                            iv,
                            Base64.NO_WRAP
                    );

            String encodedData =
                    Base64.encodeToString(
                            encrypted,
                            Base64.NO_WRAP
                    );

            return encodedIV + ":" + encodedData;
        }

        private static String decrypt(String stored)
                throws Exception {

            String[] parts = stored.split(":", 2);

            if (parts.length != 2) {
                throw new Exception("Invalid encrypted key");
            }

            byte[] iv = Base64.decode(
                    parts[0],
                    Base64.NO_WRAP
            );

            byte[] encrypted = Base64.decode(
                    parts[1],
                    Base64.NO_WRAP
            );

            Cipher cipher = Cipher.getInstance(
                    "AES/GCM/NoPadding"
            );

            cipher.init(
                    Cipher.DECRYPT_MODE,
                    getSecretKey(),
                    new GCMParameterSpec(128, iv)
            );

            byte[] decrypted = cipher.doFinal(encrypted);

            return new String(
                    decrypted,
                    StandardCharsets.UTF_8
            );
        }

        private static String normalizeProvider(String provider) {

            if (provider == null) return null;

            String value = provider.trim().toLowerCase(Locale.ROOT);

            switch (value) {

                case "groq":
                case "groq-ai":
                    return "groq";

                case "deepgram":
                    return "deepgram";

                case "openai":
                    return "openai";

                case "gemini":
                case "google":
                    return "gemini";

                case "deepseek":
                    return "deepseek";

                default:
                    return null;
            }
        }

        public static boolean save(
                Context context,
                String provider,
                String apiKey
        ) {

            try {

                String normalized =
                        normalizeProvider(provider);

                if (normalized == null) return false;

                if (apiKey == null || apiKey.trim().isEmpty()) {
                    return false;
                }

                String encrypted = encrypt(apiKey.trim());

                return context.getSharedPreferences(
                        PREFS,
                        Context.MODE_PRIVATE
                )
                .edit()
                .putString(normalized, encrypted)
                .commit();

            } catch (Exception error) {

                android.util.Log.e(
                        "BRO_API_VAULT",
                        "API key save failed",
                        error
                );

                return false;
            }
        }

        public static String get(
                Context context,
                String provider
        ) {

            try {

                String normalized =
                        normalizeProvider(provider);

                if (normalized == null) return "";

                String encrypted =
                        context.getSharedPreferences(
                                PREFS,
                                Context.MODE_PRIVATE
                        )
                        .getString(normalized, null);

                if (encrypted == null) return "";

                return decrypt(encrypted);

            } catch (Exception error) {

                android.util.Log.e(
                        "BRO_API_VAULT",
                        "API key read failed",
                        error
                );

                return "";
            }
        }

        public static boolean has(
                Context context,
                String provider
        ) {

            String key = get(context, provider);

            return key != null && !key.isEmpty();
        }

        public static boolean delete(
                Context context,
                String provider
        ) {

            String normalized =
                    normalizeProvider(provider);

            if (normalized == null) return false;

            return context.getSharedPreferences(
                    PREFS,
                    Context.MODE_PRIVATE
            )
            .edit()
            .remove(normalized)
            .commit();
        }
    }

    // --------------------------------------------------
    // WAKE WORD SERVICE
    // --------------------------------------------------

    private boolean isWakeListeningEnabled() {

        return getSharedPreferences(
                WAKE_PREFS,
                MODE_PRIVATE
        ).getBoolean(WAKE_ENABLED, false);
    }

    private void setWakeListeningEnabled(boolean enabled) {

        getSharedPreferences(
                WAKE_PREFS,
                MODE_PRIVATE
        )
        .edit()
        .putBoolean(WAKE_ENABLED, enabled)
        .apply();
    }

    private void registerWakeReceiver() {

        if (wakeReceiverRegistered) return;

        IntentFilter filter = new IntentFilter();

        filter.addAction(ACTION_DETECTED);
        filter.addAction(ACTION_STATUS);

        if (Build.VERSION.SDK_INT >= 33) {

            registerReceiver(
                    wakeReceiver,
                    filter,
                    Context.RECEIVER_NOT_EXPORTED
            );

        } else {

            registerReceiver(
                    wakeReceiver,
                    filter
            );
        }

        wakeReceiverRegistered = true;
    }

    private void startWakeService() {

        Intent intent = new Intent(
                this,
                WakeWordService.class
        );

        intent.setAction(ACTION_START);

        try {

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

                startForegroundService(intent);

            } else {

                startService(intent);
            }

            callback(
                    "broWakeStatus",
                    "BRO Always Listening starting..."
            );

        } catch (Exception error) {

            setWakeListeningEnabled(false);

            callback(
                    "broWakeStatus",
                    "Could not start listening: " + error.getMessage()
            );
        }
    }

    // --------------------------------------------------
    // RESUME WAKE SERVICE
    // --------------------------------------------------

    private void resumeWakeService() {

        if (!wakeCommandActive) return;

        if (!isWakeListeningEnabled()) {
            wakeCommandActive = false;
            return;
        }

        Intent intent = new Intent(
                this,
                WakeWordService.class
        );

        intent.setAction(ACTION_RESUME);

        try {

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

                startForegroundService(intent);

            } else {

                startService(intent);
            }

            wakeCommandActive = false;

            callback(
                    "broWakeStatus",
                    "BRO listening again..."
            );

        } catch (Exception error) {

            callback(
                    "broWakeStatus",
                    "Could not resume listening: "
                            + error.getMessage()
            );
        }
    }

    // --------------------------------------------------
    // STOP WAKE SERVICE
    // --------------------------------------------------

    private void stopWakeService() {

        wakeCommandActive = false;

        setWakeListeningEnabled(false);

        Intent intent = new Intent(
                this,
                WakeWordService.class
        );

        intent.setAction(ACTION_STOP);

        try {

            boolean stopped = stopService(intent);

            if (!stopped) {

                callback(
                        "broWakeStatus",
                        "BRO listening service was not running"
                );

            } else {

                callback(
                        "broWakeStatus",
                        "BRO Always Listening stopped"
                );
            }

        } catch (Exception error) {

            callback(
                    "broWakeStatus",
                    "Could not stop listening: "
                            + error.getMessage()
            );
        }
    }

    // --------------------------------------------------
    // WAKE PERMISSIONS
    // --------------------------------------------------

    private void requestWakePermissions() {

        List<String> permissions = new ArrayList<>();

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {

            permissions.add(Manifest.permission.RECORD_AUDIO);
        }

        if (
                Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED
        ) {

            permissions.add(Manifest.permission.POST_NOTIFICATIONS);
        }

        if (!permissions.isEmpty()) {

            requestPermissions(
                    permissions.toArray(new String[0]),
                    WAKE_PERMISSION_REQUEST
            );

        } else {

            enableWakeListening();
        }
    }

    private void enableWakeListening() {

        if (!ApiKeyVault.has(this, "deepgram")) {

            callback(
                    "broWakeStatus",
                    "Please save your Deepgram API key first"
            );

            return;
        }

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {

            callback(
                    "broWakeStatus",
                    "Microphone permission is required"
            );

            return;
        }

        setWakeListeningEnabled(true);

        startWakeService();
    }

    // --------------------------------------------------
    // APP STORAGE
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

    // --------------------------------------------------
    // INSTALLED APPS DATA
    // --------------------------------------------------

    private List<ResolveInfo> getLauncherApps() {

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

        List<ResolveInfo> apps = new ArrayList<>();

        Set<String> addedPackages = new HashSet<>();

        for (ResolveInfo info : results) {

            if (info.activityInfo == null) continue;

            String packageName =
                    info.activityInfo.packageName;

            if (packageName == null) continue;

            if (packageName.equals(getPackageName())) continue;

            if (!addedPackages.add(packageName)) continue;

            apps.add(info);
        }

        Collections.sort(
                apps,
                (a, b) -> a.loadLabel(pm).toString()
                        .compareToIgnoreCase(b.loadLabel(pm).toString())
        );

        return apps;
    }

    private JSONArray buildInstalledAppsList() {

        JSONArray apps = new JSONArray();

        Set<String> selected = getSelectedPackages();

        PackageManager pm = getPackageManager();

        for (ResolveInfo info : getLauncherApps()) {

            try {

                String packageName =
                        info.activityInfo.packageName;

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

            } catch (Exception ignored) {
            }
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

    private String buildSelectedAppsJson() {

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

            } catch (Exception ignored) {
            }
        }

        return result.toString();
    }

    // --------------------------------------------------
    // NATIVE ANDROID APP PICKER
    // --------------------------------------------------

    private void showNativeAppPicker() {

        runOnUiThread(() -> {

            List<ResolveInfo> apps = getLauncherApps();

            if (apps.isEmpty()) {

                Toast.makeText(
                        MainActivity.this,
                        "No launchable apps found",
                        Toast.LENGTH_SHORT
                ).show();

                return;
            }

            ListView listView = new ListView(this);

            listView.setDividerHeight(1);
            listView.setBackgroundColor(Color.WHITE);

            AppPickerAdapter adapter =
                    new AppPickerAdapter(apps);

            listView.setAdapter(adapter);

            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setTitle("Select Apps for BRO")
                    .setView(listView)
                    .setPositiveButton("DONE", (d, which) -> {

                        callback(
                                "broAppsUpdated",
                                buildSelectedAppsJson()
                        );

                        Toast.makeText(
                                MainActivity.this,
                                "BRO app list updated",
                                Toast.LENGTH_SHORT
                        ).show();
                    })
                    .setNegativeButton("CANCEL", null)
                    .create();

            listView.setOnItemClickListener(
                    (parent, view, position, id) -> {

                ResolveInfo info = apps.get(position);

                String packageName =
                        info.activityInfo.packageName;

                boolean selected = isSelectedApp(packageName);

                if (selected) {

                    removeSelectedApp(packageName);

                } else {

                    saveSelectedApp(packageName);
                }

                adapter.notifyDataSetChanged();

                callback(
                        "broAppsUpdated",
                        buildSelectedAppsJson()
                );
            });

            dialog.show();
        });
    }

    // --------------------------------------------------
    // NATIVE APP PICKER ROW ADAPTER
    // --------------------------------------------------

    private class AppPickerAdapter extends BaseAdapter {

        private final List<ResolveInfo> apps;
        private final PackageManager pm;

        AppPickerAdapter(List<ResolveInfo> apps) {
            this.apps = apps;
            this.pm = getPackageManager();
        }

        @Override
        public int getCount() {
            return apps.size();
        }

        @Override
        public Object getItem(int position) {
            return apps.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(
                int position,
                View convertView,
                ViewGroup parent
        ) {

            LinearLayout row;

            if (convertView instanceof LinearLayout) {

                row = (LinearLayout) convertView;

            } else {

                row = new LinearLayout(MainActivity.this);

                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(18, 12, 18, 12);
                row.setMinimumHeight(68);
                row.setBackgroundColor(Color.WHITE);

                ImageView icon = new ImageView(MainActivity.this);

                LinearLayout.LayoutParams iconParams =
                        new LinearLayout.LayoutParams(44, 44);

                iconParams.setMargins(0, 0, 16, 0);

                row.addView(icon, iconParams);

                LinearLayout textContainer =
                        new LinearLayout(MainActivity.this);

                textContainer.setOrientation(
                        LinearLayout.VERTICAL
                );

                textContainer.setGravity(Gravity.CENTER_VERTICAL);

                LinearLayout.LayoutParams textParams =
                        new LinearLayout.LayoutParams(
                                0,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                1
                        );

                TextView name = new TextView(MainActivity.this);

                name.setTextColor(Color.rgb(20, 25, 35));
                name.setTextSize(16);
                name.setTypeface(null, Typeface.BOLD);

                textContainer.addView(name);

                TextView packageText =
                        new TextView(MainActivity.this);

                packageText.setTextColor(
                        Color.rgb(110, 115, 125)
                );

                packageText.setTextSize(11);

                textContainer.addView(packageText);

                row.addView(textContainer, textParams);

                TextView status = new TextView(MainActivity.this);

                status.setTextSize(13);
                status.setTypeface(null, Typeface.BOLD);
                status.setPadding(8, 8, 8, 8);

                row.addView(status);
            }

            ResolveInfo info = apps.get(position);

            ImageView icon = (ImageView) row.getChildAt(0);

            LinearLayout textContainer =
                    (LinearLayout) row.getChildAt(1);

            TextView name =
                    (TextView) textContainer.getChildAt(0);

            TextView packageText =
                    (TextView) textContainer.getChildAt(1);

            TextView status =
                    (TextView) row.getChildAt(2);

            String packageName =
                    info.activityInfo.packageName;

            name.setText(info.loadLabel(pm));

            packageText.setText(packageName);

            Drawable appIcon = info.loadIcon(pm);

            icon.setImageDrawable(appIcon);

            if (isSelectedApp(packageName)) {

                status.setText("ADDED");
                status.setTextColor(
                        Color.rgb(0, 145, 100)
                );

            } else {

                status.setText("+ ADD");
                status.setTextColor(
                        Color.rgb(0, 120, 210)
                );
            }

            return row;
        }
    }

    // --------------------------------------------------
    // APP LAUNCHER
    // --------------------------------------------------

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

            launchIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK
            );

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

        // NORMAL SPEECH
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

        // TEXT TO SPEECH
        @JavascriptInterface
        public void speak(String text, String language) {

            runOnUiThread(() -> {

                if (!ttsReady || tts == null) {

                    callback(
                            "broSpeechError",
                            "Text-to-speech is not ready"
                    );

                    if (
                            wakeCommandActive &&
                            isWakeListeningEnabled()
                    ) {
                        resumeWakeService();
                    }

                    return;
                }

                if (language != null && !language.isEmpty()) {

                    tts.setLanguage(
                            Locale.forLanguageTag(language)
                    );
                }

                int speechResult = tts.speak(
                        text,
                        TextToSpeech.QUEUE_FLUSH,
                        null,
                        "BRO_UTTERANCE"
                );

                if (
                        speechResult == TextToSpeech.ERROR &&
                        wakeCommandActive &&
                        isWakeListeningEnabled()
                ) {

                    callback(
                            "broSpeechError",
                            "BRO speech could not start"
                    );

                    resumeWakeService();
                }
            });
        }

        // ----------------------------------------------
        // API KEY MANAGEMENT
        // ----------------------------------------------

        @JavascriptInterface
        public boolean saveApiKey(
                String provider,
                String apiKey
        ) {

            return ApiKeyVault.save(
                    MainActivity.this,
                    provider,
                    apiKey
            );
        }

        @JavascriptInterface
        public boolean hasApiKey(String provider) {

            return ApiKeyVault.has(
                    MainActivity.this,
                    provider
            );
        }

        @JavascriptInterface
        public String getApiKey(String provider) {

            return ApiKeyVault.get(
                    MainActivity.this,
                    provider
            );
        }

        @JavascriptInterface
        public boolean deleteApiKey(String provider) {

            return ApiKeyVault.delete(
                    MainActivity.this,
                    provider
            );
        }

        // ----------------------------------------------
        // ALWAYS LISTENING
        // ----------------------------------------------

        @JavascriptInterface
        public void startAlwaysListening() {

            runOnUiThread(() -> requestWakePermissions());
        }

        @JavascriptInterface
        public void stopAlwaysListening() {

            runOnUiThread(() -> stopWakeService());
        }

        @JavascriptInterface
        public boolean isAlwaysListeningEnabled() {

            return isWakeListeningEnabled();
        }

        // ----------------------------------------------
        // EXISTING DEVICE FEATURES
        // ----------------------------------------------

        @JavascriptInterface
        public String battery() {

            return DeviceTools.battery(MainActivity.this);
        }

        @JavascriptInterface
        public void openSettings() {

            runOnUiThread(() ->
                    DeviceTools.openSettings(MainActivity.this)
            );
        }

        @JavascriptInterface
        public void openApp(String packageName) {

            runOnUiThread(() ->
                    launchApp(packageName)
            );
        }

        // INSTALLED APPS JSON
        @JavascriptInterface
        public String getInstalledApps() {

            return buildInstalledAppsList().toString();
        }

        // SELECTED APPS JSON
        @JavascriptInterface
        public String getSelectedApps() {

            return buildSelectedAppsJson();
        }

        // OPEN NATIVE ANDROID APP PICKER
        @JavascriptInterface
        public void showAppPicker() {

            runOnUiThread(() ->
                    showNativeAppPicker()
            );
        }

        @JavascriptInterface
        public boolean addApp(String packageName) {

            return saveSelectedApp(packageName);
        }

        @JavascriptInterface
        public boolean removeApp(String packageName) {

            return removeSelectedApp(packageName);
        }

        @JavascriptInterface
        public boolean isAppSelected(String packageName) {

            return isSelectedApp(packageName);
        }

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

        // ACCESSIBILITY
        @JavascriptInterface
        public boolean isAccessibilityEnabled() {

            return isBroAccessibilityEnabled();
        }

        @JavascriptInterface
        public void openAccessibilitySettings() {

            runOnUiThread(() ->
                    MainActivity.this.openAccessibilitySettings()
            );
        }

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

        @JavascriptInterface
        public void appGoBack() {

            runOnUiThread(() -> {

                if (BroAccessibilityService.isConnected()) {
                    BroAccessibilityService.goBack();
                }
            });
        }

        // DIAL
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

        // SMS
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

        // VIBRATION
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

        if (requestCode == MIC_REQUEST) {

            if (
                    results.length > 0 &&
                    results[0] == PackageManager.PERMISSION_GRANTED
            ) {

                startRecognition(
                        Locale.getDefault().toLanguageTag()
                );

            } else {

                wakeCommandActive = false;

                callback(
                        "broSpeechError",
                        "Microphone permission denied. Please allow microphone access."
                );

                callback(
                        "broWakeStatus",
                        "Microphone permission is required"
                );
            }

            return;
        }

        if (requestCode == WAKE_PERMISSION_REQUEST) {

            boolean microphoneGranted =
                    checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                            == PackageManager.PERMISSION_GRANTED;

            if (microphoneGranted) {

                enableWakeListening();

            } else {

                callback(
                        "broWakeStatus",
                        "Microphone permission denied"
                );
            }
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

        if (wakeReceiverRegistered) {

            try {
                unregisterReceiver(wakeReceiver);
            } catch (Exception ignored) {
            }

            wakeReceiverRegistered = false;
        }

        if (recognizer != null) {

            try {
                recognizer.cancel();
                recognizer.destroy();
            } catch (Exception ignored) {
            }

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
