package com.pulsemeet.common;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 外部云端 API（Whisper / LLM）HTTP 请求构造与网络自愈组件：
 * - 本地回环地址（localhost / 127.0.0.1）始终直连，绝不走代理，保证单测与本地网关正常；
 * - 外网地址自动识别环境变量（HTTPS_PROXY / HTTP_PROXY / ALL_PROXY）与 Windows 系统代理；
 * - 代理不可用或网络瞬断时自动在「系统代理 ↔ 直连（Proxy.NO_PROXY）」间切换兜底，规避 Java 忽略代理或 IPv6 导致的 Network is unreachable。
 */
@Slf4j
@Component
public class OutboundHttpHelper {

    public ResponseEntity<byte[]> postForBytes(String endpoint, HttpEntity<?> requestEntity, int timeoutSec) {
        URI uri = URI.create(endpoint);
        List<Proxy> routes = resolveCandidateProxies(uri);

        ResourceAccessException lastIoEx = null;
        for (int i = 0; i < routes.size(); i++) {
            Proxy proxy = routes.get(i);
            RestTemplate restTemplate = buildRestTemplate(timeoutSec, proxy);
            try {
                return restTemplate.postForEntity(endpoint, requestEntity, byte[].class);
            } catch (ResourceAccessException ex) {
                lastIoEx = ex;
                if (i + 1 < routes.size()) {
                    log.warn("请求外部接口 [{}] 经由通道 [{}] 发生网络异常（{}），自动尝试下一备用通道",
                            uri.getHost(), describeProxy(proxy), ex.getMessage());
                }
            }
        }
        throw lastIoEx != null ? lastIoEx : new ResourceAccessException("请求外部接口失败: " + endpoint);
    }

    public List<Proxy> resolveCandidateProxies(URI uri) {
        String host = uri.getHost();
        if (isLoopbackHost(host)) {
            return List.of(Proxy.NO_PROXY);
        }

        Set<Proxy> ordered = new LinkedHashSet<>();
        addEnvProxyCandidates(uri.getScheme(), ordered);
        addSystemProxyCandidates(uri, ordered);
        ordered.add(Proxy.NO_PROXY);

        return new ArrayList<>(ordered);
    }

    private void addEnvProxyCandidates(String scheme, Set<Proxy> target) {
        List<String> keys = "https".equalsIgnoreCase(scheme)
                ? List.of("HTTPS_PROXY", "https_proxy", "HTTP_PROXY", "http_proxy", "ALL_PROXY", "all_proxy")
                : List.of("HTTP_PROXY", "http_proxy", "ALL_PROXY", "all_proxy");
        for (String key : keys) {
            String raw = System.getenv(key);
            Proxy parsed = parseProxyString(raw);
            if (parsed != null) {
                target.add(parsed);
            }
        }
    }

    private void addSystemProxyCandidates(URI uri, Set<Proxy> target) {
        try {
            ProxySelector selector = ProxySelector.getDefault();
            if (selector == null) {
                return;
            }
            List<Proxy> selected = selector.select(uri);
            if (selected != null) {
                for (Proxy p : selected) {
                    if (p != null && p.type() != Proxy.Type.DIRECT) {
                        target.add(p);
                    }
                }
            }
        } catch (Exception ex) {
            log.debug("读取 JVM ProxySelector 失败: {}", ex.getMessage());
        }
    }

    public Proxy parseProxyString(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        try {
            if (!trimmed.contains("://")) {
                trimmed = "http://" + trimmed;
            }
            URI proxyUri = URI.create(trimmed);
            String proxyHost = proxyUri.getHost();
            int proxyPort = proxyUri.getPort();
            if (proxyHost == null || proxyHost.isBlank() || proxyPort <= 0) {
                return null;
            }
            String scheme = proxyUri.getScheme() == null ? "http" : proxyUri.getScheme().toLowerCase(Locale.ROOT);
            Proxy.Type type = scheme.startsWith("socks") ? Proxy.Type.SOCKS : Proxy.Type.HTTP;
            return new Proxy(type, new InetSocketAddress(proxyHost, proxyPort));
        } catch (Exception ignored) {
            return null;
        }
    }

    private RestTemplate buildRestTemplate(int timeoutSec, Proxy proxy) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        int timeoutMs = Math.max(30, timeoutSec) * 1000;
        factory.setConnectTimeout(15_000);
        factory.setReadTimeout(timeoutMs);
        if (proxy != null) {
            factory.setProxy(proxy);
        }
        return new RestTemplate(factory);
    }

    private boolean isLoopbackHost(String host) {
        if (host == null) {
            return false;
        }
        String lower = host.trim().toLowerCase(Locale.ROOT);
        return "localhost".equals(lower) || "127.0.0.1".equals(lower) || "::1".equals(lower);
    }

    private String describeProxy(Proxy proxy) {
        if (proxy == null || proxy.type() == Proxy.Type.DIRECT) {
            return "DIRECT";
        }
        return proxy.type().name() + "@" + proxy.address();
    }
}
