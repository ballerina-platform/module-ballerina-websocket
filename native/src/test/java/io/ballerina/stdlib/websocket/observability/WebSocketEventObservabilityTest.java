/*
 * Copyright (c) 2026, WSO2 LLC. (https://www.wso2.com).
 *
 * WSO2 LLC. licenses this file to you under the Apache License,
 * Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

package io.ballerina.stdlib.websocket.observability;

import io.ballerina.runtime.api.values.BObject;
import io.netty.handler.codec.http.DefaultHttpHeaders;
import io.netty.handler.codec.http.HttpHeaders;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Tests the parts of the WebSocket event observability that do not need a connection.
 */
public class WebSocketEventObservabilityTest {

    private static final String TRACEPARENT = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

    @Test
    public void testEndpointOfUrl() {
        String[] endpoint = WebSocketEventObserver.parseUrl("ws://Echo.Example.COM:9090/chat/room1?token=secret#x");
        Assert.assertEquals(endpoint[0], "echo.example.com");
        Assert.assertEquals(endpoint[1], "9090");
        Assert.assertEquals(endpoint[2], "/chat/room1");
        Assert.assertFalse(String.join(",", endpoint).contains("secret"));
    }

    @Test
    public void testDefaultPorts() {
        Assert.assertEquals(WebSocketEventObserver.parseUrl("ws://localhost/ws")[1], "80");
        Assert.assertEquals(WebSocketEventObserver.parseUrl("wss://localhost/ws")[1], "443");
        Assert.assertEquals(WebSocketEventObserver.parseUrl("WSS://localhost")[1], "443");
    }

    @Test
    public void testCredentialsAreNotInEndpoint() {
        String[] endpoint = WebSocketEventObserver.parseUrl("wss://alice:s3cret@host.example.com/feed");
        Assert.assertEquals(endpoint[0], "host.example.com");
        Assert.assertEquals(endpoint[2], "/feed");
        Assert.assertFalse(String.join(",", endpoint).contains("alice"));
        Assert.assertFalse(String.join(",", endpoint).contains("s3cret"));
    }

    @Test
    public void testEmptyPathIsRoot() {
        Assert.assertEquals(WebSocketEventObserver.parseUrl("ws://localhost:21003")[2], "/");
    }

    @Test
    public void testIpv6Url() {
        String[] endpoint = WebSocketEventObserver.parseUrl("ws://[::1]:8080/ws");
        Assert.assertEquals(endpoint[0], "::1");
        Assert.assertEquals(endpoint[1], "8080");
    }

    @Test
    public void testMalformedUrl() {
        Assert.assertEquals(WebSocketEventObserver.parseUrl("not a url"), new String[]{"none", "none", "none"});
        Assert.assertEquals(WebSocketEventObserver.parseUrl(""), new String[]{"none", "none", "none"});
        Assert.assertEquals(WebSocketEventObserver.parseUrl(null), new String[]{"none", "none", "none"});
    }

    @Test
    public void testListenerEndpoint() throws Exception {
        String[] endpoint = WebSocketEventObserver.socketEndpoint(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 9090));
        Assert.assertEquals(endpoint[0], "127.0.0.1");
        Assert.assertEquals(endpoint[1], "9090");
    }

    @Test
    public void testListenerEndpointIpv6() throws Exception {
        String[] endpoint = WebSocketEventObserver.socketEndpoint(
                new InetSocketAddress(InetAddress.getByName("::1"), 21001));
        Assert.assertFalse(endpoint[0].contains("%"));
        Assert.assertTrue(endpoint[0].contains(":"));
        Assert.assertEquals(endpoint[1], "21001");
    }

    @Test
    public void testUnknownListenerEndpoint() {
        Assert.assertEquals(WebSocketEventObserver.socketEndpoint(null), new String[]{"none", "none"});
    }

    @Test
    public void testDestinationTemplate() {
        Assert.assertEquals(WebSocketEventObserver.destinationTemplate("/chat", new String[]{"."}), "/chat");
        Assert.assertEquals(WebSocketEventObserver.destinationTemplate("/chat", new String[]{"^"}), "/chat/*");
        Assert.assertEquals(WebSocketEventObserver.destinationTemplate("/chat", new String[]{"rooms", "^"}),
                "/chat/rooms/*");
        Assert.assertEquals(WebSocketEventObserver.destinationTemplate("/", new String[]{"feed", "^^"}),
                "/feed/**");
        Assert.assertEquals(WebSocketEventObserver.destinationTemplate(null, null), "/");
    }

    @Test
    public void testAbnormalClosure() {
        Assert.assertTrue(WebSocketEventObserver.isAbnormalClosure(-1));
        Assert.assertTrue(WebSocketEventObserver.isAbnormalClosure(1006));
        Assert.assertTrue(WebSocketEventObserver.isAbnormalClosure(1011));
        Assert.assertTrue(WebSocketEventObserver.isAbnormalClosure(1015));
        Assert.assertFalse(WebSocketEventObserver.isAbnormalClosure(1000));
        Assert.assertFalse(WebSocketEventObserver.isAbnormalClosure(1001));
        Assert.assertFalse(WebSocketEventObserver.isAbnormalClosure(1003));
        Assert.assertFalse(WebSocketEventObserver.isAbnormalClosure(4000));
    }

    @Test
    public void testErrorType() {
        Assert.assertEquals(WebSocketEventObserver.errorType(null), "none");
        Assert.assertEquals(WebSocketEventObserver.errorType(new IOException("reset")), "IOException");
        Assert.assertEquals(WebSocketEventObserver.errorType(new RuntimeException() { }), "_OTHER");
    }

    @Test
    public void testUtf8Length() {
        String twoBytes = "h" + (char) 0xE9 + "llo";
        String threeBytes = (char) 0x20AC + "10";
        String fourBytes = new String(Character.toChars(0x1F600)) + " smile";
        for (String text : new String[]{"", "hello", twoBytes, threeBytes, fourBytes}) {
            Assert.assertEquals(WebSocketEventObserver.utf8Length(text),
                    text.getBytes(StandardCharsets.UTF_8).length, text);
        }
        Assert.assertEquals(WebSocketEventObserver.utf8Length(null), 0);
    }

    @Test
    public void testOpenCloseOfListenerConnection() {
        WebSocketEventObserver observer = new WebSocketEventObserver(true, "listener", "127.0.0.1", "9090",
                "/chat");
        observer.opened("c1");
        Assert.assertTrue(observer.isLinkUp());
        observer.closeCode(1000);
        observer.connectionClosed("c1");
        Assert.assertFalse(observer.isLinkUp());
        // A second close of the same connection changes nothing
        observer.connectionClosed("c1");
        Assert.assertFalse(observer.isLinkUp());
    }

    @Test
    public void testReconnectOfClient() {
        WebSocketEventObserver observer = new WebSocketEventObserver(true, "client", "localhost", "80", "/ws");
        Assert.assertFalse(observer.hasBeenUp());
        observer.opened("c1");
        observer.error(new IOException("reset"));
        observer.connectionClosed("c1");
        Assert.assertFalse(observer.isLinkUp());
        observer.connectFailed(new IOException("refused"));
        observer.opened("c2");
        Assert.assertTrue(observer.isLinkUp());
        Assert.assertTrue(observer.hasBeenUp());
    }

    @Test
    public void testLateCloseOfReplacedConnectionIsIgnored() {
        WebSocketEventObserver observer = new WebSocketEventObserver(true, "client", "localhost", "80", "/ws");
        observer.opened("c1");
        // The reconnect completes before the end of the first connection is reported
        observer.opened("c2");
        observer.connectionClosed("c1");
        Assert.assertTrue(observer.isLinkUp());
        observer.connectionClosed("c2");
        Assert.assertFalse(observer.isLinkUp());
    }

    @Test
    public void testDisabledObserverKeepsNoState() {
        WebSocketEventObserver observer = new WebSocketEventObserver(false, "client", "localhost", "80", "/ws");
        observer.opened("c1");
        Assert.assertFalse(observer.isLinkUp());
        Assert.assertFalse(WebSocketEventObserver.of((BObject) null).isEnabled());
    }

    @Test
    public void testTraceHeadersOfUpgradeRequest() {
        HttpHeaders headers = new DefaultHttpHeaders();
        headers.add("Traceparent", TRACEPARENT);
        headers.add("tracestate", "vendor=1");
        headers.add("Authorization", "Bearer token");
        Map<String, String> traceHeaders = WebSocketEventTracingUtil.traceHeadersOf(headers);
        Assert.assertEquals(traceHeaders.get("traceparent"), TRACEPARENT);
        Assert.assertEquals(traceHeaders.get("tracestate"), "vendor=1");
        Assert.assertEquals(traceHeaders.size(), 2);
    }

    @Test
    public void testNoTraceparentNoContext() {
        HttpHeaders headers = new DefaultHttpHeaders();
        headers.add("tracestate", "vendor=1");
        Assert.assertTrue(WebSocketEventTracingUtil.traceHeadersOf(headers).isEmpty());
        Assert.assertTrue(WebSocketEventTracingUtil.traceHeadersOf((HttpHeaders) null).isEmpty());
    }

    @Test
    public void testApplicationHeadersWin() {
        Map<String, String> custom = new HashMap<>();
        custom.put("TraceParent", "00-11111111111111111111111111111111-2222222222222222-01");
        custom.put("x-app", "1");
        Map<String, String> trace = new HashMap<>();
        trace.put("traceparent", TRACEPARENT);
        trace.put("tracestate", "vendor=1");
        trace.put("baggage", "k=v");
        Map<String, String> merged = WebSocketEventTracingUtil.withTraceHeaders(custom, trace);
        Assert.assertEquals(merged.get("TraceParent"), "00-11111111111111111111111111111111-2222222222222222-01");
        Assert.assertNull(merged.get("traceparent"));
        Assert.assertNull(merged.get("tracestate"));
        Assert.assertEquals(merged.get("baggage"), "k=v");
        Assert.assertEquals(merged.get("x-app"), "1");
        Assert.assertEquals(merged.size(), 3);

        custom.put("TraceState", "app=1");
        merged = WebSocketEventTracingUtil.withTraceHeaders(custom, trace);
        Assert.assertEquals(merged.get("TraceState"), "app=1");
        Assert.assertNull(merged.get("tracestate"));
    }

    @Test
    public void testCapturedTracestateFollowsCapturedTraceparent() {
        Map<String, String> merged = WebSocketEventTracingUtil.withTraceHeaders(Map.of("x-app", "1"),
                Map.of("traceparent", TRACEPARENT, "tracestate", "vendor=1"));
        Assert.assertEquals(merged.get("traceparent"), TRACEPARENT);
        Assert.assertEquals(merged.get("tracestate"), "vendor=1");
    }

    @Test
    public void testUnhandledFragmentsAreSummed() {
        WebSocketEventObserver observer = new WebSocketEventObserver(true, "listener", "localhost", "9090", "/ws");
        Assert.assertEquals(observer.unhandledMessageBytes(3, false), 3);
        Assert.assertEquals(observer.unhandledMessageBytes(2, true), 5);
        Assert.assertEquals(observer.unhandledMessageBytes(4, true), 4);
        observer.unhandledMessageBytes(3, false);
        observer.opened("c1");
        Assert.assertEquals(observer.unhandledMessageBytes(2, true), 2);
    }

    @Test
    public void testNoTraceHeadersKeepsCustomHeaders() {
        Map<String, String> merged = WebSocketEventTracingUtil.withTraceHeaders(Map.of("x-app", "1"), Map.of());
        Assert.assertEquals(merged, Map.of("x-app", "1"));
        Assert.assertTrue(WebSocketEventTracingUtil.withTraceHeaders(null, null).isEmpty());
    }
}
