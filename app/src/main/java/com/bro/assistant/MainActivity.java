
package com.bro.assistant;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.DialogInterface;
import android.content.Intent;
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

            } catch (Exception ignored) {}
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

            listView.setOnItemClickListener((parent, view, position, id) -> {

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

        // Installed apps JSON
        @JavascriptInterface
        public String getInstalledApps() {

            return buildInstalledAppsList().toString();
        }

        // Selected apps JSON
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
