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

import io.ballerina.runtime.api.Environment;
import io.ballerina.runtime.api.utils.TypeUtils;
import io.ballerina.runtime.api.values.BError;
import io.ballerina.runtime.api.values.BObject;
import io.ballerina.runtime.observability.ObserveUtils;
import io.ballerina.runtime.observability.ObserverContext;
import io.ballerina.stdlib.websocket.server.WebSocketConnectionInfo;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.URI;
import java.util.Locale;

import static io.ballerina.stdlib.websocket.observability.WebSocketEventObservabilityConstants.NONE;

/**
 * Link state and {@code event_*} reporting of a WebSocket {@code Client} (kept across reconnects) or of the
 * {@code Caller} of one accepted connection.
 *
 * @since 2.17.0
 */
public final class WebSocketEventObserver {

    private static final String NATIVE_DATA_KEY = "WebSocketEventObserver";

    private enum LinkState { NEW, UP, DOWN }

    private final boolean enabled;
    private final String type;
    private final String serverAddress;
    private final String serverPort;
    private final String destination;

    private LinkState linkState = LinkState.NEW;
    private boolean everUp;
    private String channelId;
    private volatile int closeCode = WebSocketEventObservabilityConstants.CLOSE_CODE_NONE;
    private volatile String failure;

    WebSocketEventObserver(boolean enabled, String type, String serverAddress, String serverPort,
                           String destination) {
        this.enabled = enabled;
        this.type = type;
        this.serverAddress = serverAddress == null || serverAddress.isEmpty() ? NONE : serverAddress;
        this.serverPort = serverPort == null || serverPort.isEmpty() ? NONE : serverPort;
        this.destination = destination == null || destination.isEmpty() ? NONE : destination;
    }

    // The link series is registered at once, so a client that cannot connect reads 0 rather than nothing
    public static WebSocketEventObserver attachToClient(BObject client, String remoteUrl) {
        String[] endpoint = parseUrl(remoteUrl);
        WebSocketEventObserver observer = new WebSocketEventObserver(isObserved(),
                WebSocketEventObservabilityConstants.TYPE_CLIENT, endpoint[0], endpoint[1], endpoint[2]);
        if (observer.enabled) {
            WebSocketEventMetricsUtil.reportLinksActive(observer.context(), 0);
        }
        client.addNativeData(NATIVE_DATA_KEY, observer);
        return observer;
    }

    public static WebSocketEventObserver attachToCaller(BObject caller, SocketAddress localAddress,
                                                        String destinationTemplate) {
        String[] endpoint = socketEndpoint(localAddress);
        WebSocketEventObserver observer = new WebSocketEventObserver(isObserved(),
                WebSocketEventObservabilityConstants.TYPE_LISTENER, endpoint[0], endpoint[1], destinationTemplate);
        caller.addNativeData(NATIVE_DATA_KEY, observer);
        return observer;
    }

    /**
     * Returns the observer attached to a {@code Client} or {@code Caller}, or one that records nothing.
     */
    public static WebSocketEventObserver of(BObject endpoint) {
        try {
            Object observer = endpoint == null ? null : endpoint.getNativeData(NATIVE_DATA_KEY);
            return observer instanceof WebSocketEventObserver webSocketEventObserver ? webSocketEventObserver
                    : disabled();
        } catch (Throwable t) {
            return disabled();
        }
    }

    public static WebSocketEventObserver of(WebSocketConnectionInfo connectionInfo) {
        return connectionInfo == null ? disabled() : of(connectionInfo.getWebSocketEndpoint());
    }

    private static WebSocketEventObserver disabled() {
        return new WebSocketEventObserver(false, WebSocketEventObservabilityConstants.TYPE_CLIENT, NONE, NONE, NONE);
    }

    private static boolean isObserved() {
        return ObserveUtils.isMetricsEnabled();
    }

    public boolean isEnabled() {
        return enabled;
    }

    synchronized boolean isLinkUp() {
        return linkState == LinkState.UP;
    }

    synchronized boolean hasBeenUp() {
        return everUp;
    }

    public synchronized void opened(String connectionChannelId) {
        if (!enabled) {
            return;
        }
        if (linkState == LinkState.UP) {
            if (connectionChannelId == null || connectionChannelId.equals(channelId)) {
                return;
            }
            // The previous connection was replaced before its end was reported; links_active stays at 1
            WebSocketEventMetricsUtil.reportLinkTransition(destinationContext(),
                    WebSocketEventObservabilityConstants.TRANSITION_FAILED, failureType());
        } else {
            WebSocketEventMetricsUtil.reportLinksActive(context(), 1);
        }
        WebSocketEventMetricsUtil.reportLinkTransition(destinationContext(),
                everUp ? WebSocketEventObservabilityConstants.TRANSITION_RECONNECTED
                        : WebSocketEventObservabilityConstants.TRANSITION_OPENED, NONE);
        everUp = true;
        linkState = LinkState.UP;
        channelId = connectionChannelId;
        closeCode = WebSocketEventObservabilityConstants.CLOSE_CODE_NONE;
        failure = null;
    }

    public void connectFailed(Throwable error) {
        if (!enabled) {
            return;
        }
        WebSocketEventMetricsUtil.reportLinkTransition(destinationContext(),
                WebSocketEventObservabilityConstants.TRANSITION_FAILED, errorType(error));
    }

    public void closeCode(int code) {
        if (enabled && closeCode == WebSocketEventObservabilityConstants.CLOSE_CODE_NONE) {
            closeCode = code;
        }
    }

    // The first error is the error.type of an abnormal end
    public void error(Throwable error) {
        if (enabled && failure == null && error != null) {
            failure = errorType(error);
        }
    }

    public synchronized void connectionClosed(String connectionChannelId) {
        if (!enabled || linkState != LinkState.UP) {
            return;
        }
        if (connectionChannelId != null && channelId != null && !connectionChannelId.equals(channelId)) {
            // Already replaced by a reconnect
            return;
        }
        WebSocketEventMetricsUtil.reportLinksActive(context(), -1);
        if (isAbnormalClosure(closeCode)) {
            WebSocketEventMetricsUtil.reportLinkTransition(destinationContext(),
                    WebSocketEventObservabilityConstants.TRANSITION_FAILED, failureType());
        } else {
            WebSocketEventMetricsUtil.reportLinkTransition(destinationContext(),
                    WebSocketEventObservabilityConstants.TRANSITION_CLOSED, NONE);
        }
        linkState = LinkState.DOWN;
    }

    private String failureType() {
        String failureType = failure;
        return failureType != null ? failureType : WebSocketEventObservabilityConstants.ERROR_CONNECTION_CLOSURE;
    }

    static boolean isAbnormalClosure(int closeCode) {
        return closeCode == WebSocketEventObservabilityConstants.CLOSE_CODE_NONE
                || closeCode == WebSocketEventObservabilityConstants.CLOSE_CODE_ABNORMAL
                || closeCode == WebSocketEventObservabilityConstants.CLOSE_CODE_INTERNAL_ERROR
                || closeCode == WebSocketEventObservabilityConstants.CLOSE_CODE_TLS_FAILURE;
    }

    public void received(String outcome, String reason, String handlerName, long bytes) {
        if (!enabled) {
            return;
        }
        WebSocketEventMetricsUtil.reportEventStage(destinationContext(),
                WebSocketEventObservabilityConstants.STAGE_RECEIVED, outcome, reason, handlerName);
        WebSocketEventMetricsUtil.reportBytesTransferred(destinationContext(),
                WebSocketEventObservabilityConstants.DIRECTION_INBOUND, bytes);
    }

    public void receivedWithoutHandler(long bytes) {
        received(WebSocketEventObservabilityConstants.OUTCOME_SKIPPED,
                WebSocketEventObservabilityConstants.REASON_NO_HANDLER_MATCHED, NONE, bytes);
    }

    public void receivedAndBound(String handlerName, long startNanos, long bytes) {
        databinding(handlerName, null, startNanos);
        received(WebSocketEventObservabilityConstants.OUTCOME_SUCCESS, NONE, handlerName, bytes);
    }

    public void receivedNotBound(String handlerName, Object error, long startNanos, long bytes) {
        databinding(handlerName, error, startNanos);
        received(WebSocketEventObservabilityConstants.OUTCOME_SKIPPED,
                WebSocketEventObservabilityConstants.REASON_VALIDATION_FAILED, handlerName, bytes);
    }

    public void published(boolean success, long bytes) {
        if (!enabled) {
            return;
        }
        WebSocketEventMetricsUtil.reportEventStage(destinationContext(),
                WebSocketEventObservabilityConstants.STAGE_PUBLISHED,
                success ? WebSocketEventObservabilityConstants.OUTCOME_SUCCESS
                        : WebSocketEventObservabilityConstants.OUTCOME_FAILURE, NONE, NONE);
        if (success) {
            WebSocketEventMetricsUtil.reportBytesTransferred(destinationContext(),
                    WebSocketEventObservabilityConstants.DIRECTION_OUTBOUND, bytes);
        }
    }

    public void databinding(String handlerName, Object error, long startNanos) {
        if (!enabled) {
            return;
        }
        WebSocketEventMetricsUtil.reportDatabindingDuration(destinationContext(), handlerName,
                error instanceof Throwable throwable ? errorType(throwable) : NONE,
                (System.nanoTime() - startNanos) / 1_000_000_000.0);
    }

    private WebSocketEventObserverContext context() {
        return new WebSocketEventObserverContext(type, serverAddress, serverPort);
    }

    private WebSocketEventObserverContext destinationContext() {
        return new WebSocketEventObserverContext(type, serverAddress, serverPort, destination);
    }

    // Lets the runtime's own handler and client call metrics be filtered like the event_* metrics
    public void tagRuntimeContext(ObserverContext context) {
        if (context == null) {
            return;
        }
        context.addTag(WebSocketEventObservabilityConstants.TAG_MODULE,
                WebSocketEventObservabilityConstants.MODULE_WEBSOCKET);
        context.addTag(WebSocketEventObservabilityConstants.TAG_PROTOCOL,
                WebSocketEventObservabilityConstants.PROTOCOL_WEBSOCKET);
        context.addTag(WebSocketEventObservabilityConstants.TAG_TYPE, type);
        context.addTag(WebSocketEventObservabilityConstants.TAG_DESTINATION_TEMPLATE, destination);
        String instanceUrl = WebSocketEventMetricsUtil.getInstanceUrl();
        if (instanceUrl != null) {
            context.addTag(WebSocketEventObservabilityConstants.TAG_INSTANCE_URL, instanceUrl);
        }
    }

    // Never creates a context: one without a span would become the parent of the next observed call on the strand
    public ObserverContext tagRuntimeCall(Environment env) {
        if (!enabled || env == null) {
            return null;
        }
        try {
            ObserverContext context = ObserveUtils.getObserverContextOfCurrentFrame(env);
            tagRuntimeContext(context);
            return context;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Returns the observer context of an upgrade resource run, tagged so that its runtime metrics can be filtered
     * like the {@code event_*} metrics, or {@code null} when nothing is observed.
     */
    public static ObserverContext createUpgradeContext(String destinationTemplate) {
        if (!ObserveUtils.isObservabilityEnabled()) {
            return null;
        }
        ObserverContext context = new ObserverContext();
        new WebSocketEventObserver(true, WebSocketEventObservabilityConstants.TYPE_LISTENER, NONE, NONE,
                destinationTemplate).tagRuntimeContext(context);
        return context;
    }

    /**
     * Returns the observer context of a handler run, tagged so that its runtime metrics can be filtered like the
     * {@code event_*} metrics, or {@code null} when nothing is observed.
     */
    public static ObserverContext createHandlerContext(WebSocketConnectionInfo connectionInfo, String handlerName) {
        if (!ObserveUtils.isObservabilityEnabled() || connectionInfo == null) {
            return null;
        }
        try {
            ObserverContext context = ObserveUtils.isTracingEnabled() ? new WebSocketObserverContext(connectionInfo)
                    : new ObserverContext();
            of(connectionInfo).tagRuntimeContext(context);
            context.addTag(WebSocketEventObservabilityConstants.TAG_HANDLER_NAME, handlerName);
            return context;
        } catch (Throwable t) {
            return null;
        }
    }

    static String errorType(Throwable error) {
        if (error == null) {
            return NONE;
        }
        if (error instanceof BError bError) {
            try {
                String name = TypeUtils.getType(bError).getName();
                return name == null || name.isEmpty() ? WebSocketEventObservabilityConstants.OTHER_ERROR : name;
            } catch (Throwable t) {
                return WebSocketEventObservabilityConstants.OTHER_ERROR;
            }
        }
        String name = error.getClass().getSimpleName();
        return name.isEmpty() ? WebSocketEventObservabilityConstants.OTHER_ERROR : name;
    }

    // User info and the query are never read, so no credential ends up in a tag
    static String[] parseUrl(String url) {
        if (url == null || url.isBlank()) {
            return new String[]{NONE, NONE, NONE};
        }
        try {
            URI uri = URI.create(url.trim());
            String host = uri.getHost();
            if (host == null || host.isEmpty()) {
                return new String[]{NONE, NONE, NONE};
            }
            if (host.startsWith("[") && host.endsWith("]")) {
                host = host.substring(1, host.length() - 1);
            }
            String port = uri.getPort() > 0 ? String.valueOf(uri.getPort())
                    : WebSocketEventObservabilityConstants.SCHEME_WSS.equalsIgnoreCase(uri.getScheme())
                    ? WebSocketEventObservabilityConstants.PORT_WSS : WebSocketEventObservabilityConstants.PORT_WS;
            String path = uri.getRawPath();
            if (path == null || path.isEmpty()) {
                path = "/";
            }
            return new String[]{host.toLowerCase(Locale.ROOT), port, path};
        } catch (IllegalArgumentException e) {
            return new String[]{NONE, NONE, NONE};
        }
    }

    /**
     * Returns the service base path plus the upgrade resource path, with {@code *} and {@code **} for path and rest
     * parameters.
     */
    public static String destinationTemplate(String basePath, String[] resourcePath) {
        StringBuilder template = new StringBuilder(basePath == null || basePath.isEmpty() ? "/" : basePath);
        if (resourcePath == null) {
            return template.toString();
        }
        for (String segment : resourcePath) {
            if (segment == null || segment.isEmpty() || ".".equals(segment)) {
                continue;
            }
            if (template.charAt(template.length() - 1) != '/') {
                template.append('/');
            }
            template.append("^^".equals(segment) ? "**" : "^".equals(segment) ? "*" : segment);
        }
        return template.toString();
    }

    static String[] socketEndpoint(SocketAddress address) {
        if (!(address instanceof InetSocketAddress inetSocketAddress)) {
            return new String[]{NONE, NONE};
        }
        String port = inetSocketAddress.getPort() > 0 ? String.valueOf(inetSocketAddress.getPort()) : NONE;
        InetAddress inetAddress = inetSocketAddress.getAddress();
        String host = inetAddress != null ? inetAddress.getHostAddress() : inetSocketAddress.getHostString();
        if (host == null || host.isEmpty()) {
            return new String[]{NONE, port};
        }
        int zone = host.indexOf('%');
        if (zone > 0) {
            host = host.substring(0, zone);
        }
        return new String[]{host.toLowerCase(Locale.ROOT), port};
    }

    /**
     * Returns the UTF-8 size of a string without encoding it.
     */
    public static long utf8Length(String text) {
        if (text == null) {
            return 0;
        }
        long bytes = 0;
        int length = text.length();
        int i = 0;
        while (i < length) {
            char c = text.charAt(i);
            if (c < 0x80) {
                bytes++;
            } else if (c < 0x800) {
                bytes += 2;
            } else if (Character.isHighSurrogate(c) && i + 1 < length
                    && Character.isLowSurrogate(text.charAt(i + 1))) {
                // A surrogate pair is one code point of four bytes
                bytes += 4;
                i++;
            } else {
                bytes += 3;
            }
            i++;
        }
        return bytes;
    }
}
