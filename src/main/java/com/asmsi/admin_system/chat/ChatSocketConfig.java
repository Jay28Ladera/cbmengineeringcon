package com.asmsi.admin_system.chat;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

/**
 * The live chat connection: STOMP over SockJS at /chat-ws, with the simple in-memory broker.
 * Kept small (few threads, small buffers) so the portal stays within Render's 512 MB.
 * Signing in is checked by Spring Security on the handshake; the page's own origin is always allowed.
 */
@Configuration
@EnableWebSocketMessageBroker
public class ChatSocketConfig implements WebSocketMessageBrokerConfigurer {

    @Value("${app.base-url:}")
    private String baseUrl;

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        var endpoint = registry.addEndpoint("/chat-ws");
        String origin = baseUrl == null ? "" : baseUrl.strip().replaceAll("/+$", "");
        if (!origin.isEmpty()) endpoint.setAllowedOriginPatterns(origin);
        endpoint.withSockJS().setHeartbeatTime(25_000).setDisconnectDelay(5_000).setClientLibraryUrl("/webjars/sockjs-client/1.5.1/sockjs.min.js");
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.setApplicationDestinationPrefixes("/app");
        registry.enableSimpleBroker("/topic", "/queue");
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.taskExecutor().corePoolSize(2).maxPoolSize(4);
    }

    @Override
    public void configureClientOutboundChannel(ChannelRegistration registration) {
        registration.taskExecutor().corePoolSize(2).maxPoolSize(4);
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.setMessageSizeLimit(32 * 1024).setSendBufferSizeLimit(256 * 1024).setSendTimeLimit(15_000);
    }
}
