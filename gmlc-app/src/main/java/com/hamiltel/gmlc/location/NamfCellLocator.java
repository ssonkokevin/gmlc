package com.hamiltel.gmlc.location;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hamiltel.gmlc.diameter.SignallingException;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Synchronous GMLC -> AMF Namf_Location client for a configured lab AMF. */
public class NamfCellLocator implements LocationLocator {
    private final NamfProperties properties;
    private final HttpClient http;
    private final ObjectMapper json;

    public NamfCellLocator(NamfProperties properties, HttpClient http, ObjectMapper json) {
        this.properties = properties;
        this.http = http;
        this.json = json;
    }

    @Override
    public String protocol() {
        return "NAMF";
    }

    @Override
    public Optional<LocationEstimate> locate(Query query) {
        if (properties.amfUrl().isBlank()) {
            throw new SignallingException("SIGNALLING_NOT_CONFIGURED", "gmlc.namf.amf-url is empty");
        }
        if (query.imsi() == null || query.imsi().isBlank()) {
            throw new SignallingException("SUBSCRIBER_ID_REQUIRED", "NAMF location requires an IMSI/SUPI");
        }
        try {
            var body = json.createObjectNode();
            String supi = "imsi-" + query.imsi().replaceFirst("^imsi-", "");
            body.put("lcsClientType", query.emergency() ? "EMERGENCY_SERVICES" : "VALUE_ADDED_SERVICES");
            body.put("lcsLocation", "CURRENT_LOCATION");
            body.put("supi", supi);
            if (query.accuracyMeters() != null) {
                body.putObject("lcsQoS").put("hAccuracy", query.accuracyMeters())
                        .put("responseTime", "LOW_DELAY");
            }
            body.put("lcsSupportedGADShapes", "POINT_UNCERTAINTY_CIRCLE");
            String pathSupi = URLEncoder.encode(supi, StandardCharsets.UTF_8);
            HttpRequest request = HttpRequest.newBuilder(URI.create(properties.amfUrl()
                            + "/namf-loc/v1/" + pathSupi + "/provide-pos-info"))
                    .timeout(Duration.ofMillis(properties.timeoutMs()))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 204) return Optional.empty();
            if (response.statusCode() != 200) {
                throw new SignallingException("NAMF_ERROR", "AMF returned HTTP " + response.statusCode());
            }
            JsonNode root = json.readTree(response.body());
            // AMF wraps LMF response in locationInfo; unwrap if present
            JsonNode result = root.has("locationInfo") ? root.get("locationInfo") : root;
            return Optional.of(parse(result, query));
        } catch (SignallingException e) {
            throw e;
        } catch (Exception e) {
            throw new SignallingException("NAMF_UNREACHABLE", "AMF location request failed", e);
        }
    }

    private LocationEstimate parse(JsonNode result, Query query) {
        JsonNode estimate = result.path("locationEstimate");
        JsonNode point = estimate.path("point");
        JsonNode methods = result.path("positioningDataList");
        JsonNode timestamp = result.path("timestampOfLocationEstimate");
        JsonNode age = result.path("ageOfLocationEstimate");
        JsonNode uncertainty = estimate.path("uncertainty");
        if (!"POINT_UNCERTAINTY_CIRCLE".equals(estimate.path("shape").asText())
                || !point.path("lat").isNumber() || !point.path("lon").isNumber()
                || !uncertainty.isNumber() || !age.isNumber() || !methods.isArray()
                || methods.isEmpty() || !methods.get(0).path("method").isTextual()
                || !timestamp.isTextual()) {
            throw new SignallingException("NAMF_INVALID_RESPONSE",
                    "AMF response lacks a bounded position, age, timestamp, or positioning method");
        }
        String method = methods.get(0).path("method").asText();
        if (method.equals("CELLID")) method = "CELL_ID";
        int uncertaintyM = uncertainty.asInt();
        BigDecimal latitude = new BigDecimal(point.path("lat").asText());
        BigDecimal longitude = new BigDecimal(point.path("lon").asText());
        if (latitude.compareTo(BigDecimal.valueOf(-90)) < 0
                || latitude.compareTo(BigDecimal.valueOf(90)) > 0
                || longitude.compareTo(BigDecimal.valueOf(-180)) < 0
                || longitude.compareTo(BigDecimal.valueOf(180)) > 0
                || uncertaintyM < 0 || age.asInt() < 0) {
            throw new SignallingException("NAMF_INVALID_RESPONSE", "AMF returned out-of-range location values");
        }
        boolean fulfilled = result.path("accuracyFulfilmentIndicator").asText().contains("FULFILLED");
        try {
            return new LocationEstimate("NR", method, "CIRCLE",
                    latitude, longitude, uncertaintyM,
                    0, null, age.asInt(), fulfilled, query.accuracyMeters(),
                    null, "NLMF", null, Instant.parse(timestamp.asText()), List.of("NAMF_PROVIDE_POS_INFO"));
        } catch (RuntimeException e) {
            throw new SignallingException("NAMF_INVALID_RESPONSE", "AMF returned invalid location values", e);
        }
    }
}
