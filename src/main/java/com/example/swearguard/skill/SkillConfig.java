package com.example.swearguard.skill;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class SkillConfig {
    private final JavaPlugin plugin;
    private final SkillRegistry registry;

    public SkillConfig(JavaPlugin plugin, SkillRegistry registry) {
        this.plugin = plugin;
        this.registry = registry;
    }

    public void loadSkills() {
        plugin.getLogger().info("[SKILL DEBUG] loadSkills() called");
        Object skillsObj = plugin.getConfig().get("skills");
        plugin.getLogger().info("[SKILL DEBUG] skills from config: " + (skillsObj == null ? "null" : skillsObj.getClass().getName()));
        if (!(skillsObj instanceof ConfigurationSection skillsSection)) {
            plugin.getLogger().warning("[SKILL DEBUG] 'skills' is not a ConfigurationSection, type=" + (skillsObj == null ? "null" : skillsObj.getClass().getName()));
            return;
        }
        plugin.getLogger().info("[SKILL DEBUG] skills section keys: " + skillsSection.getKeys(false));

        for (String skillId : skillsSection.getKeys(false)) {
            plugin.getLogger().info("[SKILL DEBUG] Loading skill: " + skillId);
            ConfigurationSection skillData = skillsSection.getConfigurationSection(skillId);
            if (skillData == null) {
                plugin.getLogger().warning("[SKILL DEBUG] Skill data is null for: " + skillId);
                continue;
            }

            try {
                SkillDefinition skill = parseSkill(skillId, skillData);
                registry.register(skill);
                plugin.getLogger().info("[SKILL DEBUG] Registered skill: " + skillId);
            } catch (Exception e) {
                plugin.getLogger().warning("[SKILL DEBUG] Failed to parse skill '" + skillId + "': " + e.getMessage());
            }
        }
        plugin.getLogger().info("[SKILL DEBUG] loadSkills() complete, registry size: " + registry.getAll().size());
    }

    private SkillDefinition parseSkill(String skillId, ConfigurationSection skillData) {
        List<String> phrases = skillData.getStringList("phrases");

        long cooldownMs = parseTime(skillData.get("cooldown"));

        String effectStr = skillData.getString("effect", "NONE");
        SkillEffect effect = SkillEffect.valueOf(effectStr.toUpperCase());

        Map<String, Object> params = new java.util.HashMap<>();
        ConfigurationSection paramsSection = skillData.getConfigurationSection("params");
        if (paramsSection != null) {
            for (String key : paramsSection.getKeys(false)) {
                params.put(key, paramsSection.get(key));
            }
        }

        params.put("defaultUnlocked", skillData.getBoolean("default-unlocked", false));

        return new SkillDefinition(skillId, phrases, cooldownMs, effect, params);
    }

    private long parseTime(Object value) {
        if (value == null) {
            return 10000L; // 默认10秒
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        String str = value.toString().toLowerCase().trim();
        if (str.endsWith("s") || str.endsWith("sec")) {
            try {
                return Long.parseLong(str.substring(0, str.length() - 1)) * 1000;
            } catch (NumberFormatException ignored) {}
        }
        if (str.endsWith("m") || str.endsWith("min")) {
            try {
                return Long.parseLong(str.substring(0, str.length() - 1)) * 60 * 1000;
            } catch (NumberFormatException ignored) {}
        }
        try {
            return Long.parseLong(str);
        } catch (NumberFormatException ignored) {
            return 10000L;
        }
    }

    public List<String> getDefaultUnlockedSkillIds() {
        return registry.getDefaultUnlockedSkillIds();
    }
}
