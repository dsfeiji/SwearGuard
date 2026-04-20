package com.example.swearguard;

import com.example.swearguard.skill.DeathStateManager;
import com.example.swearguard.skill.SkillActivationService;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class TranscriptModerationService {
    private static final int MASKED_PROFANITY_THRESHOLD = 2;
    private static final Set<String> PARTIAL_PROFANITY_HINTS = Set.of(
            "操",
            "草",
            "傻",
            "逼",
            "sb",
            "滚",
            "死",
            "废",
            "蠢",
            "智障"
    );

    private final JavaPlugin plugin;
    private final PluginConfig config;
    private final PunishmentService punishmentService;
    private final SkillActivationService skillActivationService;
    private DeathStateManager deathStateManager;
    private final Map<UUID, Long> profanityCooldowns = new ConcurrentHashMap<>();

    public TranscriptModerationService(JavaPlugin plugin, PluginConfig config, PunishmentService punishmentService, SkillActivationService skillActivationService) {
        this.plugin = plugin;
        this.config = config;
        this.punishmentService = punishmentService;
        this.skillActivationService = skillActivationService;
    }

    public void setDeathStateManager(DeathStateManager manager) {
        this.deathStateManager = manager;
    }

    public boolean handleTranscript(Player player, String transcript) {
        String effectiveTranscript = TextEncodingUtil.normalizeTranscript(transcript);
        if (effectiveTranscript.isBlank()) {
            plugin.getLogger().info("Transcript ignored for player=" + player.getName() + " because it was not readable.");
            return false;
        }

        plugin.getLogger().info("[语音识别] 玩家 " + player.getName() + " 说: " + effectiveTranscript);

        // Downed players can not self-revive or use skills.
        if (deathStateManager != null && deathStateManager.isInDeathState(player.getUniqueId())) {
            if (isRespawnPhrase(effectiveTranscript)) {
                player.sendMessage("§c你已倒地，不能自救。请等待队友对你使用复活技能。");
            }
            return true;
        }

        if (containsMaskedProfanity(effectiveTranscript)) {
            UUID playerId = player.getUniqueId();
            long now = System.currentTimeMillis();
            Long lastProfanityTime = profanityCooldowns.get(playerId);
            if (lastProfanityTime != null && now - lastProfanityTime < 2_000L) {
                plugin.getLogger().info("Profanity cooldown active for player=" + player.getName());
                return true;
            }
            profanityCooldowns.put(playerId, now);
            plugin.getLogger().info("Masked profanity matched for player=" + player.getName() + " transcript=" + effectiveTranscript);
            punishmentService.punishForTranscript(player, effectiveTranscript, "masked_profanity");
            return true;
        }

        String normalized = effectiveTranscript.toLowerCase(Locale.ROOT);
        List<String> forbiddenWords = config.getForbiddenWords();
        for (String word : forbiddenWords) {
            String candidate = word == null ? "" : word.toLowerCase(Locale.ROOT).trim();
            if (candidate.isEmpty()) {
                continue;
            }
            if (normalized.contains(candidate)) {
                plugin.getLogger().info("Profanity matched for player=" + player.getName() + " keyword=" + candidate + " transcript=" + effectiveTranscript);
                punishmentService.punishForTranscript(player, effectiveTranscript, candidate);
                return true;
            }
        }

        if (skillActivationService != null) {
            skillActivationService.tryActivateSkill(player, effectiveTranscript);
        }

        plugin.getLogger().info("Transcript clean for player=" + player.getName() + ": " + effectiveTranscript);
        return false;
    }

    private boolean isRespawnPhrase(String transcript) {
        String normalized = transcript.toLowerCase(Locale.ROOT).trim();
        return normalized.contains("\u590d\u6d3b")
                || normalized.contains("respawn")
                || normalized.contains("\u91cd\u751f");
    }

    private static boolean containsMaskedProfanity(String transcript) {
        int longestRun = 0;
        int currentRun = 0;
        int totalStars = 0;

        for (int i = 0; i < transcript.length(); i++) {
            char ch = transcript.charAt(i);
            if (ch == '*') {
                currentRun++;
                totalStars++;
                longestRun = Math.max(longestRun, currentRun);
            } else {
                currentRun = 0;
            }
        }

        if (longestRun >= MASKED_PROFANITY_THRESHOLD || containsMaskWrappedToken(transcript)) {
            return true;
        }

        if (totalStars >= 2) {
            String condensed = condenseMaskedTranscript(transcript).toLowerCase(Locale.ROOT);
            for (String hint : PARTIAL_PROFANITY_HINTS) {
                if (condensed.contains(hint)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean containsMaskWrappedToken(String transcript) {
        boolean sawMask = false;
        boolean sawReadableAfterMask = false;

        for (int i = 0; i < transcript.length(); i++) {
            char ch = transcript.charAt(i);
            if (ch == '*') {
                if (sawReadableAfterMask) {
                    return true;
                }
                sawMask = true;
                continue;
            }
            if (isReadableTokenCharacter(ch)) {
                if (sawMask) {
                    sawReadableAfterMask = true;
                }
                continue;
            }
            if (!Character.isWhitespace(ch)) {
                sawMask = false;
                sawReadableAfterMask = false;
            }
        }
        return false;
    }

    private static String condenseMaskedTranscript(String transcript) {
        StringBuilder builder = new StringBuilder(transcript.length());
        for (int i = 0; i < transcript.length(); i++) {
            char ch = transcript.charAt(i);
            if (Character.isWhitespace(ch) || isIgnorablePunctuation(ch)) {
                continue;
            }
            builder.append(ch);
        }
        return builder.toString();
    }

    private static boolean isReadableTokenCharacter(char ch) {
        return Character.isLetterOrDigit(ch) || isCjkCharacter(ch);
    }

    private static boolean isCjkCharacter(char ch) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(ch);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS;
    }

    private static boolean isIgnorablePunctuation(char ch) {
        return switch (Character.getType(ch)) {
            case Character.CONNECTOR_PUNCTUATION,
                    Character.DASH_PUNCTUATION,
                    Character.START_PUNCTUATION,
                    Character.END_PUNCTUATION,
                    Character.OTHER_PUNCTUATION,
                    Character.INITIAL_QUOTE_PUNCTUATION,
                    Character.FINAL_QUOTE_PUNCTUATION -> true;
            default -> false;
        };
    }
}
