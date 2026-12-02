package com.filtercollector.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Configured category URLs")
class CategoryUrlsTest {

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "https://mediamarkt.pl/pl/category/smartfony-25983.html, https://mediamarkt.pl/pl/category/smartfony-25983.html",
            "HTTPS://MediaMarkt.PL/pl/category/Smartfony-25983.html, https://mediamarkt.pl/pl/category/Smartfony-25983.html",
            "https://mediamarkt.pl:443/pl/category/smartfony-25983.html, https://mediamarkt.pl/pl/category/smartfony-25983.html",
            "'  https://mediamarkt.pl/pl/category/smartfony-25983.html  ', https://mediamarkt.pl/pl/category/smartfony-25983.html",
            "https://mediamarkt.pl, https://mediamarkt.pl/",
            "https://mediamarkt.pl/pl/kategoria%20x, https://mediamarkt.pl/pl/kategoria%20x"
    })
    void urlIsNormalised(String raw, String expected) {
        assertThat(CategoryUrls.normalise(raw, "mediamarkt.pl", false)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "https://mediamarkt.pl/pl/category/smartfony-25983.html?sort=currentprice+asc",
            "https://mediamarkt.pl/pl/category/smartfony-25983.html?page=2",
            "https://mediamarkt.pl/pl/category/smartfony-25983.html?",
            "https://mediamarkt.pl/pl/category/smartfony-25983.html#filters",
            "https://user:pass@mediamarkt.pl/pl/category/smartfony-25983.html",
            "http://mediamarkt.pl/pl/category/smartfony-25983.html",
            "ftp://mediamarkt.pl/pl/category/smartfony-25983.html",
            "https://mediamarkt.pl:8443/pl/category/smartfony-25983.html",
            "https://attacker.example/pl/category/smartfony-25983.html",
            "https://mediamarkt.pl.attacker.example/pl/category/smartfony-25983.html",
            "/pl/category/smartfony-25983.html",
            "mailto:shop@mediamarkt.pl",
            "https://mediamarkt.pl/pl/category/smart fony.html",
            ""
    })
    void invalidUrlIsRejectedForANormalHost(String raw) {
        assertThatThrownBy(() -> CategoryUrls.normalise(raw, "mediamarkt.pl", false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void insecureFixtureHostMayUseHttpAndAnyPort() {
        assertThat(CategoryUrls.normalise("http://mediaexpert-fixture:8080/agd-do-zabudowy/plyty-grzewcze",
                "mediaexpert-fixture", true)).isEqualTo("http://mediaexpert-fixture:8080/agd-do-zabudowy/plyty-grzewcze");
        assertThat(CategoryUrls.normalise("http://mediaexpert-fixture:80/x", "mediaexpert-fixture", true))
                .isEqualTo("http://mediaexpert-fixture/x");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "http://mediaexpert-fixture:8080/x?page=2",
            "ftp://mediaexpert-fixture/x",
            "http://other-fixture:8080/x"
    })
    void insecureHostStillRejectsQueriesOtherSchemesAndOtherHosts(String raw) {
        assertThatThrownBy(() -> CategoryUrls.normalise(raw, "mediaexpert-fixture", true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectionMessageNamesTheUrlAndTheRule() {
        assertThatThrownBy(() -> CategoryUrls.normalise("https://mediamarkt.pl/x?sort=1", "mediamarkt.pl", false))
                .hasMessageContaining("https://mediamarkt.pl/x?sort=1")
                .hasMessageContaining("query");
    }
}
