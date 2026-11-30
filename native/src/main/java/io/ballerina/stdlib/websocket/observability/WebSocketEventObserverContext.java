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

import io.ballerina.runtime.observability.ObserverContext;

import static io.ballerina.stdlib.websocket.observability.WebSocketEventObservabilityConstants.NONE;

/**
 * Observer context of the {@code event_*} metrics, with the identity and server tags.
 *
 * @since 2.17.0
 */
class WebSocketEventObserverContext extends ObserverContext {

    WebSocketEventObserverContext(String type, String serverAddress, String serverPort) {
        addTag(WebSocketEventObservabilityConstants.TAG_MODULE, WebSocketEventObservabilityConstants.MODULE_WEBSOCKET);
        addTag(WebSocketEventObservabilityConstants.TAG_PROTOCOL,
                WebSocketEventObservabilityConstants.PROTOCOL_WEBSOCKET);
        addTag(WebSocketEventObservabilityConstants.TAG_TYPE, type);
        addTag(WebSocketEventObservabilityConstants.TAG_SERVER_ADDRESS, serverAddress != null ? serverAddress : NONE);
        addTag(WebSocketEventObservabilityConstants.TAG_SERVER_PORT, serverPort != null ? serverPort : NONE);
    }

    WebSocketEventObserverContext(String type, String serverAddress, String serverPort, String destination) {
        this(type, serverAddress, serverPort);
        addTag(WebSocketEventObservabilityConstants.TAG_DESTINATION_TEMPLATE,
                destination != null && !destination.isEmpty() ? destination : NONE);
        addTag(WebSocketEventObservabilityConstants.TAG_DESTINATION_KIND,
                WebSocketEventObservabilityConstants.DESTINATION_KIND_ENDPOINT);
    }
}
