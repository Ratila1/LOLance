package io.lolance.notification.support;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import org.junit.jupiter.api.AfterAll;

public abstract class WireMockTelegramBase {

    static final WireMockServer wireMockServer = startWireMock();

    private static WireMockServer startWireMock() {
        var server = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        server.start();
        WireMock.configureFor("localhost", server.port());
        return server;
    }

    @AfterAll
    static void stopWireMock() {
        WireMock.reset();
        wireMockServer.stop();
    }

    protected static String telegramBaseUrl() {
        return "http://localhost:" + wireMockServer.port();
    }
}