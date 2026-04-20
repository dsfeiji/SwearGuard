package com.example.swearguard;

import com.example.swearguard.skill.DeathStateManager;
import org.bukkit.GameMode;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class PunishmentService {
    private final JavaPlugin plugin;
    private final PluginConfig config;
    private final Map<UUID, Integer> punishmentCounts = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastVoicePunishTimes = new ConcurrentHashMap<>();
    private DeathStateManager deathStateManager;

    public PunishmentService(JavaPlugin plugin, PluginConfig config) {
        this.plugin = plugin;
        this.config = config;
    }

    public int punishForTest(Player player) {
        return applyPunishment(player, "manual_test");
    }

    public boolean punishForVoiceActivity(Player player) {
        UUID playerId = player.getUniqueId();
        long now = System.currentTimeMillis();
        long cooldown = config.getVoicePunishmentCooldownMs();
        long lastPunishTime = lastVoicePunishTimes.getOrDefault(playerId, 0L);
        if (now - lastPunishTime < cooldown) {
            return false;
        }

        lastVoicePunishTimes.put(playerId, now);
        applyPunishment(player, "voice_activity");
        return true;
    }

    public int punishForTranscript(Player player, String transcript, String matchedKeyword) {
        return applyPunishment(player, "transcript_match[" + matchedKeyword + "] text=" + transcript);
    }

    public void resetPlayerState(UUID playerId) {
        lastVoicePunishTimes.remove(playerId);
    }

    public void setDeathStateManager(DeathStateManager deathStateManager) {
        this.deathStateManager = deathStateManager;
    }

    private int applyPunishment(Player player, String reason) {
        int newCount = punishmentCounts.merge(player.getUniqueId(), 1, Integer::sum);
        double damage = config.getPunishmentDamage();

        double beforeHealth = player.getHealth();
        boolean lethalConvertedToDowned = false;
        if (player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR) {
            double afterHealth = Math.max(0.0D, beforeHealth - damage);
            boolean wouldBeLethal = afterHealth <= 0.0D;
            if (wouldBeLethal && deathStateManager != null) {
                lethalConvertedToDowned = deathStateManager.enterDownedState(player, player.getLocation());
                if (!lethalConvertedToDowned) {
                    player.setHealth(0.0D);
                }
            } else {
                player.setHealth(afterHealth);
            }

            Vector knockback = player.getLocation().getDirection().multiply(-0.35D);
            knockback.setY(Math.max(0.1D, player.getVelocity().getY()));
            player.setVelocity(player.getVelocity().add(knockback));
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_HURT, 1.0F, 1.0F);
        }

        player.sendMessage("检测到违规发言，执行处罚。第 " + newCount + " 次，扣血 " + damage + " 点。");
        plugin.getLogger().info(
                "Punishment applied to player=" + player.getName()
                        + " count=" + newCount
                        + " damage=" + damage
                        + " healthBefore=" + beforeHealth
                        + " healthAfter=" + player.getHealth()
                        + " lethalConvertedToDowned=" + lethalConvertedToDowned
                        + " reason=" + reason
        );
        return newCount;
    }
}
