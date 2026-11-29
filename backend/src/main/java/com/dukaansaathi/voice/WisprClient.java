package com.dukaansaathi.voice;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Wispr Flow speech-to-text (https://api-docs.wisprflow.ai/rest_api_transcribe). The audio goes as base64 16 kHz WAV in a JSON
 * body to POST {base-url}/api with "Authorization: Bearer <key>". The key is read from the private settings (wispr.api-key in
 * backend/config/local.properties, or the WISPR_API_KEY environment variable) and never leaves the server.
 */
@Component
public class WisprClient {
    private static final Logger log = LoggerFactory.getLogger(WisprClient.class);
    /** Wispr accepts at most 25 MB (or 6 minutes) of audio per request. */
    private static final int MAX_BYTES = 25 * 1024 * 1024;

    private final RestClient http;
    private final String apiKey;
    private final String defaultLanguage;

    public WisprClient(@Value("${wispr.api-key:}") String apiKey,
                       @Value("${wispr.base-url:https://platform-api.wisprflow.ai/api/v1/dash}") String baseUrl,
                       @Value("${wispr.language:}") String defaultLanguage) {
        this.apiKey = apiKey.trim();
        this.defaultLanguage = defaultLanguage.trim();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(30));
        this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    public boolean configured() {
        return !apiKey.isEmpty();
    }

    /** Wispr only takes WAV; other uploads (mp3, m4a, webm...) are left to Gnani. */
    public boolean canRead(String fileName) {
        return fileName != null && fileName.toLowerCase(Locale.ROOT).endsWith(".wav");
    }

    /**
     * What the audio (16 kHz WAV) says. "" if nothing was heard. boost is the shop's words (product and customer names, command
     * words); they go into Wispr's dictionary so they are spelled the shop's way. language is what the person chose ("pa-IN"), or
     * null for the default.
     */
    public String transcribe(byte[] audio, List<String> boost, String language) {
        if (!configured()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The voice service is not set up");
        if (audio.length > MAX_BYTES) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "That recording is too long for the voice service");
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("audio", Base64.getEncoder().encodeToString(audio));
        String iso = isoLanguage(language);
        if (iso != null) request.put("language", List.of(iso)); // one language forces it; none means Wispr detects it
        request.put("context", Map.of("app", Map.of("type", "other"), "dictionary_context", boost));
        try {
            JsonNode reply;
            try {
                reply = listen(request);
            } catch (RestClientResponseException e) {
                if (e.getStatusCode().value() < 500) throw e;
                log.warn("Wispr answered {}: trying once more", e.getStatusCode().value()); // a passing hiccup on their side
                reply = listen(request);
            }
            return reply == null ? "" : reply.path("text").asText("").trim();
        } catch (RestClientResponseException e) {
            // Logged with the status only: the request holds the key and the shopkeeper's audio
            int status = e.getStatusCode().value();
            log.warn("Wispr speech-to-text answered {}", status);
            if (status == 429) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "The voice service is busy. Try again in a moment");
            if (status == 400 || status == 413) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The voice service could not read that audio");
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The voice service is not working right now");
        } catch (ResourceAccessException e) {
            log.warn("Wispr could not be reached: {}", e.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "The voice service did not answer in time");
        }
    }

    private JsonNode listen(Map<String, Object> request) {
        return http.post().uri("/api").header("Authorization", "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON).body(request).retrieve().body(JsonNode.class);
    }

    /** Wispr takes two-letter codes ("hi"). "indic-auto", or nothing chosen and no default set, lets Wispr work it out. */
    private String isoLanguage(String language) {
        String chosen = language == null || language.isBlank() || language.equals("indic-auto") ? defaultLanguage : language;
        if (chosen.isEmpty()) return null;
        return chosen.split("[-_]")[0].toLowerCase(Locale.ROOT);
    }
}
