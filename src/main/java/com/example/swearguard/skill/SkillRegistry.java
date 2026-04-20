package com.example.swearguard.skill;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SkillRegistry {
    private final Map<String, SkillDefinition> skills = new HashMap<>();

    public void register(SkillDefinition skill) {
        skills.put(skill.id(), skill);
    }

    public SkillDefinition get(String skillId) {
        return skills.get(skillId);
    }

    public SkillDefinition findByPhrase(String transcript) {
        if (transcript == null || transcript.isBlank()) {
            return null;
        }
        String normalized = transcript.trim().toLowerCase();
        SkillDefinition bestMatch = null;
        int bestIndex = -1;

        for (SkillDefinition skill : skills.values()) {
            for (String phrase : skill.activationPhrases()) {
                int idx = normalized.lastIndexOf(phrase.toLowerCase());
                if (idx > bestIndex) {
                    bestIndex = idx;
                    bestMatch = skill;
                }
            }
        }
        return bestMatch;
    }

    public List<SkillDefinition> getAll() {
        return Collections.unmodifiableList(skills.values().stream().toList());
    }

    public List<String> getDefaultUnlockedSkillIds() {
        return skills.values().stream()
            .filter(s -> s.params().getOrDefault("defaultUnlocked", false).equals(true))
            .map(SkillDefinition::id)
            .toList();
    }
}
