package com.filtercollector.scraping.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Outbound policy")
class OutboundPolicyTest {

    private final OutboundPolicy policy = new OutboundPolicy(List.of(
            new OutboundPolicy.AllowedHost("8.8.8.8", false),
            new OutboundPolicy.AllowedHost("127.0.0.1", false),
            new OutboundPolicy.AllowedHost("10.1.2.3", false),
            new OutboundPolicy.AllowedHost("169.254.169.254", false),
            new OutboundPolicy.AllowedHost("Mediaexpert-Fixture", true)));

    private void assertRejected(String target, String requiredHost) {
        assertThatThrownBy(() -> policy.check(URI.create(target), requiredHost))
                .isInstanceOf(OutboundPolicy.TargetRejectedException.class);
    }

    @Test
    void httpsOnDefaultPortToAPublicAddressIsAllowed() {
        assertThatCode(() -> policy.check(URI.create("https://8.8.8.8/category"), "8.8.8.8")).doesNotThrowAnyException();
        assertThatCode(() -> policy.check(URI.create("https://8.8.8.8:443/category"), "8.8.8.8")).doesNotThrowAnyException();
    }

    @Test
    void plainHttpIsRejectedForNormalHosts() {
        assertRejected("http://8.8.8.8/category", "8.8.8.8");
    }

    @Test
    void nonDefaultPortIsRejectedForNormalHosts() {
        assertRejected("https://8.8.8.8:8443/category", "8.8.8.8");
    }

    @Test
    void userInfoIsRejected() {
        assertRejected("https://user:pass@8.8.8.8/category", "8.8.8.8");
        assertRejected("http://user@mediaexpert-fixture:8080/x", "mediaexpert-fixture");
    }

    @Test
    void hostThatIsNotConfiguredIsRejected() {
        assertRejected("https://attacker.example/", "attacker.example");
    }

    @Test
    @DisplayName("a target on another host than the original request is rejected, even if configured")
    void targetOnAnotherHostThanRequiredIsRejected() {
        assertRejected("https://8.8.8.8/x", "mediaexpert-fixture");
        assertRejected("http://mediaexpert-fixture:8080/x", "8.8.8.8");
    }

    @Test
    void uriWithoutHostIsRejected() {
        assertRejected("file:///etc/passwd", "8.8.8.8");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"https://127.0.0.1/", "https://10.1.2.3/", "https://169.254.169.254/latest/meta-data"})
    void configuredHostThatIsANonPublicAddressIsRejected(String target) {
        String host = URI.create(target).getHost();
        assertRejected(target, host);
    }

    @Test
    void hostComparisonIgnoresCase() {
        assertThatCode(() -> policy.check(URI.create("http://MEDIAEXPERT-fixture:8080/agd"), "mediaexpert-FIXTURE"))
                .doesNotThrowAnyException();
    }

    @Test
    void insecureFixtureHostMayUseHttpAnyPortAndPrivateAddresses() {
        OutboundPolicy fixtures = new OutboundPolicy(List.of(new OutboundPolicy.AllowedHost("127.0.0.1", true)));

        assertThatCode(() -> fixtures.check(URI.create("http://127.0.0.1:8089/agd-do-zabudowy/plyty-grzewcze"), "127.0.0.1"))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"127.0.0.1", "127.8.9.10", "10.0.0.1", "172.16.0.1", "172.31.255.255", "192.168.1.1",
            "169.254.169.254", "0.0.0.0", "224.0.0.1", "::1", "::", "fe80::1", "fc00::1", "fd00::1", "fdff:ffff::1",
            "ff02::1"})
    void nonPublicAddressesAreRecognised(String literal) throws UnknownHostException {
        assertThat(OutboundPolicy.isNonPublic(InetAddress.getByName(literal))).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "100.64.0.0", "100.64.0.1", "100.100.100.200", "100.127.255.255",
            "0.1.2.3", "0.255.255.255",
            "198.18.0.0", "198.18.0.1", "198.19.255.255",
            "240.0.0.1", "250.1.2.3", "255.255.255.254", "255.255.255.255",
            "::127.0.0.1", "::a9fe:a9fe", "::c612:1",
            "64:ff9b::7f00:1", "64:ff9b::a00:1", "64:ff9b::6440:1",
            "2002:7f00:1::", "2002:a9fe:a9fe::", "2002:f000:1::"})
    @DisplayName("shared (CGNAT), 'this network', benchmarking, reserved and IPv6 forms embedding them are non-public")
    void specialPurposeAndEmbeddedNonPublicAddressesAreRecognised(String literal) throws UnknownHostException {
        assertThat(OutboundPolicy.isNonPublic(InetAddress.getByName(literal))).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"8.8.8.8", "1.1.1.1", "1.0.0.0", "172.32.0.1", "192.169.0.1", "100.63.255.255", "100.128.0.0",
            "100.128.0.1", "198.17.255.255", "198.20.0.0", "223.255.255.255", "2606:4700::1111", "2001:4860:4860::8888"})
    void publicAddressesAreAllowed(String literal) throws UnknownHostException {
        assertThat(OutboundPolicy.isNonPublic(InetAddress.getByName(literal))).isFalse();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"::808:808", "64:ff9b::808:808", "64:ff9b::6812:1a2b", "2002:808:808::1",
            "2002:6812:1a2b::"})
    @DisplayName("IPv6 forms (IPv4-compatible, NAT64, 6to4) that embed a public IPv4 address stay allowed")
    void ipv6FormsEmbeddingAPublicIpv4AddressAreAllowed(String literal) throws UnknownHostException {
        InetAddress address = InetAddress.getByName(literal);

        assertThat(address).isInstanceOf(Inet6Address.class);
        assertThat(OutboundPolicy.isNonPublic(address)).isFalse();
    }
}
