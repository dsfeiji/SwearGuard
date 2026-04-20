package com.example.swearguard;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

public final class TextEncodingUtil {
    private static final Charset GBK = Charset.forName("GBK");

    private TextEncodingUtil() {
    }

    public static String normalizeTranscript(String text) {
        if (text == null) {
            return "";
        }

        String trimmed = text.trim();
        if (trimmed.isBlank()) {
            return "";
        }

        String repaired = tryDecodeUtf8AsGbk(trimmed);
        if (isRecoverableUtf8GbkMojibake(trimmed, repaired) || looksMoreReadable(repaired, trimmed)) {
            return repaired;
        }
        return trimmed;
    }

    private static String tryDecodeUtf8AsGbk(String text) {
        try {
            return new String(text.getBytes(GBK), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return text;
        }
    }

    private static boolean looksMoreReadable(String candidate, String original) {
        if (candidate == null || candidate.isBlank() || candidate.equals(original)) {
            return false;
        }
        return readabilityScore(candidate) > readabilityScore(original);
    }

    private static boolean isRecoverableUtf8GbkMojibake(String original, String repaired) {
        if (repaired == null || repaired.isBlank() || repaired.equals(original)) {
            return false;
        }
        try {
            String roundTripped = new String(repaired.getBytes(StandardCharsets.UTF_8), GBK);
            return original.equals(roundTripped);
        } catch (Exception ignored) {
            return false;
        }
    }

    private static int readabilityScore(String text) {
        int score = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch >= 0x4E00 && ch <= 0x9FFF) {
                score += 2;
            } else if (ch == '\uFFFD' || ch == '?') {
                score -= 2;
            }
        }
        return score;
    }
}
