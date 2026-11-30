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
import io.ballerina.runtime.api.values.BObject;
import io.ballerina.runtime.observability.ObserveUtils;
import io.ballerina.runtime.observability.ObserverContext;
import io.ballerina.runtime.observability.tracer.BSpan;
import io.ballerina.stdlib.http.transport.contract.Constants;
import io.ballerina.stdlib.http.transport.message.HttpCarbonMessage;
import io.ballerina.stdlib.websocket.WebSocketConstants;
import io.ballerina.stdlib.websocket.server.WebSocketConnectionInfo;
import io.netty.handler.codec.http.HttpHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.SocketAddress;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Tags the spans of client calls and handlers, and joins the spans of one connection into one trace. Frames carry no
 * headers, so the trace context travels once, on the upgrade request.
 *
 * @since 2.17.0
 */
public final class WebSocketEventTracingUtil {

    private static final Logger log = LoggerFactory.getLogger(WebSocketEventTracingUtil.class);

    private static final String TRACEPARENT = "traceparent";
    private static final String TRACESTATE = "tracestate";
    private static final List<String> TRACE_HEADERS = List.of(TRACEPARENT, TRACESTATE, "baggage");
    private static final String UPGRADE_CONTEXT_PROPERTY = "WebSocketUpgradeObserverContext";

    private WebSocketEventTracingUtil() {
    }

    public static Map<String, String> currentTraceHeaders(Environment env) {
        if (!ObserveUtils.isTracingEnabled() || env == null) {
            return Map.of();
        }
        try {
            BSpan span = spanOf(ObserveUtils.getObserverContextOfCurrentFrame(env));
            return span == null ? Map.of() : traceHeadersOf(span.extractContextAsHttpHeaders());
        } catch (Throwable t) {
            log.debug("Failed to read the trace context for a WebSocket handshake", t);
            return Map.of();
        }
    }

    // Call before the call yields, as the context belongs to the calling strand
    public static ObserverContext startCall(Environment env, BObject endpoint) {
        WebSocketEventObserver observer = WebSocketEventObserver.of(endpoint);
        ObserverContext context = observer.tagRuntimeCall(env);
        BSpan span = spanOf(context);
        if (span != null) {
            try {
                Map<String, String> tags = standardSpanTags(observer);
                putConnectionId(tags, endpoint);
                span.addTags(tags);
            } catch (Throwable t) {
                log.debug("Failed to tag a WebSocket call", t);
            }
        }
        return context;
    }

    public static void traceMessage(ObserverContext context, long size) {
        BSpan span = spanOf(context);
        if (span == null) {
            return;
        }
        try {
            Map<String, String> tags = new HashMap<>();
            tags.put(WebSocketEventObservabilityConstants.TAG_EVENT_TYPE,
                    WebSocketEventObservabilityConstants.EVENT_TYPE_MESSAGE);
            tags.put(WebSocketEventObservabilityConstants.TAG_EVENT_SIZE, String.valueOf(size));
            span.addTags(tags);
        } catch (Throwable t) {
            log.debug("Failed to tag a WebSocket message", t);
        }
    }

    public static ObserverContext createUpgradeContext(HttpCarbonMessage request, String destinationTemplate) {
        if (!ObserveUtils.isObservabilityEnabled() || request == null) {
            return null;
        }
        try {
            Object localAddress = request.getProperty(Constants.LOCAL_ADDRESS);
            String[] endpoint = WebSocketEventObserver.socketEndpoint(
                    localAddress instanceof SocketAddress socketAddress ? socketAddress : null);
            WebSocketEventObserver observer = new WebSocketEventObserver(true,
                    WebSocketEventObservabilityConstants.TYPE_LISTENER, endpoint[0], endpoint[1],
                    destinationTemplate);
            WebSocketUpgradeObserverContext context = new WebSocketUpgradeObserverContext(
                    traceHeadersOf(request.getHeaders()), standardSpanTags(observer));
            observer.tagRuntimeContext(context);
            request.setProperty(UPGRADE_CONTEXT_PROPERTY, context);
            return context;
        } catch (Throwable t) {
            log.debug("Failed to create the observer context of a WebSocket upgrade", t);
            return null;
        }
    }

    public static Map<String, String> connectionTraceContextOf(HttpCarbonMessage request) {
        try {
            Object context = request == null ? null : request.getProperty(UPGRADE_CONTEXT_PROPERTY);
            return context instanceof WebSocketUpgradeObserverContext upgradeContext
                    ? upgradeContext.connectionTraceContext() : Map.of();
        } catch (Throwable t) {
            return Map.of();
        }
    }

    public static ObserverContext createHandlerContext(WebSocketConnectionInfo connectionInfo, String handlerName) {
        if (!ObserveUtils.isObservabilityEnabled() || connectionInfo == null) {
            return null;
        }
        try {
            WebSocketEventObserver observer = WebSocketEventObserver.of(connectionInfo);
            ObserverContext context;
            if (ObserveUtils.isTracingEnabled()) {
                Map<String, String> spanTags = standardSpanTags(observer);
                putConnectionId(spanTags, connectionInfo.getWebSocketEndpoint());
                context = new WebSocketHandlerObserverContext(connectionInfo, spanTags,
                        observer.getConnectionTraceContext());
            } else {
                context = new ObserverContext();
            }
            observer.tagRuntimeContext(context);
            context.addTag(WebSocketEventObservabilityConstants.TAG_HANDLER_NAME, handlerName);
            return context;
        } catch (Throwable t) {
            log.debug("Failed to create the observer context of a WebSocket handler", t);
            return null;
        }
    }

    static Map<String, String> standardSpanTags(WebSocketEventObserver observer) {
        Map<String, String> tags = new HashMap<>();
        tags.put(WebSocketEventObservabilityConstants.TAG_SERVER_ADDRESS, observer.getServerAddress());
        tags.put(WebSocketEventObservabilityConstants.TAG_SERVER_PORT, observer.getServerPort());
        tags.put(WebSocketEventObservabilityConstants.TAG_DESTINATION_KIND,
                WebSocketEventObservabilityConstants.DESTINATION_KIND_ENDPOINT);
        tags.put(WebSocketEventObservabilityConstants.TAG_DESTINATION_NAME, observer.getDestination());
        return tags;
    }

    private static void putConnectionId(Map<String, String> tags, BObject endpoint) {
        try {
            Object connectionId = endpoint == null ? null
                    : endpoint.getNativeData(WebSocketConstants.CONNECTION_ID_FIELD);
            if (connectionId instanceof String id && !id.isEmpty()) {
                tags.put(WebSocketEventObservabilityConstants.TAG_CONNECTION_ID, id);
            }
        } catch (Throwable t) {
            // The tag is optional
        }
    }

    static Map<String, String> traceHeadersOf(HttpHeaders headers) {
        return headers == null ? Map.of() : traceHeadersOf(headers::get);
    }

    static Map<String, String> traceHeadersOf(Map<String, String> headers) {
        return headers == null ? Map.of() : traceHeadersOf(headers::get);
    }

    // Empty when there is no traceparent
    private static Map<String, String> traceHeadersOf(Function<String, String> header) {
        Map<String, String> traceHeaders = new HashMap<>();
        if (header.apply(TRACEPARENT) == null) {
            return traceHeaders;
        }
        for (String key : TRACE_HEADERS) {
            String value = header.apply(key);
            if (value != null && !value.isEmpty()) {
                traceHeaders.put(key, value);
            }
        }
        return traceHeaders;
    }

    // Headers the application set win; header names compare case-insensitively
    public static Map<String, String> withTraceHeaders(Map<String, String> headers, Map<String, String> traceHeaders) {
        Map<String, String> merged = new HashMap<>();
        if (headers != null) {
            merged.putAll(headers);
        }
        if (traceHeaders == null || traceHeaders.isEmpty()) {
            return merged;
        }
        // A tracestate belongs to its traceparent, so it is not inherited when the application chose another trace
        boolean ownTraceparent = hasHeader(merged, TRACEPARENT);
        traceHeaders.forEach((key, value) -> {
            if (!hasHeader(merged, key) && !(ownTraceparent && TRACESTATE.equalsIgnoreCase(key))) {
                merged.put(key, value);
            }
        });
        return merged;
    }

    private static boolean hasHeader(Map<String, String> headers, String name) {
        return headers.keySet().stream().anyMatch(existing -> existing.equalsIgnoreCase(name));
    }

    static BSpan spanOf(ObserverContext context) {
        return context == null || !ObserveUtils.isTracingEnabled() ? null : context.getSpan();
    }
}
