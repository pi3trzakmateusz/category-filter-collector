package com.filtercollector.scraping.http;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class OutboundPolicy {

    private static final Logger log = LoggerFactory.getLogger(OutboundPolicy.class);

    private static final List<Ipv4Block> SPECIAL_PURPOSE_IPV4 = List.of(
            new Ipv4Block(0, 0, 8),
            new Ipv4Block(100, 64, 10),
            new Ipv4Block(198, 18, 15),
            new Ipv4Block(240, 0, 4));

    private static final byte[] IPV4_COMPATIBLE_PREFIX = new byte[12];
    private static final byte[] NAT64_PREFIX = {0x00, 0x64, (byte) 0xff, (byte) 0x9b, 0, 0, 0, 0, 0, 0, 0, 0};
    private static final byte[] SIX_TO_FOUR_PREFIX = {0x20, 0x02};

    public record AllowedHost(String name, boolean allowInsecure) {
    }

    public static final class TargetRejectedException extends RuntimeException {
        TargetRejectedException(String message) {
            super(message);
        }
    }

    private final Map<String, Boolean> allowInsecureByHost;

    public OutboundPolicy(List<AllowedHost> hosts) {
        Map<String, Boolean> byHost = new HashMap<>();
        for (AllowedHost host : hosts) {
            byHost.put(host.name().toLowerCase(Locale.ROOT), host.allowInsecure());
            if (host.allowInsecure()) {
                log.warn("Host {} may be fetched over http, on any port and at private addresses; "
                        + "use this only for local fixture sites", host.name());
            }
        }
        this.allowInsecureByHost = Map.copyOf(byHost);
    }

    public void check(URI target, String requiredHost) throws UnknownHostException {
        String host = target.getHost() == null ? null : target.getHost().toLowerCase(Locale.ROOT);
        if (host == null) {
            throw new TargetRejectedException("URI has no host: " + target);
        }
        if (!host.equals(requiredHost.toLowerCase(Locale.ROOT))) {
            throw new TargetRejectedException("host %s differs from the requested host %s".formatted(host, requiredHost));
        }
        Boolean allowInsecure = allowInsecureByHost.get(host);
        if (allowInsecure == null) {
            throw new TargetRejectedException("host " + host + " is not configured");
        }
        if (target.getRawUserInfo() != null) {
            throw new TargetRejectedException("user info is not allowed in " + host + " URIs");
        }
        if (allowInsecure) {
            return;
        }
        if (!"https".equalsIgnoreCase(target.getScheme())) {
            throw new TargetRejectedException("scheme " + target.getScheme() + " is not allowed for " + host);
        }
        if (target.getPort() != -1 && target.getPort() != 443) {
            throw new TargetRejectedException("port " + target.getPort() + " is not allowed for " + host);
        }
        for (InetAddress address : InetAddress.getAllByName(host)) {
            if (isNonPublic(address)) {
                throw new TargetRejectedException(host + " resolves to non-public address " + address.getHostAddress());
            }
        }
    }

    static boolean isNonPublic(InetAddress address) {
        return address.isLoopbackAddress()
                || address.isSiteLocalAddress()
                || address.isLinkLocalAddress()
                || address.isAnyLocalAddress()
                || address.isMulticastAddress()
                || isIpv6UniqueLocal(address)
                || isSpecialPurposeIpv4(address)
                || embeddedIpv4(address).map(OutboundPolicy::isNonPublic).orElse(false);
    }

    private static boolean isIpv6UniqueLocal(InetAddress address) {
        return address instanceof Inet6Address && (address.getAddress()[0] & 0xFE) == 0xFC;
    }

    private static boolean isSpecialPurposeIpv4(InetAddress address) {
        if (!(address instanceof Inet4Address)) {
            return false;
        }
        byte[] bytes = address.getAddress();
        return SPECIAL_PURPOSE_IPV4.stream().anyMatch(block -> block.contains(bytes));
    }

    private static Optional<InetAddress> embeddedIpv4(InetAddress address) {
        if (!(address instanceof Inet6Address)) {
            return Optional.empty();
        }
        byte[] bytes = address.getAddress();
        if (startsWith(bytes, IPV4_COMPATIBLE_PREFIX) || startsWith(bytes, NAT64_PREFIX)) {
            return Optional.of(ipv4(Arrays.copyOfRange(bytes, 12, 16)));
        }
        if (startsWith(bytes, SIX_TO_FOUR_PREFIX)) {
            return Optional.of(ipv4(Arrays.copyOfRange(bytes, 2, 6)));
        }
        return Optional.empty();
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        return Arrays.equals(bytes, 0, prefix.length, prefix, 0, prefix.length);
    }

    private static InetAddress ipv4(byte[] bytes) {
        try {
            return InetAddress.getByAddress(bytes);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Not an IPv4 address: " + Arrays.toString(bytes), e);
        }
    }

    private record Ipv4Block(int firstOctet, int secondOctet, int prefixLength) {

        boolean contains(byte[] ipv4) {
            int mask = -1 << (32 - prefixLength);
            return (toInt(ipv4) & mask) == ((firstOctet << 24) | (secondOctet << 16));
        }

        private static int toInt(byte[] ipv4) {
            return (ipv4[0] & 0xFF) << 24 | (ipv4[1] & 0xFF) << 16 | (ipv4[2] & 0xFF) << 8 | (ipv4[3] & 0xFF);
        }
    }
}
