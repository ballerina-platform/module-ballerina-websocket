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

/**
 * Metric names, tag keys and tag values of the Observability Standard for Event Integrations.
 *
 * @since 2.17.0
 */
public final class WebSocketEventObservabilityConstants {

    static final String[] METRIC_EVENTS = {"event_total", "Events finishing each stage of their lifecycle"};
    static final String[] METRIC_EVENT_BYTES_TRANSFERRED = {
            "event_bytes_transferred_total", "Total payload bytes moved"};
    static final String[] METRIC_DATABINDING_DURATION = {
            "event_databinding_duration_seconds", "Time taken to bind received payloads to the handler's type"};
    static final String[] METRIC_LINKS_ACTIVE = {
            "event_links_active", "WebSocket connections that are currently open"};
    static final String[] METRIC_LINK_TRANSITIONS = {
            "event_link_transitions_total", "Changes to the WebSocket connections: opened, closed, failed, "
            + "reconnected"};

    // Universal tags
    static final String TAG_ERROR_TYPE = "error.type";
    static final String TAG_SERVER_ADDRESS = "server.address";
    static final String TAG_SERVER_PORT = "server.port";

    // Identity tags
    static final String TAG_MODULE = "module";
    static final String TAG_PROTOCOL = "protocol";
    static final String TAG_TYPE = "type";
    static final String TAG_DIRECTION = "direction";
    // Added only to the runtime's own metrics, not to the event_* metrics
    static final String TAG_INSTANCE_URL = "host";

    // Destination tags
    static final String TAG_DESTINATION_TEMPLATE = "destination.template";
    static final String TAG_DESTINATION_KIND = "destination.kind";
    static final String TAG_DESTINATION_NAME = "destination.name";
    static final String TAG_CONSUMER_GROUP = "consumer.group";
    static final String TAG_DESTINATION_PARTITION = "destination.partition";

    // Classification tags
    static final String TAG_EVENT_STAGE = "event.stage";
    static final String TAG_EVENT_OUTCOME = "event.outcome";
    static final String TAG_EVENT_OUTCOME_REASON = "event.outcome_reason";
    static final String TAG_HANDLER_NAME = "handler.name";
    static final String TAG_EVENT_TYPE = "event.type";
    static final String TAG_EVENT_BACKFILL = "event.backfill";
    static final String TAG_LINK_KIND = "link.kind";
    static final String TAG_LINK_TRANSITION = "link.transition";

    // Event-scoped tags, recorded on spans only
    static final String TAG_EVENT_SIZE = "event.size";
    static final String TAG_CONNECTION_ID = "websocket.connection_id";

    public static final String NONE = "none";
    static final String OTHER_ERROR = "_OTHER";

    static final String MODULE_WEBSOCKET = "websocket";
    static final String PROTOCOL_WEBSOCKET = "websocket";
    static final String TYPE_CLIENT = "client";
    static final String TYPE_LISTENER = "listener";
    static final String DESTINATION_KIND_ENDPOINT = "endpoint";
    static final String EVENT_TYPE_MESSAGE = "message";

    static final String DIRECTION_INBOUND = "inbound";
    static final String DIRECTION_OUTBOUND = "outbound";

    static final String STAGE_RECEIVED = "received";
    static final String STAGE_PUBLISHED = "published";

    static final String OUTCOME_SUCCESS = "success";
    static final String OUTCOME_FAILURE = "failure";
    static final String OUTCOME_SKIPPED = "skipped";

    static final String REASON_NO_HANDLER_MATCHED = "no_handler_matched";
    static final String REASON_VALIDATION_FAILED = "validation_failed";

    static final String LINK_CONNECTION = "connection";
    static final String TRANSITION_OPENED = "opened";
    static final String TRANSITION_CLOSED = "closed";
    static final String TRANSITION_FAILED = "failed";
    static final String TRANSITION_RECONNECTED = "reconnected";

    static final String ERROR_CONNECTION_CLOSURE = "ConnectionClosureError";

    // RFC 6455 close codes that mean the connection failed
    static final int CLOSE_CODE_NONE = -1;
    static final int CLOSE_CODE_ABNORMAL = 1006;
    static final int CLOSE_CODE_INTERNAL_ERROR = 1011;
    static final int CLOSE_CODE_TLS_FAILURE = 1015;

    static final String SCHEME_WSS = "wss";
    static final String PORT_WS = "80";
    static final String PORT_WSS = "443";

    private WebSocketEventObservabilityConstants() {
    }
}
