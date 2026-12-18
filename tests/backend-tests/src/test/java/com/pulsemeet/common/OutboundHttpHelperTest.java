package com.pulsemeet.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("OutboundHttpHelper 代理识别、回环绕行与直连兜底测试")
class OutboundHttpHelperTest {

    private final OutboundHttpHelper helper = new OutboundHttpHelper();

    @Test
    @DisplayName("回环地址仅允许直连，绝不走代理")
    void loopbackNeverUsesProxy() {
        List<Proxy> proxies = helper.resolveCandidateProxies(URI.create("http://127.0.0.1:8080/api/health"));
        assertThat(proxies).containsExactly(Proxy.NO_PROXY);

        List<Proxy> localhostProxies = helper.resolveCandidateProxies(URI.create("http://localhost:1/v1"));
        assertThat(localhostProxies).containsExactly(Proxy.NO_PROXY);
    }

    @Test
    @DisplayName("外网地址候选路由始终包含 DIRECT 兜底且能正确解析 HTTP/SOCKS 代理地址")
    void externalIncludesDirectFallbackAndParsesProxyStrings() {
        List<Proxy> routes = helper.resolveCandidateProxies(URI.create("https://opencode.ai/zen/v1/chat/completions"));
        assertThat(routes).isNotEmpty();
        assertThat(routes.get(routes.size() - 1)).isEqualTo(Proxy.NO_PROXY);

        Proxy httpProxy = helper.parseProxyString("http://127.0.0.1:7897");
        assertThat(httpProxy).isNotNull();
        assertThat(httpProxy.type()).isEqualTo(Proxy.Type.HTTP);
        assertThat(((InetSocketAddress) httpProxy.address()).getPort()).isEqualTo(7897);

        Proxy socksProxy = helper.parseProxyString("socks5://127.0.0.1:7898");
        assertThat(socksProxy).isNotNull();
        assertThat(socksProxy.type()).isEqualTo(Proxy.Type.SOCKS);
        assertThat(((InetSocketAddress) socksProxy.address()).getPort()).isEqualTo(7898);

        Proxy bareProxy = helper.parseProxyString("127.0.0.1:8888");
        assertThat(bareProxy).isNotNull();
        assertThat(bareProxy.type()).isEqualTo(Proxy.Type.HTTP);
        assertThat(((InetSocketAddress) bareProxy.address()).getPort()).isEqualTo(8888);
    }
}
