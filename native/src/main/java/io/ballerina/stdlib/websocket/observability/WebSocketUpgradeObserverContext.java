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

import io.ballerina.runtime.observability.ObservabilityConstants;
import io.ballerina.runtime.observability.ObserverContext;
import io.ballerina.runtime.observability.tracer.BSpan;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * Observer context of an upgrade resource run. Its span continues the upgrade request's trace and parents the spans
 * of the connection's handlers.
 *
 * @since 2.17.0
 */
class WebSocketUpgradeObserverContext extends ObserverContext {

    private static final Logger log = LoggerFactory.getLogger(WebSocketUpgradeObserverContext.class);

    private final Map<String, String> requestTraceContext;
    private final Map<String, String> spanTags;
    private volatile Map<String, String> upgradeSpanContext = Map.of();

    WebSocketUpgradeObserverContext(Map<String, String> requestTraceContext, Map<String, String> spanTags) {
        this.requestTraceContext = requestTraceContext == null ? Map.of() : Map.copyOf(requestTraceContext);
        this.spanTags = new HashMap<>(spanTags);
        if (!this.requestTraceContext.isEmpty()) {
            addProperty(ObservabilityConstants.PROPERTY_TRACE_PROPERTIES, new HashMap<>(this.requestTraceContext));
        }
    }

    @Override
    public void setSpan(BSpan span) {
        super.setSpan(span);
        if (span == null) {
            return;
        }
        try {
            span.addTags(spanTags);
            Map<String, String> context = WebSocketEventTracingUtil.traceHeadersOf(span.extractContextAsHttpHeaders());
            if (!context.isEmpty()) {
                upgradeSpanContext = Map.copyOf(context);
            }
        } catch (Throwable t) {
            log.debug("Failed to tag a WebSocket upgrade span", t);
        }
    }

    // The upgrade request's context when the upgrade was not traced
    Map<String, String> connectionTraceContext() {
        Map<String, String> context = upgradeSpanContext;
        return context.isEmpty() ? requestTraceContext : context;
    }
}
