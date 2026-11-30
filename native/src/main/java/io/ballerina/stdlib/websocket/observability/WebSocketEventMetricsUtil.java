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

import io.ballerina.runtime.observability.ObserveUtils;
import io.ballerina.runtime.observability.metrics.DefaultMetricRegistry;
import io.ballerina.runtime.observability.metrics.Gauge;
import io.ballerina.runtime.observability.metrics.MetricId;
import io.ballerina.runtime.observability.metrics.StatisticConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetAddress;
import java.time.Duration;

import static io.ballerina.stdlib.websocket.observability.WebSocketEventObservabilityConstants.NONE;

/**
 * Publishes the {@code event_*} metrics of the Observability Standard for Event Integrations.
 *
 * @since 2.17.0
 */
final class WebSocketEventMetricsUtil {

    private static final Logger log = LoggerFactory.getLogger(WebSocketEventMetricsUtil.class);

    private static final StatisticConfig DURATION_STATISTIC_CONFIG = StatisticConfig.builder()
            .percentiles(0.5, 0.75, 0.9, 0.95, 0.99)
            .expiry(Duration.ofMinutes(5))
            .buckets(10)
            .build();
    // A gauge built with no statistic config is emitted as one series; the default config emits twelve
    private static final StatisticConfig[] NO_STATISTICS = new StatisticConfig[0];

    private static volatile String instanceUrl;
    private static volatile boolean instanceUrlResolved;

    private WebSocketEventMetricsUtil() {
    }

    static String getInstanceUrl() {
        if (!instanceUrlResolved) {
            try {
                instanceUrl = InetAddress.getLocalHost().getHostName();
            } catch (Exception e) {
                instanceUrl = null;
            }
            instanceUrlResolved = true;
        }
        return instanceUrl;
    }

    static void reportEventStage(WebSocketEventObserverContext observerContext, String stage, String outcome,
                                 String reason, String handlerName) {
        if (!ObserveUtils.isMetricsEnabled()) {
            return;
        }
        try {
            observerContext.addTag(WebSocketEventObservabilityConstants.TAG_EVENT_STAGE, stage);
            observerContext.addTag(WebSocketEventObservabilityConstants.TAG_EVENT_OUTCOME, outcome);
            observerContext.addTag(WebSocketEventObservabilityConstants.TAG_EVENT_OUTCOME_REASON,
                    reason != null ? reason : NONE);
            observerContext.addTag(WebSocketEventObservabilityConstants.TAG_HANDLER_NAME,
                    handlerName != null ? handlerName : NONE);
            // A WebSocket peer has no consumer groups, partitions or bulk-load phase
            observerContext.addTag(WebSocketEventObservabilityConstants.TAG_CONSUMER_GROUP, NONE);
            observerContext.addTag(WebSocketEventObservabilityConstants.TAG_DESTINATION_PARTITION, NONE);
            observerContext.addTag(WebSocketEventObservabilityConstants.TAG_EVENT_TYPE,
                    WebSocketEventObservabilityConstants.EVENT_TYPE_MESSAGE);
            observerContext.addTag(WebSocketEventObservabilityConstants.TAG_EVENT_BACKFILL, NONE);
            DefaultMetricRegistry.getInstance().counter(new MetricId(
                    WebSocketEventObservabilityConstants.METRIC_EVENTS[0],
                    WebSocketEventObservabilityConstants.METRIC_EVENTS[1], observerContext.getAllTags())).increment();
        } catch (Throwable t) {
            log.debug("Failed to report the event stage metric", t);
        }
    }

    static void reportBytesTransferred(WebSocketEventObserverContext observerContext, String direction, long bytes) {
        if (!ObserveUtils.isMetricsEnabled() || bytes <= 0) {
            return;
        }
        try {
            observerContext.addTag(WebSocketEventObservabilityConstants.TAG_DIRECTION, direction);
            DefaultMetricRegistry.getInstance().counter(new MetricId(
                    WebSocketEventObservabilityConstants.METRIC_EVENT_BYTES_TRANSFERRED[0],
                    WebSocketEventObservabilityConstants.METRIC_EVENT_BYTES_TRANSFERRED[1],
                    observerContext.getAllTags())).increment(bytes);
        } catch (Throwable t) {
            log.debug("Failed to report the bytes transferred metric", t);
        }
    }

    static void reportDatabindingDuration(WebSocketEventObserverContext observerContext, String handlerName,
                                          String errorType, double durationSecs) {
        if (!ObserveUtils.isMetricsEnabled()) {
            return;
        }
        try {
            observerContext.addTag(WebSocketEventObservabilityConstants.TAG_HANDLER_NAME,
                    handlerName != null ? handlerName : NONE);
            observerContext.addTag(WebSocketEventObservabilityConstants.TAG_ERROR_TYPE, errorType);
            DefaultMetricRegistry.getInstance().gauge(new MetricId(
                    WebSocketEventObservabilityConstants.METRIC_DATABINDING_DURATION[0],
                    WebSocketEventObservabilityConstants.METRIC_DATABINDING_DURATION[1],
                    observerContext.getAllTags()), DURATION_STATISTIC_CONFIG).setValue(durationSecs);
        } catch (Throwable t) {
            log.debug("Failed to report the databinding duration metric", t);
        }
    }

    // A delta of 0 only registers the series
    static void reportLinksActive(WebSocketEventObserverContext observerContext, int delta) {
        if (!ObserveUtils.isMetricsEnabled()) {
            return;
        }
        try {
            observerContext.addTag(WebSocketEventObservabilityConstants.TAG_LINK_KIND,
                    WebSocketEventObservabilityConstants.LINK_CONNECTION);
            // The standard sets destination.template to none for a connection
            observerContext.addTag(WebSocketEventObservabilityConstants.TAG_DESTINATION_TEMPLATE, NONE);
            Gauge gauge = DefaultMetricRegistry.getInstance().gauge(new MetricId(
                    WebSocketEventObservabilityConstants.METRIC_LINKS_ACTIVE[0],
                    WebSocketEventObservabilityConstants.METRIC_LINKS_ACTIVE[1],
                    observerContext.getAllTags()), NO_STATISTICS);
            if (delta > 0) {
                gauge.increment();
            } else if (delta < 0) {
                gauge.decrement();
            }
        } catch (Throwable t) {
            log.debug("Failed to report the links active metric", t);
        }
    }

    static void reportLinkTransition(WebSocketEventObserverContext observerContext, String transition,
                                     String errorType) {
        if (!ObserveUtils.isMetricsEnabled()) {
            return;
        }
        try {
            observerContext.addTag(WebSocketEventObservabilityConstants.TAG_LINK_KIND,
                    WebSocketEventObservabilityConstants.LINK_CONNECTION);
            observerContext.addTag(WebSocketEventObservabilityConstants.TAG_LINK_TRANSITION, transition);
            observerContext.addTag(WebSocketEventObservabilityConstants.TAG_ERROR_TYPE,
                    errorType != null ? errorType : NONE);
            DefaultMetricRegistry.getInstance().counter(new MetricId(
                    WebSocketEventObservabilityConstants.METRIC_LINK_TRANSITIONS[0],
                    WebSocketEventObservabilityConstants.METRIC_LINK_TRANSITIONS[1],
                    observerContext.getAllTags())).increment();
        } catch (Throwable t) {
            log.debug("Failed to report the link transitions metric", t);
        }
    }
}
