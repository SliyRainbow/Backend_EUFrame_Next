package com.eypasoft.euframe.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitDanmakuConfig {

    public static final String DANMAKU_EXCHANGE = "danmaku.exchange";
    public static final String DANMAKU_QUEUE = "danmaku.save.queue";
    public static final String DANMAKU_ROUTING_KEY = "danmaku.save";

    @Bean
    public DirectExchange danmakuExchange() {
        return new DirectExchange(DANMAKU_EXCHANGE);
    }

    @Bean
    public Queue danmakuQueue() {
        return new Queue(DANMAKU_QUEUE, true);
    }

    @Bean
    public Binding danmakuBinding(Queue danmakuQueue, DirectExchange danmakuExchange) {
        return BindingBuilder.bind(danmakuQueue).to(danmakuExchange).with(DANMAKU_ROUTING_KEY);
    }

    @Bean
    public MessageConverter jsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }
}