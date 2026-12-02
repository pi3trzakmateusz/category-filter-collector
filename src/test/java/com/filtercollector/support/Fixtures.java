package com.filtercollector.support;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

public final class Fixtures {

    private Fixtures() {
    }

    public static String read(String path) {
        return new String(bytes(path), StandardCharsets.UTF_8);
    }

    public static byte[] bytes(String path) {
        String resource = "fixtures/" + path;
        try (InputStream in = Fixtures.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalArgumentException("Missing fixture " + resource);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static String preloadedStatePage(String stateLiteral) {
        return """
                <!DOCTYPE html>
                <html lang="pl"><head><meta charset="utf-8"/><title>test page</title></head>
                <body>
                <script>window.dataLayer = [];</script>
                <script>window.__PRELOADED_STATE__ = %s;</script>
                </body></html>
                """.formatted(stateLiteral);
    }

    public static String mediaMarktPageFromJson(String categoryV4JsonFile) {
        return preloadedStatePage(read("mediamarkt/" + categoryV4JsonFile));
    }
}
