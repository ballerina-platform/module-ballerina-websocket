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
import io.ballerina.runtime.observability.tracer.BSpan;
import io.ballerina.stdlib.websocket.server.WebSocketConnectionInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * Observer context of a traced handler run, parented to the connection's span.
 *
 * @since 2.17.0
 */
class WebSocketHandlerObserverContext extends WebSocketObserverContext {

    private static final Logger log = LoggerFactory.getLogger(WebSocketHandlerObserverContext.class);

    private final Map<String, String> spanTags;

    WebSocketHandlerObserverContext(WebSocketConnectionInfo connectionInfo, Map<String, String> spanTags,
                                    Map<String, String> connectionTraceContext) {
        super(connectionInfo);
        this.spanTags = new HashMap<>(spanTags);
        if (connectionTraceContext != null && !connectionTraceContext.isEmpty()) {
            addProperty(ObservabilityConstants.PROPERTY_TRACE_PROPERTIES, new HashMap<>(connectionTraceContext));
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
        } catch (Throwable t) {
            log.debug("Failed to tag a WebSocket handler span", t);
        }
    }
}
