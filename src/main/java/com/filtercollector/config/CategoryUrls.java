package com.filtercollector.config;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

public final class CategoryUrls {

    private CategoryUrls() {
    }

    public static String normalise(String rawUrl, String host, boolean allowInsecure) {
        URI uri = parse(rawUrl);
        String scheme = uri.getScheme() == null ? null : uri.getScheme().toLowerCase(Locale.ROOT);
        if (scheme == null || uri.isOpaque()) {
            throw invalid(rawUrl, "it must be an absolute http(s) URL");
        }
        if (!scheme.equals("https") && !(allowInsecure && scheme.equals("http"))) {
            throw invalid(rawUrl, allowInsecure ? "only http and https are allowed" : "only https is allowed for this host");
        }
        if (uri.getRawUserInfo() != null) {
            throw invalid(rawUrl, "user info is not allowed");
        }
        if (uri.getRawQuery() != null) {
            throw invalid(rawUrl, "a query string is not allowed (it changes paging, sorting or filtering)");
        }
        if (uri.getRawFragment() != null) {
            throw invalid(rawUrl, "a fragment is not allowed");
        }
        String uriHost = uri.getHost() == null ? null : uri.getHost().toLowerCase(Locale.ROOT);
        if (uriHost == null || !uriHost.equals(host)) {
            throw invalid(rawUrl, "its host must be " + host);
        }
        int port = normalisedPort(scheme, uri.getPort());
        if (port != -1 && !allowInsecure) {
            throw invalid(rawUrl, "a non-default port is only allowed for allow-insecure hosts");
        }
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        return scheme + "://" + uriHost + (port == -1 ? "" : ":" + port) + path;
    }

    private static URI parse(String rawUrl) {
        try {
            return new URI(rawUrl.strip());
        } catch (URISyntaxException e) {
            throw invalid(rawUrl, e.getReason());
        }
    }

    private static int normalisedPort(String scheme, int port) {
        boolean isDefault = (scheme.equals("https") && port == 443) || (scheme.equals("http") && port == 80);
        return isDefault ? -1 : port;
    }

    private static IllegalArgumentException invalid(String rawUrl, String reason) {
        return new IllegalArgumentException("Invalid category URL '%s': %s".formatted(rawUrl, reason));
    }
}
