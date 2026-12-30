package com.hamiltel.gmlc.location;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hamiltel.gmlc.diameter.SignallingException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NamfCellLocatorTest {
    private static final String POSITION = """
            {"locationEstimate":{"shape":"POINT_UNCERTAINTY_CIRCLE","point":{"lat":0.31,"lon":32.58},"uncertainty":120},
             "accuracyFulfilmentIndicator":"REQUESTED_ACCURACY_FULFILLED","ageOfLocationEstimate":3,
             "timestampOfLocationEstimate":"2026-12-30T09:00:00Z",
             "positioningDataList":[{"method":"CELLID","mode":"UE_BASED","usage":"SUCCESS"}]}
            """;

    @Test
    void sendsStandardProvidePositioningInfoAndMapsItsBoundedEstimate() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> received = new AtomicReference<>();
        try {
            server.createContext("/namf-loc/v1/imsi-001010123456789/provide-pos-info", exchange -> {
                received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] response = POSITION.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
                exchange.close();
            });
            server.start();
            NamfCellLocator locator = new NamfCellLocator(
                    new NamfProperties("http://127.0.0.1:" + server.getAddress().getPort(), 2000),
                    HttpClient.newHttpClient(), new ObjectMapper());

            LocationEstimate estimate = locator.locate(new LocationLocator.Query(
                    1, "+256700000000", "001010123456789", 200, "STANDARD", "GMLC")).orElseThrow();

            assertThat(locator.protocol()).isEqualTo("NAMF");
            assertThat(estimate.method()).isEqualTo("CELL_ID");
            assertThat(estimate.uncertaintyM()).isEqualTo(120);
            assertThat(estimate.latitude()).hasToString("0.31");
            assertThat(estimate.ageSeconds()).isEqualTo(3);
            assertThat(estimate.accuracyFulfilled()).isTrue();
            assertThat(received.get()).contains("\"lcsClientType\":\"VALUE_ADDED_SERVICES\"");
            assertThat(received.get()).contains("\"hAccuracy\":200");
            assertThat(received.get()).contains("\"lcsLocation\":\"CURRENT_LOCATION\"");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void refusesAnUnqualifiedCoordinate() {
        assertThatThrownBy(() -> new NamfCellLocator(
                new NamfProperties("", 1000), HttpClient.newHttpClient(), new ObjectMapper())
                .locate(new LocationLocator.Query(1, null, "001010123456789", null,
                        "STANDARD", "GMLC")))
                .isInstanceOf(SignallingException.class)
                .hasMessageContaining("gmlc.namf.amf-url is empty");
    }
}
