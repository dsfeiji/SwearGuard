package com.example.swearguard;

import com.alibaba.dashscope.multimodal.tingwu.TingWuRealtime;
import com.alibaba.dashscope.multimodal.tingwu.TingWuRealtimeCallback;
import com.alibaba.dashscope.multimodal.tingwu.TingWuRealtimeParam;
import com.google.gson.JsonObject;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public final class AliyunTingwuRealtimeClient {
    private static final String BASE_WEBSOCKET_API_URL = "wss://dashscope.aliyuncs.com/api-ws/v1/inference";

    private final JavaPlugin plugin;
    private final TingWuRealtime realtime;
    private final AtomicBoolean ready = new AtomicBoolean(false);
    private final AtomicBoolean stopped = new AtomicBoolean(false);
    private final CountDownLatch speechListenLatch = new CountDownLatch(1);
    private final AtomicLong lastFrameTime = new AtomicLong(System.currentTimeMillis());

    private volatile boolean keepAliveRunning = false;
    private final AtomicBoolean sendFailureLogged = new AtomicBoolean(false);

    public AliyunTingwuRealtimeClient(
            String apiKey,
            String appId,
            String model,
            String dataId,
            Consumer<TranscriptChunk> transcriptConsumer
    ) {
        this.plugin = JavaPlugin.getProvidingPlugin(AliyunTingwuRealtimeClient.class);

        Map<String, Object> input = new HashMap<>();
        input.put("appId", appId);
        input.put("dataId", dataId);
        input.put("directive", "start");

        TingWuRealtimeParam param = TingWuRealtimeParam.builder()
                .model(model)
                .format("pcm")
                .sampleRate(16_000)
                .appId(appId)
                .input(input)
                .apiKey(apiKey)
                .build();

        TingWuRealtimeCallback callback = new TingWuRealtimeCallback() {
            @Override
            public void onStarted(String taskId) {
                plugin.getLogger().info("Tingwu realtime task started: " + taskId);
            }

            @Override
            public void onStopped(String taskId) {
                stopped.set(true);
                stopKeepAlive();
                plugin.getLogger().info("Tingwu realtime task stopped: " + taskId);
            }

            @Override
            public void onError(String errorCode, String errorMsg) {
                // When realtime returns protocol/runtime errors, mark this client unhealthy
                // so the upper layer can re-create a fresh websocket session.
                stopped.set(true);
                stopKeepAlive();
                plugin.getLogger().warning("Tingwu realtime error: " + errorCode + " " + errorMsg);
            }

            @Override
            public void onAiResult(String taskId, JsonObject content) {
            }

            @Override
            public void onRecognizeResult(String taskId, JsonObject content) {
                TranscriptChunk chunk = extractTranscriptChunk(content);
                if (chunk != null && chunk.text() != null && !chunk.text().isBlank()) {
                    transcriptConsumer.accept(new TranscriptChunk(chunk.sentenceId(), chunk.sentenceEnd(), chunk.text().trim()));
                }
            }

            @Override
            public void onSpeechListen(String taskId, String currentDataId) {
                ready.set(true);
                speechListenLatch.countDown();
            }

            @Override
            public void onClosed() {
                stopped.set(true);
                stopKeepAlive();
                plugin.getLogger().info("Tingwu realtime websocket closed.");
            }
        };

        realtime = new TingWuRealtime(BASE_WEBSOCKET_API_URL);
        realtime.call(param, callback);
    }

    public boolean awaitReady() {
        try {
            if (ready.get()) {
                startKeepAlive();
                return true;
            }
            boolean available = speechListenLatch.await(5, TimeUnit.SECONDS);
            if (!available) {
                plugin.getLogger().warning("Tingwu realtime client did not become ready within 5 seconds.");
            } else {
                startKeepAlive();
            }
            return available;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public void sendPcmFrame(byte[] pcmBytes) {
        if (stopped.get() || pcmBytes.length == 0) {
            return;
        }
        try {
            lastFrameTime.set(System.currentTimeMillis());
            realtime.sendAudioFrame(ByteBuffer.wrap(pcmBytes));
        } catch (Throwable throwable) {
            stopped.set(true);
            stopKeepAlive();
            if (sendFailureLogged.compareAndSet(false, true)) {
                plugin.getLogger().warning("Failed to send realtime PCM frame, will reconnect on next packet: " + throwable.getMessage());
            }
        }
    }

    public void startKeepAlive() {
        if (keepAliveRunning) {
            return;
        }
        keepAliveRunning = true;
        Thread keepAliveThread = new Thread(() -> {
            while (keepAliveRunning && !stopped.get()) {
                try {
                    Thread.sleep(10_000);
                } catch (InterruptedException e) {
                    break;
                }
                if (stopped.get() || !keepAliveRunning) {
                    break;
                }
                long elapsed = System.currentTimeMillis() - lastFrameTime.get();
                if (elapsed > 8_000) {
                    // Send a small silent frame to keep connection alive
                    byte[] silence = new byte[320]; // 10ms of 16kHz 16-bit mono silence
                    try {
                        realtime.sendAudioFrame(ByteBuffer.wrap(silence));
                    } catch (Throwable throwable) {
                        stopped.set(true);
                        stopKeepAlive();
                        if (sendFailureLogged.compareAndSet(false, true)) {
                            plugin.getLogger().warning("Keep-alive send failed, realtime client marked stopped: " + throwable.getMessage());
                        }
                        break;
                    }
                }
            }
        }, "TingwuKeepAlive");
        keepAliveThread.setDaemon(true);
        keepAliveThread.start();
    }

    public void stopKeepAlive() {
        keepAliveRunning = false;
    }

    public void stop() {
        stopKeepAlive();
        if (stopped.compareAndSet(false, true)) {
            try {
                realtime.stop();
            } catch (Exception ignored) {
            }
            try {
                realtime.getDuplexApi().close(1000, "bye");
            } catch (Exception ignored) {
            }
        }
    }

    public boolean isStopped() {
        return stopped.get();
    }

    private static TranscriptChunk extractTranscriptChunk(JsonObject content) {
        if (content == null) {
            return null;
        }
        if (content.has("transcription")) {
            JsonObject transcription = content.getAsJsonObject("transcription");
            if (transcription != null) {
                return buildChunk(transcription);
            }
        }
        if (content.has("payload")) {
            JsonObject payload = content.getAsJsonObject("payload");
            if (payload != null && payload.has("output")) {
                return extractTranscriptChunk(payload.getAsJsonObject("output"));
            }
        }
        return null;
    }

    private static TranscriptChunk buildChunk(JsonObject transcription) {
        if (transcription == null || !transcription.has("text")) {
            return null;
        }
        String text = transcription.get("text").getAsString();
        int sentenceId = transcription.has("sentenceId") ? transcription.get("sentenceId").getAsInt() : -1;
        boolean sentenceEnd = transcription.has("sentenceEnd") && transcription.get("sentenceEnd").getAsBoolean();
        return new TranscriptChunk(sentenceId, sentenceEnd, text);
    }
}
