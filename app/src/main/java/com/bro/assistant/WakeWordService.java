
package com.bro.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

public class WakeWordService extends Service {

    public static final String ACTION_START =
        "com.bro.assistant.WAKE_START";

    public static final String ACTION_STOP =
        "com.bro.assistant.WAKE_STOP";

    public static final String ACTION_RESUME =
        "com.bro.assistant.WAKE_RESUME";

    public static final String ACTION_DETECTED =
        "com.bro.assistant.WAKE_DETECTED";

    public static final String ACTION_STATUS =
        "com.bro.assistant.WAKE_STATUS";

    private static final String PREFS = "bro_voice";
    private static final String PREF_KEY = "deepgram_key";

    private static final String CHANNEL_ID = "bro_wake_channel";
    private static final int NOTIFICATION_ID = 501;

    private static final int SAMPLE_RATE = 16000;

    private final AtomicBoolean capturing = new AtomicBoolean(false);
    private final AtomicBoolean wakeDetected = new AtomicBoolean(false);

    private AudioRecord audioRecord;
    private Thread audioThread;

    private OkHttpClient httpClient;
    private WebSocket webSocket;

    private PowerManager.WakeLock wakeLock;

    private String apiKey = "";

    @Override
    public void onCreate() {
        super.onCreate();

        createNotificationChannel();

        httpClient = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(0, TimeUnit.MILLISECONDS)
            .build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {

        if (intent == null) {
            return START_NOT_STICKY;
        }

        String action = intent.getAction();

        if (ACTION_STOP.equals(action)) {
            stopEverything();
            return START_NOT_STICKY;
        }

        if (ACTION_RESUME.equals(action)) {
            wakeDetected.set(false);
            startDeepgramConnection();
            return START_STICKY;
        }

        if (ACTION_START.equals(action)) {

            startForegroundNotification("Connecting to BRO voice service");

            apiKey = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString(PREF_KEY, "");

            if (apiKey == null || apiKey.trim().isEmpty()) {
                sendStatus("Deepgram API key missing");
                stopEverything();
                return START_NOT_STICKY;
            }

            wakeDetected.set(false);
            acquireWakeLock();
            startDeepgramConnection();

            return START_STICKY;
        }

        return START_NOT_STICKY;
    }

    // --------------------------------------------------
    // NOTIFICATION
    // --------------------------------------------------

    private void createNotificationChannel() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "BRO Always Listening",
                NotificationManager.IMPORTANCE_LOW
            );

            channel.setDescription(
                "Shows when BRO is listening for its wake word."
            );

            NotificationManager manager =
                getSystemService(NotificationManager.class);

            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    private void startForegroundNotification(String message) {

        Intent openIntent = new Intent(this, MainActivity.class);

        PendingIntent pendingIntent = PendingIntent.getActivity(
            this,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT |
                (Build.VERSION.SDK_INT >= 23
                    ? PendingIntent.FLAG_IMMUTABLE
                    : 0)
        );

        Intent stopIntent = new Intent(this, WakeWordService.class);
        stopIntent.setAction(ACTION_STOP);

        PendingIntent stopPendingIntent = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT |
                (Build.VERSION.SDK_INT >= 23
                    ? PendingIntent.FLAG_IMMUTABLE
                    : 0)
        );

        Notification notification =
            new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.bro_icon)
                .setContentTitle("BRO is active")
                .setContentText(message)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .addAction(
                    android.R.drawable.ic_media_pause,
                    "STOP",
                    stopPendingIntent
                )
                .build();

        if (Build.VERSION.SDK_INT >= 29) {

            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            );

        } else {

            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void updateNotification(String message) {
        startForegroundNotification(message);
    }

    // --------------------------------------------------
    // WAKE LOCK
    // --------------------------------------------------

    private void acquireWakeLock() {

        try {

            PowerManager manager =
                (PowerManager) getSystemService(POWER_SERVICE);

            if (manager != null && wakeLock == null) {

                wakeLock = manager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "BRO:WakeWordLock"
                );

                wakeLock.acquire();
            }

        } catch (Exception error) {
            sendStatus("Wake lock error: " + error.getMessage());
        }
    }

    private void releaseWakeLock() {

        try {

            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }

        } catch (Exception ignored) {}

        wakeLock = null;
    }

    // --------------------------------------------------
    // DEEPGRAM CONNECTION
    // --------------------------------------------------

    private void startDeepgramConnection() {

        if (wakeDetected.get()) return;

        closeConnection();

        sendStatus("Connecting to Deepgram...");

        String url =
            "wss://api.deepgram.com/v1/listen" +
            "?model=nova-3" +
            "&language=multi" +
            "&encoding=linear16" +
            "&sample_rate=16000" +
            "&channels=1" +
            "&interim_results=true" +
            "&endpointing=300" +
            "&vad_events=true";

        Request request = new Request.Builder()
            .url(url)
            .addHeader("Authorization", "Token " + apiKey)
            .build();

        webSocket = httpClient.newWebSocket(
            request,
            new WebSocketListener() {

                @Override
                public void onOpen(
                    WebSocket socket,
                    Response response
                ) {

                    if (wakeDetected.get()) {
                        socket.close(1000, "Wake already detected");
                        return;
                    }

                    sendStatus("BRO is listening online");
                    updateNotification("Listening for BRO wake word");

                    startAudioCapture();
                }

                @Override
                public void onMessage(
                    WebSocket socket,
                    String text
                ) {

                    processTranscript(text);
                }

                @Override
                public void onFailure(
                    WebSocket socket,
                    Throwable error,
                    Response response
                ) {

                    stopAudioCapture();

                    sendStatus(
                        "Deepgram connection error: " +
                        error.getMessage()
                    );

                    updateNotification("Voice connection error");
                }

                @Override
                public void onClosed(
                    WebSocket socket,
                    int code,
                    String reason
                ) {

                    stopAudioCapture();
                }
            }
        );
    }

    // --------------------------------------------------
    // MICROPHONE CAPTURE
    // --------------------------------------------------

    private void startAudioCapture() {

        if (capturing.get() || wakeDetected.get()) return;

        try {

            int minimumBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            );

            if (minimumBuffer <= 0) {
                sendStatus("Microphone buffer initialization failed");
                return;
            }

            int bufferSize = Math.max(minimumBuffer, 4096);

            audioRecord = new AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize * 2
            );

            if (
                audioRecord.getState() !=
                AudioRecord.STATE_INITIALIZED
            ) {
                sendStatus("Microphone initialization failed");
                stopAudioCapture();
                return;
            }

            audioRecord.startRecording();

            capturing.set(true);

            audioThread = new Thread(() -> {

                byte[] buffer = new byte[bufferSize];

                while (capturing.get() && !wakeDetected.get()) {

                    AudioRecord recorder = audioRecord;

                    if (recorder == null) break;

                    int read = recorder.read(
                        buffer,
                        0,
                        buffer.length
                    );

                    if (read > 0) {

                        WebSocket socket = webSocket;

                        if (socket != null && capturing.get()) {

                            socket.send(
                                ByteString.of(buffer, 0, read)
                            );
                        }

                    } else if (read < 0) {

                        sendStatus(
                            "Microphone read error: " + read
                        );

                        break;
                    }
                }

            }, "BRO-Audio-Capture");

            audioThread.start();

        } catch (SecurityException error) {

            sendStatus("Microphone permission denied");
            stopAudioCapture();

        } catch (Exception error) {

            sendStatus(
                "Microphone error: " + error.getMessage()
            );

            stopAudioCapture();
        }
    }

    private void stopAudioCapture() {

        capturing.set(false);

        try {

            if (audioRecord != null) {

                if (
                    audioRecord.getRecordingState() ==
                    AudioRecord.RECORDSTATE_RECORDING
                ) {
                    audioRecord.stop();
                }

                audioRecord.release();
            }

        } catch (Exception ignored) {}

        audioRecord = null;
    }

    // --------------------------------------------------
    // WAKE WORD DETECTION
    // --------------------------------------------------

    private void processTranscript(String jsonText) {

        try {

            JSONObject response = new JSONObject(jsonText);

            if (!"Results".equals(response.optString("type"))) {
                return;
            }

            JSONObject channel = response.optJSONObject("channel");

            if (channel == null) return;

            JSONArray alternatives =
                channel.optJSONArray("alternatives");

            if (alternatives == null || alternatives.length() == 0) {
                return;
            }

            JSONObject first = alternatives.getJSONObject(0);

            String transcript =
                first.optString("transcript", "").trim();

            if (transcript.isEmpty()) return;

            boolean isFinal = response.optBoolean("is_final", false);
            boolean speechFinal =
                response.optBoolean("speech_final", false);

            if (!isFinal && !speechFinal) return;

            String normalized = transcript.toLowerCase().trim();

            boolean detected = Pattern.compile(
                "(^|[^a-z])bro([^a-z]|$)",
                Pattern.CASE_INSENSITIVE
            ).matcher(normalized).find();

            if (detected) {
                activateBRO(transcript);
            }

        } catch (Exception error) {

            android.util.Log.e(
                "BRO_WAKE",
                "Transcript parse error",
                error
            );
        }
    }

    private void activateBRO(String transcript) {

        if (!wakeDetected.compareAndSet(false, true)) return;

        stopAudioCapture();

        WebSocket socket = webSocket;

        if (socket != null) {
            socket.send("{\"type\":\"CloseStream\"}");
            socket.close(1000, "BRO wake word detected");
            webSocket = null;
        }

        updateNotification("BRO activated");

        Intent intent = new Intent(ACTION_DETECTED);

        intent.setPackage(getPackageName());

        intent.putExtra("transcript", transcript);

        sendBroadcast(intent);

        sendStatus("BRO wake word detected");
    }

    // --------------------------------------------------
    // STATUS BROADCAST
    // --------------------------------------------------

    private void sendStatus(String message) {

        Intent intent = new Intent(ACTION_STATUS);

        intent.setPackage(getPackageName());

        intent.putExtra("message", message);

        sendBroadcast(intent);
    }

    // --------------------------------------------------
    // CONNECTION CLEANUP
    // --------------------------------------------------

    private void closeConnection() {

        stopAudioCapture();

        try {

            if (webSocket != null) {
                webSocket.close(1000, "Connection closed");
                webSocket = null;
            }

        } catch (Exception ignored) {}
    }

    private void stopEverything() {

        wakeDetected.set(true);

        closeConnection();

        releaseWakeLock();

        stopForeground(true);

        stopSelf();
    }

    @Override
    public void onDestroy() {

        closeConnection();
        releaseWakeLock();

        if (httpClient != null) {
            httpClient.dispatcher().executorService().shutdown();
            httpClient.connectionPool().evictAll();
        }

        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
