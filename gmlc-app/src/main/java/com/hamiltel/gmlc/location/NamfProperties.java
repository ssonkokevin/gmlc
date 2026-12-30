package com.hamiltel.gmlc.location;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Static AMF target for the current single-core lab deployment. */
@ConfigurationProperties(prefix = "gmlc.namf")
public record NamfProperties(String amfUrl, int timeoutMs) {
    public NamfProperties {
        amfUrl = amfUrl == null ? "" : amfUrl.trim().replaceAll("/+$", "");
        if (timeoutMs < 1) {
            throw new IllegalArgumentException("gmlc.namf.timeout-ms must be positive");
        }
    }
}
