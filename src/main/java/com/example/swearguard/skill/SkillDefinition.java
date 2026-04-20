package com.example.swearguard.skill;

import java.util.List;
import java.util.Map;

public record SkillDefinition(
    String id,
    List<String> activationPhrases,
    long cooldownMs,
    SkillEffect effect,
    Map<String, Object> params
) {
    public double getDoubleParam(String key, double defaultValue) {
        Object value = params.get(key);
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        return defaultValue;
    }

    public int getIntParam(String key, int defaultValue) {
        Object value = params.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        return defaultValue;
    }

    public boolean getBoolParam(String key, boolean defaultValue) {
        Object value = params.get(key);
        if (value instanceof Boolean bool) {
            return bool;
        }
        return defaultValue;
    }

    public String getStringParam(String key, String defaultValue) {
        Object value = params.get(key);
        if (value instanceof String str) {
            return str;
        }
        return defaultValue;
    }
}
