package com.example.swearguard;

public record TranscriptChunk(int sentenceId, boolean sentenceEnd, String text) {
}
