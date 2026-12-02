package com.filtercollector.scraping.mediamarkt;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@DisplayName("Bare undefined tokens become null, string contents stay untouched")
class JsUndefinedTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(delimiter = '|', value = {
            "{\"a\":undefined}|{\"a\":null}",
            "[undefined,1,undefined]|[null,1,null]",
            "{\"a\": undefined , \"b\":undefined}|{\"a\": null , \"b\":null}",
            "undefined|null",
            "{\"a\":[undefined]}|{\"a\":[null]}"
    })
    void bareTokensAreReplaced(String script, String expected) {
        assertThat(JsUndefined.toNull(script)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "{\"name\":\"undefined\"}",
            "{\"name\":\"is undefined, really\"}",
            "{\"name\":\"quote \\\" undefined \\\" end\"}",
            "{\"path\":\"C:\\\\\",\"b\":\"undefined\"}",
            "{\"undefined\":1}"
    })
    void stringContentsAreUnchanged(String script) {
        assertThat(JsUndefined.toNull(script)).isEqualTo(script);
    }

    @Test
    void escapedBackslashBeforeClosingQuoteEndsTheString() {
        String script = "{\"a\":\"x\\\\\",\"b\":undefined}";

        assertThat(JsUndefined.toNull(script)).isEqualTo("{\"a\":\"x\\\\\",\"b\":null}");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "{\"a\":undefinedValue}",
            "{\"a\":isundefined}",
            "{\"a\":undefined_1}",
            "{\"a\":$undefined}",
            "{\"a\":undefined$}"
    })
    void identifiersThatOnlyContainTheWordAreNotReplaced(String script) {
        assertThat(JsUndefined.toNull(script)).isEqualTo(script);
    }

    @Test
    void escapeSequencesInsideStringsArePassedThrough() {
        String script = "{\"graphql\":\"\\u002Fapi\\u002Fv1\\u002Fgraphql\",\"x\":undefined}";

        assertThat(JsUndefined.toNull(script))
                .isEqualTo("{\"graphql\":\"\\u002Fapi\\u002Fv1\\u002Fgraphql\",\"x\":null}");
    }
}
