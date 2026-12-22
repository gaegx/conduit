package com.diploma.platform.platformapi.connector;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Component;

@Component
class PlaceGeocoder {

    private static final Pattern CYRILLIC = Pattern.compile("\\p{IsCyrillic}");

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper mapper;

    PlaceGeocoder(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    Optional<Coordinates> geocode(String place) {
        if (place == null || place.isBlank()) {
            return Optional.empty();
        }
        try {
            String language = CYRILLIC.matcher(place).find() ? "ru" : "en";
            String url = "https://geocoding-api.open-meteo.com/v1/search?name="
                    + URLEncoder.encode(place.trim(), StandardCharsets.UTF_8)
                    + "&count=1&language=" + language + "&format=json";
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return Optional.empty();
            }
            JsonNode first = mapper.readTree(response.body()).path("results").path(0);
            if (!first.path("latitude").isNumber() || !first.path("longitude").isNumber()) {
                return Optional.empty();
            }
            return Optional.of(new Coordinates(first.path("latitude").asText(), first.path("longitude").asText()));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    record Coordinates(String latitude, String longitude) {
    }
}
