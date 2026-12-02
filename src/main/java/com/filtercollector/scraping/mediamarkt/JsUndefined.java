package com.filtercollector.scraping.mediamarkt;

final class JsUndefined {

    private static final String UNDEFINED = "undefined";

    private JsUndefined() {
    }

    static String toNull(String script) {
        StringBuilder result = new StringBuilder(script.length());
        boolean inString = false;
        int i = 0;
        while (i < script.length()) {
            char c = script.charAt(i);
            if (inString) {
                result.append(c);
                if (c == '\\' && i + 1 < script.length()) {
                    result.append(script.charAt(i + 1));
                    i += 2;
                    continue;
                }
                if (c == '"') {
                    inString = false;
                }
                i++;
            } else if (c == '"') {
                inString = true;
                result.append(c);
                i++;
            } else if (isBareUndefinedAt(script, i)) {
                result.append("null");
                i += UNDEFINED.length();
            } else {
                result.append(c);
                i++;
            }
        }
        return result.toString();
    }

    private static boolean isBareUndefinedAt(String script, int index) {
        if (!script.startsWith(UNDEFINED, index)) {
            return false;
        }
        int after = index + UNDEFINED.length();
        boolean startsToken = index == 0 || !isIdentifierPart(script.charAt(index - 1));
        boolean endsToken = after == script.length() || !isIdentifierPart(script.charAt(after));
        return startsToken && endsToken;
    }

    private static boolean isIdentifierPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }
}
