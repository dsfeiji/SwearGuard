package com.example.swearguard;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

public final class AliyunTingwuTaskClient {
    private static final String CREATE_TASK_URL = "https://dashscope.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation";
    private static final String DEFAULT_TRANSCRIPTION_MODEL = "cn";
    private static final Gson GSON = new Gson();

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public String createRealtimeMeetingTask(String apiKey, String appId) throws IOException, InterruptedException {
        JsonObject requestBody = new JsonObject();
        requestBody.addProperty("model", "tingwu-meeting");

        JsonObject input = new JsonObject();
        input.addProperty("task", "createTask");
        input.addProperty("appId", appId);
        input.addProperty("type", "realtime");
        input.addProperty("format", "pcm");
        input.addProperty("sampleRate", 16_000);
        requestBody.add("input", input);

        JsonObject parameters = new JsonObject();
        JsonObject transcription = new JsonObject();
        transcription.addProperty("model", DEFAULT_TRANSCRIPTION_MODEL);
        parameters.add("transcription", transcription);
        requestBody.add("parameters", parameters);

        HttpRequest request = HttpRequest.newBuilder(URI.create(CREATE_TASK_URL))
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(requestBody)))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("CreateTask request failed: HTTP " + response.statusCode() + " body=" + response.body());
        }

        JsonObject json = GSON.fromJson(response.body(), JsonObject.class);
        JsonObject output = json != null ? json.getAsJsonObject("output") : null;
        if (output == null || !output.has("dataId")) {
            String code = json != null && json.has("code") ? json.get("code").getAsString() : "Unknown";
            String message = json != null && json.has("message") ? json.get("message").getAsString() : "Missing output.dataId";
            throw new IOException("CreateTask did not return dataId: " + code + " " + message + " body=" + response.body());
        }

        return output.get("dataId").getAsString();
    }
}
