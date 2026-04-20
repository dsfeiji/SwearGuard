package com.example.swearguard;

import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.events.PlayerConnectedEvent;
import de.maxhenkel.voicechat.api.events.PlayerDisconnectedEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class SwearGuardVoicechatPlugin implements VoicechatPlugin {
    private static final long SPEAKING_LOG_INTERVAL_MS = 1_500L;

    private final SwearGuardPlugin plugin;
    private final PluginConfig config;
    private final PunishmentService punishmentService;
    private final TranscriptModerationService transcriptModerationService;
    private final Map<UUID, Long> lastSpeakingLogTimes = new ConcurrentHashMap<>();

    private volatile VoiceTranscriptionService transcriptionService;
    private volatile Object voicechatApiInstance;

    public SwearGuardVoicechatPlugin(
            SwearGuardPlugin plugin,
            PluginConfig config,
            PunishmentService punishmentService,
            TranscriptModerationService transcriptModerationService
    ) {
        this.plugin = plugin;
        this.config = config;
        this.punishmentService = punishmentService;
        this.transcriptModerationService = transcriptModerationService;
    }

    @Override
    public String getPluginId() {
        return "swearguard";
    }

    @Override
    public void initialize(VoicechatApi api) {
        // This method uses the bundled API - for reflection-based approach, use initializeApi instead
        // This is kept for compatibility but will fail with classloader issues in production
        plugin.getLogger().warning("initialize(VoicechatApi) called - use initializeApi for classloader-safe initialization");
        throw new UnsupportedOperationException("Use initializeApi instead");
    }

    // Called from proxy with voicechat's API object
    public void initializeApi(Object api, Class<?> voicechatApiClass) throws Exception {
        // Get the transcription service and initialize it with voicechat API directly
        if (transcriptionService == null) {
            transcriptionService = new VoiceTranscriptionService(plugin, api, voicechatApiClass, config, transcriptModerationService);
        }
        voicechatApiInstance = api;
        plugin.getLogger().info("Voice chat API initialized via proxy");
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        plugin.getLogger().info("Registering voice chat events...");
        registration.registerEvent(PlayerConnectedEvent.class, this::onPlayerConnected);
        registration.registerEvent(PlayerDisconnectedEvent.class, this::onPlayerDisconnected);
        registration.registerEvent(MicrophonePacketEvent.class, this::onMicrophonePacket);
        plugin.getLogger().info("Voice chat events registered successfully");
    }

    // Called from proxy with voicechat's EventRegistration object
    public void registerEventsHandler(Object registrationObj, Class<?> eventRegistrationClass, Class<?> playerConnectedEventClass, Class<?> playerDisconnectedEventClass, Class<?> microphonePacketEventClass, ClassLoader voicechatClassLoader) throws Exception {
        plugin.getLogger().info("Registering voice chat events via proxy...");

        // Get the registerEvent method from voicechat's EventRegistration
        java.lang.reflect.Method registerEventMethod = eventRegistrationClass.getMethod("registerEvent", Class.class, java.util.function.Consumer.class);

        // Register PlayerConnectedEvent
        java.util.function.Consumer<?> playerConnectedHandler = event -> {
            try {
                Object connection = playerConnectedEventClass.getMethod("getConnection").invoke(event);
                handlePlayerConnected(connection, voicechatClassLoader);
            } catch (Exception e) {
                plugin.getLogger().warning("Error handling PlayerConnectedEvent: " + e.getMessage());
            }
        };
        registerEventMethod.invoke(registrationObj, playerConnectedEventClass, playerConnectedHandler);

        // Register PlayerDisconnectedEvent
        java.util.function.Consumer<?> playerDisconnectedHandler = event -> {
            try {
                UUID playerUuid = (UUID) playerDisconnectedEventClass.getMethod("getPlayerUuid").invoke(event);
                handlePlayerDisconnected(playerUuid);
            } catch (Exception e) {
                plugin.getLogger().warning("Error handling PlayerDisconnectedEvent: " + e.getMessage());
            }
        };
        registerEventMethod.invoke(registrationObj, playerDisconnectedEventClass, playerDisconnectedHandler);

        // Register MicrophonePacketEvent
        java.util.function.Consumer<?> microphonePacketHandler = event -> {
            try {
                handleMicrophonePacket(event, voicechatClassLoader);
            } catch (Exception e) {
                plugin.getLogger().warning("Error handling MicrophonePacketEvent: " + e.getMessage());
            }
        };
        registerEventMethod.invoke(registrationObj, microphonePacketEventClass, microphonePacketHandler);

        plugin.getLogger().info("Voice chat events registered via proxy");
    }

    private void handlePlayerConnected(Object connection, ClassLoader voicechatClassLoader) {
        try {
            // Get the player from connection using reflection
            Class<?> voicechatConnectionClass = voicechatClassLoader.loadClass("de.maxhenkel.voicechat.api.VoicechatConnection");
            Class<?> voicechatPlayerClass = voicechatClassLoader.loadClass("de.maxhenkel.voicechat.api.Player");
            Object player = voicechatConnectionClass.getMethod("getPlayer").invoke(connection);
            Object bukkitPlayer = voicechatPlayerClass.getMethod("getPlayer").invoke(player);
            if (bukkitPlayer instanceof Player) {
                plugin.getLogger().info("Voice chat connected for player=" + ((Player)bukkitPlayer).getName());
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Error in handlePlayerConnected: " + e.getMessage());
        }
    }

    private void handlePlayerDisconnected(UUID playerUuid) {
        VoiceTranscriptionService service = transcriptionService;
        if (service != null) {
            service.clearPlayer(playerUuid);
        }
    }

    private void handleMicrophonePacket(Object event, ClassLoader voicechatClassLoader) {
        try {
            // Extract data from voicechat's MicrophonePacketEvent using reflection
            Class<?> microphonePacketEventClass = voicechatClassLoader.loadClass("de.maxhenkel.voicechat.api.events.MicrophonePacketEvent");
            Class<?> microphonePacketClass = voicechatClassLoader.loadClass("de.maxhenkel.voicechat.api.packets.MicrophonePacket");
            Class<?> voicechatConnectionClass = voicechatClassLoader.loadClass("de.maxhenkel.voicechat.api.VoicechatConnection");
            Class<?> voicechatPlayerClass = voicechatClassLoader.loadClass("de.maxhenkel.voicechat.api.Player");

            Object packet = microphonePacketEventClass.getMethod("getPacket").invoke(event);
            Object connection = microphonePacketEventClass.getMethod("getSenderConnection").invoke(event);

            if (packet == null || connection == null) {
                return;
            }

            // getOpusEncodedData is on MicrophonePacket, not OpusPacket
            byte[] opusData = (byte[]) microphonePacketClass.getMethod("getOpusEncodedData").invoke(packet);
            Object player = voicechatConnectionClass.getMethod("getPlayer").invoke(connection);
            Object bukkitPlayer = voicechatPlayerClass.getMethod("getPlayer").invoke(player);

            if (!(bukkitPlayer instanceof Player BukkitPlayer)) {
                return;
            }

            UUID playerId = BukkitPlayer.getUniqueId();
            long now = System.currentTimeMillis();
            long lastLogTime = lastSpeakingLogTimes.getOrDefault(playerId, 0L);

            if (now - lastLogTime >= SPEAKING_LOG_INTERVAL_MS) {
                lastSpeakingLogTimes.put(playerId, now);
                plugin.getLogger().info("Voice activity detected from player=" + BukkitPlayer.getName() + " (packet size: " + (opusData != null ? opusData.length : 0) + " bytes)");
            }

            VoiceTranscriptionService service = transcriptionService;
            if (service != null && opusData != null) {
                service.acceptVoicePacket(playerId, BukkitPlayer.getName(), opusData);
            } else {
                plugin.getLogger().warning("TranscriptionService is null or opusData is null! Voice packet not processed.");
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Error in handleMicrophonePacket: " + e.getClass().getName() + ": " + e.getMessage());
            e.printStackTrace();
        }
    }

    public void resetPlayerSession(UUID playerId) {
        VoiceTranscriptionService service = transcriptionService;
        if (service != null) {
            service.clearPlayer(playerId);
        }
    }

    public void shutdown() {
        VoiceTranscriptionService service = transcriptionService;
        if (service != null) {
            service.shutdown();
        }
    }

    private void onPlayerConnected(PlayerConnectedEvent event) {
        VoicechatConnection connection = event.getConnection();
        if (connection == null) {
            return;
        }

        Player player = asBukkitPlayer(connection);
        if (player != null) {
            plugin.getLogger().info("Voice chat connected for player=" + player.getName());
        }
    }

    private void onPlayerDisconnected(PlayerDisconnectedEvent event) {
        VoiceTranscriptionService service = transcriptionService;
        if (service != null) {
            service.clearPlayer(event.getPlayerUuid());
        }
    }

    private void onMicrophonePacket(MicrophonePacketEvent event) {
        VoicechatConnection connection = event.getSenderConnection();
        if (connection == null) {
            return;
        }

        Player player = asBukkitPlayer(connection);
        if (player == null) {
            return;
        }

        UUID playerId = player.getUniqueId();
        long now = System.currentTimeMillis();
        long lastLogTime = lastSpeakingLogTimes.getOrDefault(playerId, 0L);

        // Debug: log every 10th voice packet to see if we're receiving anything
        if (now - lastLogTime >= SPEAKING_LOG_INTERVAL_MS) {
            lastSpeakingLogTimes.put(playerId, now);
            plugin.getLogger().info("Voice activity detected from player=" + player.getName() + " (packet size: " + (event.getPacket().getOpusEncodedData() != null ? event.getPacket().getOpusEncodedData().length : 0) + " bytes)");
        }

        VoiceTranscriptionService service = transcriptionService;
        if (service != null) {
            service.acceptVoicePacket(playerId, player.getName(), event.getPacket().getOpusEncodedData());
        } else {
            plugin.getLogger().warning("TranscriptionService is null! Voice packet not processed.");
        }

        if (config.isPunishOnAnyVoiceActivity()) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                Player current = Bukkit.getPlayer(playerId);
                if (current != null && punishmentService.punishForVoiceActivity(current)) {
                    plugin.getLogger().info("Voice activity punishment applied to player=" + current.getName());
                }
            });
        }
    }

    private Player asBukkitPlayer(VoicechatConnection connection) {
        Object rawPlayer = connection.getPlayer().getPlayer();
        return rawPlayer instanceof Player player ? player : null;
    }
}
