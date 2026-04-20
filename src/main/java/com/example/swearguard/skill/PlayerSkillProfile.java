package com.example.swearguard.skill;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class PlayerSkillProfile {
    private static final int KILLS_PER_SKILL = 15;
    private static final int MAX_RESPAWN_COUNT = 2;

    private final UUID playerId;
    private final Set<String> unlockedSkillIds;
    private final Map<String, Long> skillCooldowns;
    private final AtomicInteger killCount;
    private final AtomicInteger respawnCount;

    public PlayerSkillProfile(UUID playerId, List<String> unlockedSkillIds) {
        this.playerId = playerId;
        this.unlockedSkillIds = ConcurrentHashMap.newKeySet();
        if (unlockedSkillIds != null) {
            this.unlockedSkillIds.addAll(unlockedSkillIds);
        }
        this.skillCooldowns = new ConcurrentHashMap<>();
        this.killCount = new AtomicInteger(0);
        this.respawnCount = new AtomicInteger(0);
    }

    public UUID getPlayerId() {
        return playerId;
    }

    public Set<String> getUnlockedSkillIds() {
        return unlockedSkillIds;
    }

    public Map<String, Long> getCooldowns() {
        return skillCooldowns;
    }

    public int getKillCount() {
        return killCount.get();
    }

    public int getKillsUntilNextSkill() {
        return KILLS_PER_SKILL - (killCount.get() % KILLS_PER_SKILL);
    }

    public int getRespawnCount() {
        return respawnCount.get();
    }

    public int getRemainingRespawns() {
        return Math.max(0, MAX_RESPAWN_COUNT - respawnCount.get());
    }

    public boolean canRespawn() {
        return respawnCount.get() < MAX_RESPAWN_COUNT;
    }

    public void incrementRespawnCount() {
        respawnCount.incrementAndGet();
    }

    public void resetRespawnCount() {
        respawnCount.set(0);
    }

    public boolean hasSkill(String skillId) {
        return unlockedSkillIds.contains(skillId);
    }

    public void unlockSkill(String skillId) {
        unlockedSkillIds.add(skillId);
    }

    public void lockSkill(String skillId) {
        unlockedSkillIds.remove(skillId);
    }

    public boolean isOnCooldown(String skillId) {
        Long nextAvailableAt = skillCooldowns.get(skillId);
        if (nextAvailableAt == null) {
            return false;
        }
        if (System.currentTimeMillis() >= nextAvailableAt) {
            skillCooldowns.remove(skillId);
            return false;
        }
        return true;
    }

    public long getRemainingCooldown(String skillId) {
        Long nextAvailableAt = skillCooldowns.get(skillId);
        if (nextAvailableAt == null) {
            return 0;
        }
        long remaining = nextAvailableAt - System.currentTimeMillis();
        return Math.max(0, remaining);
    }

    public void startCooldown(String skillId, long cooldownMs) {
        skillCooldowns.put(skillId, System.currentTimeMillis() + cooldownMs);
    }

    public void clearCooldowns() {
        skillCooldowns.clear();
    }

    public int addKillAndCheck() {
        int newCount = killCount.incrementAndGet();
        if (newCount % KILLS_PER_SKILL == 0) {
            return KILLS_PER_SKILL;
        }
        return 0;
    }

    public void resetKillCount() {
        killCount.set(0);
    }
}
