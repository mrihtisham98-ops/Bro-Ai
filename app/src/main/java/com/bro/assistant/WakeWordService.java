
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
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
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

    private static final String CHANNEL_ID = "bro_wake_channel";
    private static final int NOTIFICATION_ID = 501;

    private static final int SAMPLE_RATE = 16000;

    private final AtomicBoolean capturing =
            new AtomicBoolean(false);

    private final AtomicBoolean wakeDetected =
            new AtomicBoolean(false);

    private final Handler handler =
            new Handler(Looper.getMainLooper());

    private AudioRecord audioRecord;
    private Thread audioThread;

    private OkHttpClient httpClient;
    private WebSocket webSocket;

    private PowerManager.WakeLock wakeLock;

    private String apiKey = "";

    private boolean serviceActive = false;
    private int reconnectAttempts = 0;

    private static final int MAX_RECONNECT_ATTEMPTS = 10;

    private final Runnable reconnectRunnable = () -> {

        if (!serviceActive || wakeDetected.get()) {
            return;
        }

        if (apiKey == null || apiKey.trim().isEmpty()) {
            sendStatus("Deepgram API key missing");
            return;
        }

        reconnectAttempts++;

        sendStatus(
                "Reconnecting to Deepgram... Attempt "
                        + reconnectAttempts
        );

        startDeepgramConnection();
    };

    // --------------------------------------------------
    // SERVICE CREATE
    // --------------------------------------------------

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

    // --------------------------------------------------
    // SERVICE START
    // --------------------------------------------------

    @Override
    public int onStartCommand(
            Intent intent,
            int flags,
            int startId
    ) {

        if (intent == null) {
            return START_NOT_STICKY;
        }

        String action = intent.getAction();

        if (ACTION_STOP.equals(action)) {

            stopEverything();

            return START_NOT_STICKY;
        }

        if (
                ACTION_START.equals(action) ||
                ACTION_RESUME.equals(action)
        ) {

            startListeningService();

            return START_STICKY;
        }

        return START_NOT_STICKY;
    }

    private void startListeningService() {

        serviceActive = true;

        handler.removeCallbacks(reconnectRunnable);

        wakeDetected.set(false);

        reconnectAttempts = 0;

        // Foreground notification must start immediately.
        try {

            startForegroundNotification(
                    "Connecting to Deepgram..."
            );

        } catch (Exception error) {

            sendStatus(
                    "Foreground service error: "
                            + error.getMessage()
            );

            serviceActive = false;

            stopSelf();

            return;
        }

        // IMPORTANT:
        // Read key from the same encrypted vault used by MainActivity.
        apiKey = MainActivity.ApiKeyVault.get(
                getApplicationContext(),
                "deepgram"
        );

        if (apiKey == null || apiKey.trim().isEmpty()) {

            sendStatus(
                    "Deepgram API key missing. Save your key in Deepgram Settings."
            );

            stopEverything();

            return;
        }

        acquireWakeLock();

        startDeepgramConnection();
    }

    // --------------------------------------------------
    // NOTIFICATION CHANNEL
    // --------------------------------------------------

    private void createNotificationChannel() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            NotificationChannel channel =
                    new NotificationChannel(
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

    // --------------------------------------------------
    // FOREGROUND NOTIFICATION
    // --------------------------------------------------

    private void startForegroundNotification(String message) {

        Intent openIntent =
                new Intent(this, MainActivity.class);

        PendingIntent pendingIntent =
                PendingIntent.getActivity(
                        this,
                        100,
                        openIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT |
                                (Build.VERSION.SDK_INT >= 23
                                        ? PendingIntent.FLAG_IMMUTABLE
                                        : 0)
                );

        Intent stopIntent =
                new Intent(this, WakeWordService.class);

        stopIntent.setAction(ACTION_STOP);

        PendingIntent stopPendingIntent =
                PendingIntent.getService(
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
                        .setCategory(
                                NotificationCompat.CATEGORY_SERVICE
                        )
                        .setPriority(
                                NotificationCompat.PRIORITY_LOW
                        )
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

            startForeground(
                    NOTIFICATION_ID,
                    notification
            );
        }
    }

    private void updateNotification(String message) {

        if (!serviceActive) return;

        startForegroundNotification(message);
    }

    // --------------------------------------------------
    // WAKE LOCK
    // --------------------------------------------------

    private void acquireWakeLock() {

        try {

            PowerManager manager =
                    (PowerManager) getSystemService(POWER_SERVICE);

            if (manager != null) {

                if (wakeLock == null) {

                    wakeLock = manager.newWakeLock(
                            PowerManager.PARTIAL_WAKE_LOCK,
                            "BRO:WakeWordLock"
                    );
                }

                if (!wakeLock.isHeld()) {
                    wakeLock.acquire();
                }
            }

        } catch (Exception error) {

            sendStatus(
                    "Wake lock error: " + error.getMessage()
            );
        }
    }

    private void releaseWakeLock() {

        try {

            if (
                    wakeLock != null &&
                    wakeLock.isHeld()
            ) {
                wakeLock.release();
            }

        } catch (Exception ignored) {}

        wakeLock = null;
    }

    // --------------------------------------------------
    // DEEPGRAM CONNECTION
    // --------------------------------------------------

    private void startDeepgramConnection() {

        if (!serviceActive || wakeDetected.get()) {
            return;
        }

        stopAudioCapture();

        WebSocket previousSocket = webSocket;
        webSocket = null;

        if (previousSocket != null) {
            previousSocket.close(1000, "Reconnecting");
        }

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

        Request request =
                new Request.Builder()
                        .url(url)
                        .addHeader(
                                "Authorization",
                                "Token " + apiKey
                        )
                        .build();

        webSocket = httpClient.newWebSocket(
                request,
                new WebSocketListener() {

                    @Override
                    public void onOpen(
                            WebSocket socket,
                            Response response
                    ) {

                        if (
                                !serviceActive ||
                                wakeDetected.get()
                        ) {

                            socket.close(
                                    1000,
                                    "Service stopped"
                            );

                            return;
                        }

                        reconnectAttempts = 0;

                        sendStatus(
                                "BRO is listening online"
                        );

                        updateNotification(
                                "Listening for BRO wake word"
                        );

                        startAudioCapture();
                    }

                    @Override
                    public void onMessage(
                            WebSocket socket,
                            String text
                    ) {

                        if (serviceActive && !wakeDetected.get()) {
                            processTranscript(text);
                        }
                    }

                    @Override
                    public void onFailure(
                            WebSocket socket,
                            Throwable error,
                            Response response
                    ) {

                        stopAudioCapture();

                        if (!serviceActive || wakeDetected.get()) {
                            return;
                        }

                        int responseCode =
                                response != null
                                        ? response.code()
                                        : -1;

                        if (responseCode == 401 ||
                                responseCode == 403) {

                            sendStatus(
                                    "Deepgram authentication failed. Check your API key and permissions."
                            );

                            updateNotification(
                                    "Deepgram API authentication failed"
                            );

                            return;
                        }

                        sendStatus(
                                "Deepgram connection error: "
                                        + error.getMessage()
                        );

                        updateNotification(
                                "Connection lost. Reconnecting..."
                        );

                        scheduleReconnect();
                    }

                    @Override
                    public void onClosed(
                            WebSocket socket,
                            int code,
                            String reason
                    ) {

                        stopAudioCapture();

                        if (
                                serviceActive &&
                                !wakeDetected.get()
                        ) {

                            sendStatus(
                                    "Deepgram connection closed: "
                                            + reason
                            );

                            scheduleReconnect();
                        }
                    }
                }
        );
    }

    // --------------------------------------------------
    // AUTOMATIC RECONNECT
    // --------------------------------------------------

    private void scheduleReconnect() {

        if (!serviceActive || wakeDetected.get()) {
            return;
        }

        if (reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) {

            sendStatus(
                    "Unable to reconnect. Please restart BRO listening."
            );

            updateNotification(
                    "Connection stopped. Restart listening."
            );

            return;
        }

        handler.removeCallbacks(reconnectRunnable);

        handler.postDelayed(
                reconnectRunnable,
                3000
        );
    }

    // --------------------------------------------------
    // MICROPHONE CAPTURE
    // --------------------------------------------------

    private void startAudioCapture() {

        if (
                capturing.get() ||
                wakeDetected.get() ||
                !serviceActive
        ) {
            return;
        }

        try {

            int minimumBuffer =
                    AudioRecord.getMinBufferSize(
                            SAMPLE_RATE,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT
                    );

            if (minimumBuffer <= 0) {

                sendStatus(
                        "Microphone buffer initialization failed"
                );

                scheduleReconnect();

                return;
            }

            int bufferSize =
                    Math.max(minimumBuffer, 4096);

            AudioRecord recorder =
                    new AudioRecord(
                            MediaRecorder.AudioSource.VOICE_RECOGNITION,
                            SAMPLE_RATE,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            bufferSize * 2
                    );

            if (
                    recorder.getState() !=
                    AudioRecord.STATE_INITIALIZED
            ) {

                recorder.release();

                sendStatus(
                        "Microphone initialization failed"
                );

                scheduleReconnect();

                return;
            }

            recorder.startRecording();

            audioRecord = recorder;

            capturing.set(true);

            audioThread = new Thread(() -> {

                byte[] buffer = new byte[bufferSize];

                while (
                        capturing.get() &&
                        !wakeDetected.get() &&
                        serviceActive
                ) {

                    AudioRecord currentRecorder =
                            audioRecord;

                    if (currentRecorder == null) {
                        break;
                    }

                    int read;

                    try {

                        read = currentRecorder.read(
                                buffer,
                                0,
                                buffer.length
                        );

                    } catch (Exception error) {

                        sendStatus(
                                "Audio read error: "
                                        + error.getMessage()
                        );

                        break;
                    }

                    if (read > 0) {

                        WebSocket socket = webSocket;

                        if (
                                socket != null &&
                                capturing.get()
                        ) {

                            boolean sent = socket.send(
                                    ByteString.of(
                                            buffer,
                                            0,
                                            read
                                    )
                            );

                            if (!sent) {
                                sendStatus(
                                        "Audio transmission failed"
                                );

                                break;
                            }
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

            sendStatus("Microphone connected. Listening for BRO...");

        } catch (SecurityException error) {

            sendStatus(
                    "Microphone permission denied"
            );

            stopAudioCapture();

        } catch (Exception error) {

            sendStatus(
                    "Microphone error: " + error.getMessage()
            );

            stopAudioCapture();

            scheduleReconnect();
        }
    }

    private void stopAudioCapture() {

        capturing.set(false);

        AudioRecord recorder = audioRecord;
        audioRecord = null;

        if (recorder != null) {

            try {

                if (
                        recorder.getRecordingState() ==
                        AudioRecord.RECORDSTATE_RECORDING
                ) {
                    recorder.stop();
                }

            } catch (Exception ignored) {}

            try {
                recorder.release();
            } catch (Exception ignored) {}
        }
    }

    // --------------------------------------------------
    // WAKE WORD DETECTION
    // --------------------------------------------------

    private void processTranscript(String jsonText) {

        try {

            JSONObject response =
                    new JSONObject(jsonText);

            if (
                    !"Results".equals(
                            response.optString("type")
                    )
            ) {
                return;
            }

            JSONObject channel =
                    response.optJSONObject("channel");

            if (channel == null) return;

            JSONArray alternatives =
                    channel.optJSONArray("alternatives");

            if (
                    alternatives == null ||
                    alternatives.length() == 0
            ) {
                return;
            }

            JSONObject first =
                    alternatives.getJSONObject(0);

            String transcript =
                    first.optString(
                            "transcript",
                            ""
                    ).trim();

            if (transcript.isEmpty()) return;

            boolean isFinal =
                    response.optBoolean(
                            "is_final",
                            false
                    );

            boolean speechFinal =
                    response.optBoolean(
                            "speech_final",
                            false
                    );

            if (!isFinal && !speechFinal) {
                return;
            }

            boolean detected =
                    Pattern.compile(
                            "(^|[^a-z])bro([^a-z]|$)",
                            Pattern.CASE_INSENSITIVE
                    )
                    .matcher(transcript)
                    .find();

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

    // --------------------------------------------------
    // ACTIVATE BRO
    // --------------------------------------------------

    private void activateBRO(String transcript) {

        if (
                !wakeDetected.compareAndSet(
                        false,
                        true
                )
        ) {
            return;
        }

        handler.removeCallbacks(reconnectRunnable);

        stopAudioCapture();

        WebSocket socket = webSocket;
        webSocket = null;

        if (socket != null) {

            socket.send(
                    "{\"type\":\"CloseStream\"}"
            );

            socket.close(
                    1000,
                    "BRO wake word detected"
            );
        }

        updateNotification("BRO activated");

        Intent intent =
                new Intent(ACTION_DETECTED);

        intent.setPackage(getPackageName());

        intent.putExtra(
                "transcript",
                transcript
        );

        sendBroadcast(intent);

        sendStatus(
                "BRO wake word detected"
        );
    }

    // --------------------------------------------------
    // STATUS BROADCAST
    // --------------------------------------------------

    private void sendStatus(String message) {

        Intent intent =
                new Intent(ACTION_STATUS);

        intent.setPackage(getPackageName());

        // MainActivity reads "status", so use the same key.
        intent.putExtra(
                "status",
                message
        );

        sendBroadcast(intent);
    }

    // --------------------------------------------------
    // CONNECTION CLEANUP
    // --------------------------------------------------

    private void closeConnection() {

        stopAudioCapture();

        WebSocket socket = webSocket;
        webSocket = null;

        if (socket != null) {

            try {
                socket.close(1000, "Connection closed");
            } catch (Exception ignored) {}
        }
    }

    private void stopEverything() {

        serviceActive = false;

        wakeDetected.set(true);

        handler.removeCallbacks(reconnectRunnable);

        closeConnection();

        releaseWakeLock();

        stopForeground(true);

        stopSelf();
    }

    // --------------------------------------------------
    // SERVICE DESTROY
    // --------------------------------------------------

    @Override
    public void onDestroy() {

        serviceActive = false;

        handler.removeCallbacks(reconnectRunnable);

        closeConnection();

        releaseWakeLock();

        if (httpClient != null) {

            httpClient.dispatcher()
                    .executorService()
                    .shutdown();

            httpClient.connectionPool()
                    .evictAll();
        }

        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
