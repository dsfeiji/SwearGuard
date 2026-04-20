package com.example.swearguard;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public final class VoiceTranscriptionService {
    private static final int TARGET_SAMPLE_RATE = 16_000;
    private static final int TARGET_FRAME_BYTES = TARGET_SAMPLE_RATE / 10 * Short.BYTES;
    private static final int MAX_BUFFER_BYTES = TARGET_SAMPLE_RATE * Short.BYTES * 5;

    private static final AliyunTingwuTaskClient TASK_CLIENT = new AliyunTingwuTaskClient();

    private final JavaPlugin plugin;
    private final Object voicechatApi;
    private final Class<?> voicechatApiClass;
    private final PluginConfig config;
    private final TranscriptModerationService transcriptModerationService;
    private final Map<UUID, PlayerAudioSession> sessions = new ConcurrentHashMap<>();
    private final AtomicBoolean missingApiKeyLogged = new AtomicBoolean(false);
    private final AtomicBoolean missingAppIdLogged = new AtomicBoolean(false);

    public VoiceTranscriptionService(
            JavaPlugin plugin,
            Object voicechatApi,
            Class<?> voicechatApiClass,
            PluginConfig config,
            TranscriptModerationService transcriptModerationService
    ) {
        this.plugin = plugin;
        this.voicechatApi = voicechatApi;
        this.voicechatApiClass = voicechatApiClass;
        this.config = config;
        this.transcriptModerationService = transcriptModerationService;
    }

    private Object createDecoder() throws Exception {
        java.lang.reflect.Method createDecoderMethod = voicechatApiClass.getMethod("createDecoder");
        return createDecoderMethod.invoke(voicechatApi);
    }

    public void acceptVoicePacket(UUID playerId, String playerName, byte[] opusData) {
        plugin.getLogger().info("[VOICE PACKET] Received from player=" + playerName + " (packet size: " + (opusData != null ? opusData.length : 0) + " bytes)");

        String apiKey = config.resolveTingwuApiKey();
        String appId = config.resolveTingwuAppId();
        String model = config.resolveTingwuModel();

        if (apiKey == null || apiKey.isBlank()) {
            if (missingApiKeyLogged.compareAndSet(false, true)) {
                plugin.getLogger().warning("Speech transcription skipped: TINGWU_API_KEY is not set.");
            }
            return;
        }
        if (appId == null || appId.isBlank()) {
            if (missingAppIdLogged.compareAndSet(false, true)) {
                plugin.getLogger().warning("Speech transcription skipped: TINGWU_APP_ID is not set.");
            }
            return;
        }

        PlayerAudioSession session = sessions.computeIfAbsent(
                playerId,
                ignored -> {
                    try {
                        return new PlayerAudioSession(createDecoder());
                    } catch (Exception e) {
                        plugin.getLogger().severe("Failed to create decoder for player " + playerName + ": " + e.getMessage());
                        throw new RuntimeException(e);
                    }
                }
        );

        synchronized (session) {
            // If realtime websocket was closed/errored, reset only realtime state and reconnect.
            if (session.isStopped()) {
                plugin.getLogger().info("Realtime client stopped, reconnecting for player " + playerName);
                session.resetRealtimeConnection();
            }

            short[] decoded = session.decode(opusData);
            if (decoded == null) {
                // Decoder is likely broken. Remove this session so next packet recreates decoder/client.
                plugin.getLogger().warning("Decoder failed, recreating audio session for player " + playerName);
                sessions.remove(playerId, session);
                session.close();
                return;
            }
            if (decoded.length == 0) {
                return;
            }

            short[] downsampled = PcmAudioUtil.downsample48kTo16k(decoded);
            byte[] pcmBytes = PcmAudioUtil.shortsToLittleEndianBytes(downsampled);
            session.append(pcmBytes);
            session.ensureRealtimeClient(apiKey, appId, model, playerId, playerName);
            session.flushReadyFrames();
        }
    }

    public void clearPlayer(UUID playerId) {
        PlayerAudioSession session = sessions.remove(playerId);
        if (session != null) {
            synchronized (session) {
                session.close();
            }
        }
    }

    public void shutdown() {
        sessions.keySet().forEach(this::clearPlayer);
    }

    private final class PlayerAudioSession {
        private final Object decoder;
        private byte[] pcmBuffer = new byte[0];
        private AliyunTingwuRealtimeClient realtimeClient;
        private boolean ready;
        private boolean initializing;
        private long nextInitAttemptAt;
        private boolean attemptedConnection;
        private int activeSentenceId = -1;
        private String lastSentenceText = "";
        private String lastModeratedText = "";
        private boolean sentenceHadPunishment;
        private long skillCooldownUntil = 0;
        private boolean exceededLimitThisSentence = false;

        private PlayerAudioSession(Object decoder) {
            this.decoder = decoder;
        }

        private short[] decode(byte[] opusData) {
            try {
                java.lang.reflect.Method decodeMethod = decoder.getClass().getMethod("decode", byte[].class);
                return (short[]) decodeMethod.invoke(decoder, opusData);
            } catch (Exception e) {
                plugin.getLogger().warning("Failed to decode audio: " + e.getMessage());
                return null;
            }
        }

        private void close() {
            try {
                if (realtimeClient != null) {
                    realtimeClient.stop();
                }
                java.lang.reflect.Method closeMethod = decoder.getClass().getMethod("close");
                closeMethod.invoke(decoder);
            } catch (Exception e) {
                plugin.getLogger().warning("Failed to close decoder: " + e.getMessage());
            }
        }

        private void flushRemainingFrames() {
            if (!ready || realtimeClient == null || pcmBuffer.length == 0) {
                return;
            }
            while (pcmBuffer.length >= TARGET_FRAME_BYTES) {
                byte[] frame = new byte[TARGET_FRAME_BYTES];
                System.arraycopy(pcmBuffer, 0, frame, 0, TARGET_FRAME_BYTES);
                byte[] remaining = new byte[pcmBuffer.length - TARGET_FRAME_BYTES];
                System.arraycopy(pcmBuffer, TARGET_FRAME_BYTES, remaining, 0, remaining.length);
                pcmBuffer = remaining;
                realtimeClient.sendPcmFrame(frame);
            }
            if (pcmBuffer.length > 0) {
                byte[] frame = new byte[TARGET_FRAME_BYTES];
                System.arraycopy(pcmBuffer, 0, frame, 0, pcmBuffer.length);
                pcmBuffer = new byte[0];
                realtimeClient.sendPcmFrame(frame);
            }
        }

        private void reset() {
            pcmBuffer = new byte[0];
            ready = false;
            initializing = false;
            nextInitAttemptAt = 0;
            attemptedConnection = false;
            realtimeClient = null;
            resetSentenceTracking();
        }

        private void resetRealtimeConnection() {
            if (realtimeClient != null) {
                try {
                    realtimeClient.stop();
                } catch (Exception ignored) {
                }
            }
            ready = false;
            initializing = false;
            nextInitAttemptAt = 0;
            attemptedConnection = true;
            realtimeClient = null;
            resetSentenceTracking();
        }

        private boolean isStopped() {
            if (realtimeClient != null && realtimeClient.isStopped()) {
                return true;
            }
            return attemptedConnection && realtimeClient == null && !initializing && System.currentTimeMillis() >= nextInitAttemptAt;
        }

        private void ensureRealtimeClient(String apiKey, String appId, String model, UUID playerId, String playerName) {
            if (realtimeClient != null || initializing) {
                return;
            }
            if (System.currentTimeMillis() < nextInitAttemptAt) {
                return;
            }

            initializing = true;
            attemptedConnection = true;
            CompletableFuture.runAsync(() -> initializeRealtimeClient(apiKey, appId, model, playerId, playerName));
        }

        private void initializeRealtimeClient(String apiKey, String appId, String model, UUID playerId, String playerName) {
            try {
                String dataId = TASK_CLIENT.createRealtimeMeetingTask(apiKey, appId);
                AliyunTingwuRealtimeClient client = new AliyunTingwuRealtimeClient(
                        apiKey,
                        appId,
                        model,
                        dataId,
                        chunk -> Bukkit.getScheduler().runTask(plugin, () -> {
                            Player currentPlayer = Bukkit.getPlayer(playerId);
                            if (currentPlayer != null && currentPlayer.isOnline()) {
                                handleTranscriptChunk(currentPlayer, chunk);
                            }
                        })
                );

                boolean becameReady = client.awaitReady();
                synchronized (this) {
                    if (becameReady) {
                        realtimeClient = client;
                        ready = true;
                        plugin.getLogger().info("Tingwu realtime transcription became ready for player=" + playerName + " dataId=" + dataId);
                        flushReadyFrames();
                    } else {
                        client.stop();
                        ready = false;
                        realtimeClient = null;
                        nextInitAttemptAt = System.currentTimeMillis() + 10_000L;
                    }
                }
            } catch (Throwable throwable) {
                synchronized (this) {
                    ready = false;
                    realtimeClient = null;
                    nextInitAttemptAt = System.currentTimeMillis() + 10_000L;
                }
                plugin.getLogger().severe("Failed to initialize Tingwu realtime transcription for player=" + playerName + " model=" + model + ": " + throwable.getMessage());
            } finally {
                synchronized (this) {
                    initializing = false;
                }
            }
        }

        private void append(byte[] pcmBytes) {
            byte[] merged = new byte[pcmBuffer.length + pcmBytes.length];
            System.arraycopy(pcmBuffer, 0, merged, 0, pcmBuffer.length);
            System.arraycopy(pcmBytes, 0, merged, pcmBuffer.length, pcmBytes.length);
            if (merged.length > MAX_BUFFER_BYTES) {
                byte[] trimmed = new byte[MAX_BUFFER_BYTES];
                System.arraycopy(merged, merged.length - MAX_BUFFER_BYTES, trimmed, 0, MAX_BUFFER_BYTES);
                pcmBuffer = trimmed;
                return;
            }
            pcmBuffer = merged;
        }

        private void flushReadyFrames() {
            if (!ready || realtimeClient == null) {
                return;
            }

            while (pcmBuffer.length >= TARGET_FRAME_BYTES) {
                byte[] frame = new byte[TARGET_FRAME_BYTES];
                System.arraycopy(pcmBuffer, 0, frame, 0, TARGET_FRAME_BYTES);

                byte[] remaining = new byte[pcmBuffer.length - TARGET_FRAME_BYTES];
                System.arraycopy(pcmBuffer, TARGET_FRAME_BYTES, remaining, 0, remaining.length);
                pcmBuffer = remaining;

                realtimeClient.sendPcmFrame(frame);
            }
        }

        private void handleTranscriptChunk(Player player, TranscriptChunk chunk) {
            synchronized (this) {
                String normalizedTranscript = TextEncodingUtil.normalizeTranscript(chunk.text());
                if (normalizedTranscript.isBlank()) {
                    if (chunk.sentenceEnd()) {
                        resetSentenceTracking();
                    }
                    return;
                }

                // Always use incremental delta - diff from last moderated text
                String moderationTarget = extractIncrementalModerationTarget(normalizedTranscript);

                // Update tracking
                activeSentenceId = chunk.sentenceId();
                lastSentenceText = normalizedTranscript;
                lastModeratedText = normalizedTranscript;

                // Cooldown check
                if (sentenceHadPunishment && System.currentTimeMillis() < skillCooldownUntil) {
                    if (chunk.sentenceEnd()) {
                        resetSentenceTracking();
                    }
                    return;
                }

                boolean actionTaken = !moderationTarget.isBlank() && transcriptModerationService.handleTranscript(player, moderationTarget);
                if (actionTaken) {
                    sentenceHadPunishment = true;
                    skillCooldownUntil = System.currentTimeMillis() + 3_000L;
                    if (chunk.sentenceEnd()) {
                        resetSentenceTracking();
                    }
                    return;
                }

                if (chunk.sentenceEnd()) {
                    resetSentenceTracking();
                }
            }
        }

        private String extractDelta(String transcript) {
            if (lastSentenceText.isBlank()) {
                return transcript;
            }
            if (transcript.equals(lastSentenceText) || lastSentenceText.startsWith(transcript)) {
                return "";
            }
            if (transcript.startsWith(lastSentenceText)) {
                return transcript.substring(lastSentenceText.length()).trim();
            }
            int sharedPrefix = sharedPrefixLength(lastSentenceText, transcript);
            return transcript.substring(sharedPrefix).trim();
        }

        private String extractIncrementalModerationTarget(String transcript) {
            if (!sentenceHadPunishment) {
                return transcript;
            }
            if (lastModeratedText.isBlank()) {
                return transcript;
            }
            if (transcript.equals(lastModeratedText) || lastModeratedText.startsWith(transcript)) {
                return "";
            }
            if (transcript.startsWith(lastModeratedText)) {
                return transcript.substring(lastModeratedText.length()).trim();
            }
            int sharedPrefix = sharedPrefixLength(lastModeratedText, transcript);
            return transcript.substring(sharedPrefix).trim();
        }

        private int sharedPrefixLength(String left, String right) {
            int max = Math.min(left.length(), right.length());
            int index = 0;
            while (index < max && left.charAt(index) == right.charAt(index)) {
                index++;
            }
            return index;
        }

        private void resetSentenceTracking() {
            activeSentenceId = -1;
            lastSentenceText = "";
            lastModeratedText = "";
            sentenceHadPunishment = false;
            exceededLimitThisSentence = false;
        }
    }
}
