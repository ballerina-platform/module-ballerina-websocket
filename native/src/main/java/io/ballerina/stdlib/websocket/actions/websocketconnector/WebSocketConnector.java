/*
 * Copyright (c) 2019, WSO2 Inc. (http://www.wso2.org) All Rights Reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.ballerina.stdlib.websocket.actions.websocketconnector;

import io.ballerina.runtime.api.Environment;
import io.ballerina.runtime.api.utils.TypeUtils;
import io.ballerina.runtime.api.values.BArray;
import io.ballerina.runtime.api.values.BObject;
import io.ballerina.runtime.api.values.BString;
import io.ballerina.stdlib.http.transport.contract.websocket.WebSocketWriteTimeOutListener;
import io.ballerina.stdlib.websocket.ModuleUtils;
import io.ballerina.stdlib.websocket.WebSocketConstants;
import io.ballerina.stdlib.websocket.WebSocketUtil;
import io.ballerina.stdlib.websocket.observability.WebSocketEventObserver;
import io.ballerina.stdlib.websocket.observability.WebSocketEventTracingUtil;
import io.ballerina.stdlib.websocket.observability.WebSocketObservabilityConstants;
import io.ballerina.stdlib.websocket.observability.WebSocketObservabilityUtil;
import io.ballerina.stdlib.websocket.server.WebSocketConnectionInfo;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.util.CharsetUtil;
import io.netty.util.concurrent.ImmediateEventExecutor;
import io.netty.util.concurrent.PromiseCombiner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.ballerina.stdlib.websocket.WebSocketConstants.SYNC_CLIENT;

/**
 * Utilities related to websocket connector actions.
 */
public class WebSocketConnector {
    private static final Logger log = LoggerFactory.getLogger(WebSocketConnector.class);

    public static Object writeTextMessage(Environment env, BObject wsConnection, BString text) {
        WebSocketEventObserver eventObserver = WebSocketEventObserver.of(wsConnection);
        long messageBytes = eventObserver.isEnabled() ? WebSocketEventObserver.utf8Length(text.getValue()) : 0;
        WebSocketEventTracingUtil.traceMessage(WebSocketEventTracingUtil.startCall(env, wsConnection), messageBytes);
        return env.yieldAndRun(() -> {
            CompletableFuture<Object> balFuture = new CompletableFuture<>();
            AtomicBoolean textCallbackCompleted = new AtomicBoolean(false);
            PromiseCombiner promiseCombiner = new PromiseCombiner(ImmediateEventExecutor.INSTANCE);
            WebSocketConnectionInfo connectionInfo = (WebSocketConnectionInfo) wsConnection
                    .getNativeData(WebSocketConstants.NATIVE_DATA_WEBSOCKET_CONNECTION_INFO);
            WebSocketObservabilityUtil
                    .observeResourceInvocation(env, connectionInfo, WebSocketConstants.WRITE_TEXT_MESSAGE);
            ByteBuf byteBuf = null;
            ByteBuf lastSlice = null;
            try {
                setWriteTimeoutHandler(wsConnection, balFuture, textCallbackCompleted, connectionInfo);
                byteBuf = fromText(text.getValue());
                int noBytes = byteBuf.readableBytes();
                int index = 0;
                final int size = (int) connectionInfo.getWebSocketEndpoint()
                        .getNativeData(WebSocketConstants.NATIVE_DATA_MAX_FRAME_SIZE);
                while (index < noBytes - size) {
                    ByteBuf slice = null;
                    try {
                        slice = byteBuf.retainedSlice(index, size);
                        String chunk = slice.toString(CharsetUtil.UTF_8);
                        ChannelFuture future = connectionInfo.getWebSocketConnection().pushText(chunk, false);
                        promiseCombiner.add(future);
                        index += size;
                    } finally {
                        release(slice);
                    }
                }
                lastSlice = byteBuf.retainedSlice(index, noBytes - index);
                String chunk = lastSlice.toString(CharsetUtil.UTF_8);
                ChannelFuture future = connectionInfo.getWebSocketConnection().pushText(chunk, true);
                promiseCombiner.add(future);
                promiseCombiner.finish(connectionInfo.getWebSocketConnection().getChannel().newPromise()
                        .addListener((ChannelFutureListener) channelFuture -> {
                            removeWriteTimeoutHandler(wsConnection, connectionInfo);
                            if (channelFuture.isSuccess()) {
                                WebSocketUtil.handleWebSocketCallback(balFuture, channelFuture, log, connectionInfo,
                                        textCallbackCompleted);
                                WebSocketObservabilityUtil
                                        .observeSend(WebSocketObservabilityConstants.MESSAGE_TYPE_TEXT, connectionInfo);
                                eventObserver.published(true, messageBytes);
                            } else {
                                if (WebSocketUtil.hasRetryConfig(wsConnection) && !textCallbackCompleted.get()) {
                                    // The retry listener records whether the message is sent in the end
                                    if (!WebSocketUtil.reconnectForWrite(connectionInfo, balFuture,
                                            textCallbackCompleted, text.getValue(), null)) {
                                        eventObserver.published(false, 0);
                                    }
                                } else {
                                    eventObserver.published(false, 0);
                                    if (!textCallbackCompleted.get()) {
                                        WebSocketUtil.setCallbackFunctionBehaviour(connectionInfo, balFuture,
                                                future.cause(), textCallbackCompleted);
                                    }
                                }
                            }
                        }));
            } catch (IllegalAccessException | IllegalStateException e) {
                log.error("Error occurred when pushing text data", e);
                WebSocketObservabilityUtil.observeError(WebSocketObservabilityUtil.getConnectionInfo(wsConnection),
                        WebSocketObservabilityConstants.ERROR_TYPE_MESSAGE_SENT,
                        WebSocketObservabilityConstants.MESSAGE_TYPE_TEXT, e.getMessage());
                eventObserver.published(false, 0);
                WebSocketUtil.setCallbackFunctionBehaviour(connectionInfo, balFuture, e, textCallbackCompleted);
            } finally {
                release(byteBuf);
                release(lastSlice);
            }
            return ModuleUtils.getResult(balFuture);
        });
    }

    public static void setWriteTimeoutHandler(BObject wsConnection, CompletableFuture<Object> balFuture,
                                               AtomicBoolean textCallbackCompleted, 
                                               WebSocketConnectionInfo connectionInfo) throws IllegalAccessException {
        if (TypeUtils.getType(wsConnection).getName().equals(SYNC_CLIENT)) {
            long writeTimeoutInSeconds = WebSocketUtil.findTimeoutInSeconds(
                    connectionInfo.getWebSocketEndpoint().getMapValue(WebSocketConstants.CLIENT_ENDPOINT_CONFIG),
                    WebSocketConstants.CLIENT_WRITE_TIMEOUT, 0);
            if (writeTimeoutInSeconds > 0) {
                WebSocketWriteTimeOutListener writeTimeOutListener = new WriteTimeOutListener(balFuture,
                        textCallbackCompleted);
                connectionInfo.getWebSocketConnection().addWriteIdleStateHandler(writeTimeOutListener,
                        writeTimeoutInSeconds);
            }
        }
    }

    public static void release(ByteBuf byteBuf) {
        if (byteBuf != null) {
            byteBuf.release();
        }
    }

    public static ByteBuf fromText(String text) {
        if (text == null || text.isEmpty()) {
            return Unpooled.EMPTY_BUFFER;
        } else {
            return Unpooled.copiedBuffer(text, CharsetUtil.UTF_8);
        }
    }

    public static ByteBuf fromByteArray(ByteBuffer buffer) {
        return Unpooled.wrappedBuffer(buffer);
    }

    public static Object writeBinaryMessage(Environment env, BObject wsConnection, BArray binaryData) {
        WebSocketEventObserver eventObserver = WebSocketEventObserver.of(wsConnection);
        long messageBytes = binaryData.size();
        WebSocketEventTracingUtil.traceMessage(WebSocketEventTracingUtil.startCall(env, wsConnection), messageBytes);
        return env.yieldAndRun(() -> {
            CompletableFuture<Object> balFuture = new CompletableFuture<>();
            WebSocketConnectionInfo connectionInfo = (WebSocketConnectionInfo) wsConnection
                    .getNativeData(WebSocketConstants.NATIVE_DATA_WEBSOCKET_CONNECTION_INFO);
            AtomicBoolean binaryCallbackCompleted = new AtomicBoolean(false);
            PromiseCombiner promiseCombiner = new PromiseCombiner(ImmediateEventExecutor.INSTANCE);
            WebSocketObservabilityUtil
                    .observeResourceInvocation(env, connectionInfo, WebSocketConstants.WRITE_BINARY_MESSAGE);
            ByteBuf byteBuf = null;
            ByteBuf lastSlice = null;
            try {
                setWriteTimeoutHandler(wsConnection, balFuture, binaryCallbackCompleted, connectionInfo);
                byteBuf = fromByteArray(ByteBuffer.wrap(binaryData.getBytes()));
                int noBytes = byteBuf.readableBytes();
                int index = 0;
                final int size = (int) connectionInfo.getWebSocketEndpoint()
                        .getNativeData(WebSocketConstants.NATIVE_DATA_MAX_FRAME_SIZE);
                while (index < noBytes - size) {
                    ByteBuf slice = null;
                    try {
                        slice = byteBuf.retainedSlice(index, size);
                        byte[] chunk = getByteChunk(size, slice);
                        ChannelFuture future = connectionInfo.getWebSocketConnection()
                                .pushBinary(ByteBuffer.wrap(chunk), false);
                        promiseCombiner.add(future);
                        index += size;
                    } finally {
                        release(slice);
                    }
                }
                lastSlice = byteBuf.retainedSlice(index, noBytes - index);
                byte[] finalChunk = getByteChunk(noBytes - index, lastSlice);
                ChannelFuture webSocketChannelFuture = connectionInfo.getWebSocketConnection()
                        .pushBinary(ByteBuffer.wrap(finalChunk), true);
                promiseCombiner.add(webSocketChannelFuture);
                promiseCombiner.finish(connectionInfo.getWebSocketConnection().getChannel().newPromise()
                        .addListener((ChannelFutureListener) future -> {
                            removeWriteTimeoutHandler(wsConnection, connectionInfo);
                            if (future.isSuccess()) {
                                WebSocketUtil.handleWebSocketCallback(balFuture, future, log, connectionInfo,
                                        binaryCallbackCompleted);
                                WebSocketObservabilityUtil
                                        .observeSend(WebSocketObservabilityConstants.MESSAGE_TYPE_BINARY,
                                                connectionInfo);
                                eventObserver.published(true, messageBytes);
                            } else {
                                if (WebSocketUtil.hasRetryConfig(wsConnection) && !binaryCallbackCompleted.get()) {
                                    // The retry listener records whether the message is sent in the end
                                    if (!WebSocketUtil.reconnectForWrite(connectionInfo, balFuture,
                                            binaryCallbackCompleted, null, binaryData)) {
                                        eventObserver.published(false, 0);
                                    }
                                } else {
                                    eventObserver.published(false, 0);
                                    if (!binaryCallbackCompleted.get()) {
                                        WebSocketUtil.setCallbackFunctionBehaviour(connectionInfo, balFuture,
                                                future.cause(), binaryCallbackCompleted);
                                    }
                                }
                            }
                        }));
            } catch (IllegalAccessException | IllegalStateException e) {
                log.error("Error occurred when pushing binary data", e);
                WebSocketObservabilityUtil.observeError(WebSocketObservabilityUtil.getConnectionInfo(wsConnection),
                        WebSocketObservabilityConstants.ERROR_TYPE_MESSAGE_SENT,
                        WebSocketObservabilityConstants.MESSAGE_TYPE_BINARY, e.getMessage());
                eventObserver.published(false, 0);
                WebSocketUtil.setCallbackFunctionBehaviour(connectionInfo, balFuture, e, binaryCallbackCompleted);
            } finally {
                release(byteBuf);
                release(lastSlice);
            }
            return ModuleUtils.getResult(balFuture);
        });
    }

    public static void removeWriteTimeoutHandler(BObject wsConnection, WebSocketConnectionInfo connectionInfo)
            throws IllegalAccessException {
        if (TypeUtils.getType(wsConnection).getName().equals(SYNC_CLIENT)) {
            connectionInfo.getWebSocketConnection().removeWriteIdleStateHandler();
        }
    }

    public static byte[] getByteChunk(int size, ByteBuf slice) {
        byte[] chunk = new byte[size];
        slice.getBytes(0, chunk);
        return chunk;
    }

    public static Object ping(Environment env, BObject wsConnection, BArray binaryData) {
        WebSocketEventTracingUtil.startCall(env, wsConnection);
        return env.yieldAndRun(() -> {
            CompletableFuture<Object> balFuture = new CompletableFuture<>();
            WebSocketConnectionInfo connectionInfo = (WebSocketConnectionInfo) wsConnection
                    .getNativeData(WebSocketConstants.NATIVE_DATA_WEBSOCKET_CONNECTION_INFO);
            AtomicBoolean pingCallbackCompleted = new AtomicBoolean(false);
            WebSocketObservabilityUtil.observeResourceInvocation(env, connectionInfo,
                    WebSocketConstants.RESOURCE_NAME_PING);
            try {
                ChannelFuture future = connectionInfo.getWebSocketConnection()
                        .ping(ByteBuffer.wrap(binaryData.getBytes()));
                WebSocketUtil.handlePingWebSocketCallback(balFuture, future, log, connectionInfo,
                        pingCallbackCompleted);
                WebSocketObservabilityUtil.observeSend(WebSocketObservabilityConstants.MESSAGE_TYPE_PING,
                        connectionInfo);
            } catch (Exception e) {
                log.error("Error occurred when pinging", e);
                WebSocketObservabilityUtil.observeError(WebSocketObservabilityUtil.getConnectionInfo(wsConnection),
                        WebSocketObservabilityConstants.ERROR_TYPE_MESSAGE_SENT,
                        WebSocketObservabilityConstants.MESSAGE_TYPE_PING,
                        e.getMessage());
                WebSocketUtil.setCallbackFunctionBehaviour(connectionInfo, balFuture, e, pingCallbackCompleted);
            }
            return ModuleUtils.getResult(balFuture);
        });
    }

    public static Object pong(Environment env, BObject wsConnection, BArray binaryData) {
        WebSocketEventTracingUtil.startCall(env, wsConnection);
        return env.yieldAndRun(() -> {
            CompletableFuture<Object> balFuture = new CompletableFuture<>();
            WebSocketConnectionInfo connectionInfo = (WebSocketConnectionInfo) wsConnection
                    .getNativeData(WebSocketConstants.NATIVE_DATA_WEBSOCKET_CONNECTION_INFO);
            AtomicBoolean pongCallbackCompleted = new AtomicBoolean(false);
            WebSocketObservabilityUtil.observeResourceInvocation(env, connectionInfo,
                    WebSocketConstants.RESOURCE_NAME_PONG);
            try {
                ChannelFuture future = connectionInfo.getWebSocketConnection()
                        .pong(ByteBuffer.wrap(binaryData.getBytes()));
                WebSocketUtil.handleWebSocketCallback(balFuture, future, log, connectionInfo, pongCallbackCompleted);
                WebSocketObservabilityUtil.observeSend(WebSocketObservabilityConstants.MESSAGE_TYPE_PONG,
                        connectionInfo);
            } catch (Exception e) {
                log.error("Error occurred when ponging", e);
                WebSocketObservabilityUtil.observeError(WebSocketObservabilityUtil.getConnectionInfo(wsConnection),
                        WebSocketObservabilityConstants.ERROR_TYPE_MESSAGE_SENT,
                        WebSocketObservabilityConstants.MESSAGE_TYPE_PONG,
                        e.getMessage());
                WebSocketUtil.setCallbackFunctionBehaviour(connectionInfo, balFuture, e, pongCallbackCompleted);
            }
            return ModuleUtils.getResult(balFuture);
        });
    }

    private WebSocketConnector() {}
}
