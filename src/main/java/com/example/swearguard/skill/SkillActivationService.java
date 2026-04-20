package com.example.swearguard.skill;

import com.example.swearguard.TextEncodingUtil;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class SkillActivationService {
    private static final int SKILL_TRIGGER_MAX_TRAILING_CHARS = 2;
    private static final int SKILL_TRIGGER_MAX_PREFIX_CHARS = 8;
    private static final long SKILL_SAME_CLAUSE_SUPPRESS_MS = 15_000L;

    private final JavaPlugin plugin;
    private final SkillRegistry skillRegistry;
    private final SkillEffectHandler effectHandler;
    private final Map<UUID, PlayerSkillProfile> profiles = new ConcurrentHashMap<>();
    private final Map<UUID, RecentSkillTrigger> recentSkillTriggers = new ConcurrentHashMap<>();
    private final Random random = new Random();

    public SkillActivationService(JavaPlugin plugin, SkillRegistry skillRegistry, SkillEffectHandler effectHandler) {
        this.plugin = plugin;
        this.skillRegistry = skillRegistry;
        this.effectHandler = effectHandler;
    }

    public void loadDefaultSkills(List<String> defaultSkillIds) {
        for (String skillId : defaultSkillIds) {
            SkillDefinition skill = skillRegistry.get(skillId);
            if (skill != null) {
                plugin.getLogger().info("Registered default skill: " + skillId);
            }
        }
    }

    public PlayerSkillProfile getOrCreateProfile(UUID playerId) {
        return profiles.computeIfAbsent(playerId, id -> {
            List<String> defaultSkills = skillRegistry.getDefaultUnlockedSkillIds();
            return new PlayerSkillProfile(id, defaultSkills);
        });
    }

    public void resetRespawnCount(UUID playerId) {
        PlayerSkillProfile profile = profiles.get(playerId);
        if (profile != null) {
            profile.resetRespawnCount();
        }
    }

    public boolean tryActivateSkill(Player player, String transcript) {
        if (transcript == null || transcript.isBlank()) {
            return false;
        }

        PlayerSkillProfile profile = getOrCreateProfile(player.getUniqueId());

        SkillMatch match = findSkillMatch(transcript);
        if (match == null || match.skill() == null) {
            plugin.getLogger().info("[SKILL DEBUG] No skill matched transcript: " + transcript);
            plugin.getLogger().info("[SKILL DEBUG] Available skills: " + skillRegistry.getAll().stream().map(SkillDefinition::id).toList());
            plugin.getLogger().info("[SKILL DEBUG] Default unlocked: " + skillRegistry.getDefaultUnlockedSkillIds());
            return false;
        }

        SkillDefinition matchedSkill = match.skill();
        String skillId = matchedSkill.id();
        plugin.getLogger().info("[SKILL DEBUG] Matched skill: " + skillId + " for transcript: " + transcript);

        if (isDuplicateClauseTrigger(player.getUniqueId(), skillId, match.clauseKey())) {
            plugin.getLogger().info("[SKILL DEBUG] Suppressed duplicated skill trigger: player=" + player.getName()
                    + " skill=" + skillId + " clause=" + match.clauseKey());
            return false;
        }

        if (!profile.hasSkill(skillId)) {
            plugin.getLogger().info("[SKILL DEBUG] Skill " + skillId + " not unlocked for player " + player.getName());
            return false;
        }

        plugin.getLogger().info("[SKILL DEBUG] Skill " + skillId + " is unlocked, cooldown check...");

        if (profile.isOnCooldown(skillId)) {
            long remainingSeconds = (profile.getRemainingCooldown(skillId) + 999) / 1000;
            player.sendMessage("[技能] " + matchedSkill.activationPhrases().get(0) + " 冷却中，还需 " + remainingSeconds + " 秒");
            return false;
        }

        boolean success = effectHandler.execute(player, matchedSkill);
        if (success) {
            profile.startCooldown(skillId, matchedSkill.cooldownMs());
            rememberClauseTrigger(player.getUniqueId(), skillId, match.clauseKey());
            long cooldownSeconds = (matchedSkill.cooldownMs() + 999) / 1000;
            player.sendMessage("[技能] " + getSkillDisplayName(matchedSkill) + " 释放成功，冷却 " + cooldownSeconds + " 秒");
            plugin.getLogger().info("Skill activated: player=" + player.getName() + " skill=" + skillId);
            return true;
        }

        plugin.getLogger().warning("[SKILL DEBUG] Skill " + skillId + " execution failed");
        return false;
    }

    public SkillDefinition findMatchedSkill(String transcript) {
        SkillMatch match = findSkillMatch(transcript);
        return match == null ? null : match.skill();
    }

    private SkillMatch findSkillMatch(String transcript) {
        if (transcript == null || transcript.isBlank()) {
            return null;
        }

        String normalized = TextEncodingUtil.normalizeTranscript(transcript);
        if (normalized.isBlank()) {
            return null;
        }

        String latestClause = sanitizeClause(extractLatestClause(normalized).toLowerCase(Locale.ROOT).trim());
        if (latestClause.isBlank()) {
            return null;
        }

        SkillDefinition bestMatch = null;
        int bestIndex = -1;
        int bestPhraseLength = -1;

        for (SkillDefinition skill : skillRegistry.getAll()) {
            for (String phrase : skill.activationPhrases()) {
                if (phrase == null || phrase.isBlank()) {
                    continue;
                }

                String normalizedPhrase = phrase.toLowerCase(Locale.ROOT).trim();
                int idx = latestClause.lastIndexOf(normalizedPhrase);
                if (idx < 0) {
                    continue;
                }

                int trailingChars = latestClause.length() - (idx + normalizedPhrase.length());
                if (trailingChars > SKILL_TRIGGER_MAX_TRAILING_CHARS) {
                    continue;
                }
                if (idx > SKILL_TRIGGER_MAX_PREFIX_CHARS) {
                    continue;
                }

                if (idx > bestIndex || (idx == bestIndex && normalizedPhrase.length() > bestPhraseLength)) {
                    bestIndex = idx;
                    bestPhraseLength = normalizedPhrase.length();
                    bestMatch = skill;
                }
            }
        }

        if (bestMatch == null) {
            return null;
        }
        return new SkillMatch(bestMatch, toClauseKey(latestClause));
    }

    private String extractLatestClause(String transcript) {
        int split = -1;
        for (int i = transcript.length() - 1; i >= 0; i--) {
            char c = transcript.charAt(i);
            if (isSentenceBoundary(c)) {
                split = i;
                break;
            }
        }
        if (split >= 0 && split + 1 < transcript.length()) {
            return transcript.substring(split + 1);
        }
        return transcript;
    }

    private boolean isSentenceBoundary(char c) {
        return c == '\u3002'
                || c == '\uff01'
                || c == '\uff1f'
                || c == '!'
                || c == '?'
                || c == ';'
                || c == '\uff1b'
                || c == ','
                || c == '\uff0c'
                || c == '\n';
    }

    private String sanitizeClause(String clause) {
        if (clause == null || clause.isBlank()) {
            return "";
        }
        int end = clause.length();
        while (end > 0 && isTrailingNoiseChar(clause.charAt(end - 1))) {
            end--;
        }
        return clause.substring(0, end).trim();
    }

    private boolean isTrailingNoiseChar(char c) {
        return Character.isWhitespace(c)
                || c == '\u3002'
                || c == '\uff01'
                || c == '\uff1f'
                || c == '!'
                || c == '?'
                || c == ';'
                || c == '\uff1b'
                || c == ','
                || c == '\uff0c';
    }

    private String toClauseKey(String clause) {
        StringBuilder builder = new StringBuilder(clause.length());
        for (int i = 0; i < clause.length(); i++) {
            char c = clause.charAt(i);
            if (Character.isWhitespace(c) || isTrailingNoiseChar(c)) {
                continue;
            }
            builder.append(c);
        }
        return builder.toString();
    }

    private boolean isDuplicateClauseTrigger(UUID playerId, String skillId, String clauseKey) {
        if (clauseKey == null || clauseKey.isBlank()) {
            return false;
        }
        RecentSkillTrigger recent = recentSkillTriggers.get(playerId);
        if (recent == null) {
            return false;
        }
        if (!recent.skillId().equals(skillId) || !recent.clauseKey().equals(clauseKey)) {
            return false;
        }
        return System.currentTimeMillis() - recent.triggeredAtMs() <= SKILL_SAME_CLAUSE_SUPPRESS_MS;
    }

    private void rememberClauseTrigger(UUID playerId, String skillId, String clauseKey) {
        if (clauseKey == null || clauseKey.isBlank()) {
            return;
        }
        recentSkillTriggers.put(playerId, new RecentSkillTrigger(skillId, clauseKey, System.currentTimeMillis()));
    }

    private String getSkillDisplayName(SkillDefinition skill) {
        return skill.activationPhrases().isEmpty() ? skill.id() : skill.activationPhrases().get(0);
    }

    public void resetPlayerProfile(UUID playerId) {
        PlayerSkillProfile profile = profiles.remove(playerId);
        recentSkillTriggers.remove(playerId);
        if (profile != null) {
            profile.clearCooldowns();
        }
    }

    public boolean unlockSkill(Player player, String skillId) {
        SkillDefinition skill = skillRegistry.get(skillId);
        if (skill == null) {
            return false;
        }

        PlayerSkillProfile profile = getOrCreateProfile(player.getUniqueId());
        if (profile.hasSkill(skillId)) {
            return false;
        }

        profile.unlockSkill(skillId);
        player.sendMessage("[技能] 解锁新技能：" + getSkillDisplayName(skill));
        return true;
    }

    public boolean lockSkill(Player player, String skillId) {
        PlayerSkillProfile profile = profiles.get(player.getUniqueId());
        if (profile == null || !profile.hasSkill(skillId)) {
            return false;
        }

        profile.lockSkill(skillId);
        return true;
    }

    public List<String> getUnlockedSkills(Player player) {
        PlayerSkillProfile profile = profiles.get(player.getUniqueId());
        if (profile == null) {
            return skillRegistry.getDefaultUnlockedSkillIds();
        }
        return profile.getUnlockedSkillIds().stream().toList();
    }

    public Map<String, Long> getCooldowns(Player player) {
        PlayerSkillProfile profile = profiles.get(player.getUniqueId());
        if (profile == null) {
            return Map.of();
        }
        return Map.copyOf(profile.getCooldowns());
    }

    public void onPlayerKill(Player player) {
        PlayerSkillProfile profile = getOrCreateProfile(player.getUniqueId());
        int milestone = profile.addKillAndCheck();

        if (milestone > 0) {
            String unlockedSkillId = unlockRandomSkill(player);
            if (unlockedSkillId != null) {
                player.sendMessage("§a[击杀奖励] 已击杀 " + milestone + " 个敌对生物！");
                player.sendMessage("§6[击杀奖励] 随机解锁新技能：" + unlockedSkillId);
            }
        } else {
            int progress = profile.getKillsUntilNextSkill();
            if (progress <= 10) {
                player.sendMessage("§7[击杀进度] 再击杀 " + progress + " 个敌对生物可解锁新技能");
            }
        }
    }

    private String unlockRandomSkill(Player player) {
        PlayerSkillProfile profile = getOrCreateProfile(player.getUniqueId());

        List<String> lockedSkills = new ArrayList<>();
        for (SkillDefinition skill : skillRegistry.getAll()) {
            if (!profile.hasSkill(skill.id())) {
                lockedSkills.add(skill.id());
            }
        }

        if (lockedSkills.isEmpty()) {
            player.sendMessage("§e[击杀奖励] 没有可解锁的新技能了！（已达全技能）");
            return null;
        }

        String selectedId = lockedSkills.get(random.nextInt(lockedSkills.size()));
        profile.unlockSkill(selectedId);

        SkillDefinition skill = skillRegistry.get(selectedId);
        String skillName = skill != null ? getSkillDisplayName(skill) : selectedId;
        player.sendMessage("§a[技能解锁] " + skillName);

        return skillName;
    }

    public int getKillProgress(Player player) {
        PlayerSkillProfile profile = profiles.get(player.getUniqueId());
        if (profile == null) {
            return 0;
        }
        return profile.getKillCount();
    }

    public int getKillsUntilNextSkill(Player player) {
        PlayerSkillProfile profile = profiles.get(player.getUniqueId());
        if (profile == null) {
            return 15;
        }
        return profile.getKillsUntilNextSkill();
    }

    private record SkillMatch(SkillDefinition skill, String clauseKey) {}

    private record RecentSkillTrigger(String skillId, String clauseKey, long triggeredAtMs) {}
}
