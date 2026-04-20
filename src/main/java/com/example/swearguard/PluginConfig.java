package com.example.swearguard;

import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

public final class PluginConfig {
    private final JavaPlugin plugin;
    private final Path runtimePropertiesPath;

    private volatile Properties runtimeProperties;
    private volatile long runtimePropertiesLastLoadedAt;

    public PluginConfig(JavaPlugin plugin) {
        this.plugin = plugin;
        this.runtimePropertiesPath = plugin.getDataFolder().toPath().resolve("tingwu.properties");
    }

    public double getPunishmentDamage() {
        return plugin.getConfig().getDouble("punishment.damage", 8.0D);
    }

    public long getVoicePunishmentCooldownMs() {
        return plugin.getConfig().getLong("punishment.voice-activity-cooldown-ms", 1_000L);
    }

    public boolean isPunishOnAnyVoiceActivity() {
        return plugin.getConfig().getBoolean("punishment.punish-on-any-voice-activity", false);
    }

    public List<String> getForbiddenWords() {
        return plugin.getConfig().getStringList("moderation.forbidden-words");
    }

    public String resolveTingwuApiKey() {
        return readSecret("TINGWU_API_KEY", "tingwu.api.key", "tingwuApiKey", "tingwu.api-key");
    }

    public String resolveTingwuAppId() {
        return readSecret("TINGWU_APP_ID", "tingwu.app.id", "tingwuAppId", "tingwu.app-id");
    }

    public String resolveTingwuModel() {
        String model = readSecret("TINGWU_MODEL", "tingwu.model", "tingwuModel", "tingwu.model");
        return model == null || model.isBlank() ? "tingwu-meeting-realtime" : model;
    }

    private String readSecret(String envName, String systemProperty, String runtimeKey, String configPath) {
        String envValue = System.getenv(envName);
        if (envValue != null && !envValue.isBlank()) {
            return envValue.trim();
        }

        String systemValue = System.getProperty(systemProperty);
        if (systemValue != null && !systemValue.isBlank()) {
            return systemValue.trim();
        }

        String runtimeValue = readRuntimeProperty(runtimeKey);
        if (runtimeValue != null && !runtimeValue.isBlank()) {
            return runtimeValue.trim();
        }

        String configValue = plugin.getConfig().getString(configPath);
        if (configValue != null && !configValue.isBlank()) {
            return configValue.trim();
        }
        return null;
    }

    private String readRuntimeProperty(String key) {
        try {
            long now = System.currentTimeMillis();
            Properties properties = runtimeProperties;
            if (properties == null || now - runtimePropertiesLastLoadedAt > 5_000L) {
                Properties loaded = new Properties();
                if (Files.exists(runtimePropertiesPath)) {
                    try (InputStream stream = Files.newInputStream(runtimePropertiesPath)) {
                        loaded.load(stream);
                    }
                }
                runtimeProperties = loaded;
                runtimePropertiesLastLoadedAt = now;
                properties = loaded;
            }

            String value = properties.getProperty(key);
            return value == null || value.isBlank() ? null : value.trim();
        } catch (IOException exception) {
            plugin.getLogger().warning("Failed to read Tingwu runtime properties from " + runtimePropertiesPath + ": " + exception.getMessage());
            return null;
        }
    }
}
