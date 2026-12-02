package com.filtercollector.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.UnknownHostException;

import com.github.tomakehurst.wiremock.core.WireMockConfiguration;

public final class Loopback {

    public static final String ADDRESS = "127.0.0.1";

    private Loopback() {
    }

    public static WireMockConfiguration wireMock() {
        return WireMockConfiguration.wireMockConfig().dynamicPort().bindAddress(ADDRESS);
    }

    public static ServerSocket serverSocket() throws IOException {
        return new ServerSocket(0, 50, InetAddress.getByName(ADDRESS));
    }

    public static URI uri(int port, String path) {
        return URI.create("http://" + ADDRESS + ":" + port + path);
    }

    public static void requireLocalhostResolvesToAddress() throws UnknownHostException {
        assertThat(InetAddress.getByName("localhost").getHostAddress())
                .as("first address of localhost; the test servers bind %s only", ADDRESS)
                .isEqualTo(ADDRESS);
    }
}
