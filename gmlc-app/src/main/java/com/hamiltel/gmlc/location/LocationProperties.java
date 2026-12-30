package com.hamiltel.gmlc.location;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Locale;

/**
 * Which core-network face answers a Le request.
 */
@ConfigurationProperties(prefix = "gmlc.location")
public record LocationProperties(String transport) {

    public LocationProperties {
        transport = transport == null || transport.isBlank()
                ? "DIAMETER"
                : transport.trim().toUpperCase(Locale.ROOT);
        if (!transport.equals("DIAMETER") && !transport.equals("MAP") && !transport.equals("NAMF")) {
            throw new IllegalArgumentException(
                    "gmlc.location.transport must be DIAMETER, MAP, or NAMF, not " + transport);
        }
    }

    public boolean map() {
        return transport.equals("MAP");
    }

    public boolean namf() {
        return transport.equals("NAMF");
    }
}
