package com.filtercollector.scraping;

public final class Names {

    private Names() {
    }

    public static String trim(String raw) {
        int start = 0;
        int end = raw.length();
        while (start < end) {
            int codePoint = raw.codePointAt(start);
            if (!isTrimmable(codePoint)) {
                break;
            }
            start += Character.charCount(codePoint);
        }
        while (end > start) {
            int codePoint = raw.codePointBefore(end);
            if (!isTrimmable(codePoint)) {
                break;
            }
            end -= Character.charCount(codePoint);
        }
        return raw.substring(start, end);
    }

    public static String requireNonBlank(String raw, String what) {
        String trimmed = trim(raw);
        if (trimmed.isEmpty()) {
            throw ScrapeException.unrecognisedStructure(what + " is blank");
        }
        return trimmed;
    }

    private static boolean isTrimmable(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
    }
}
