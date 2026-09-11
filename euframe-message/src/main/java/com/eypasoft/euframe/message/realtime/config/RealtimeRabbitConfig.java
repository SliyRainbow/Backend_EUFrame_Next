package com.eypasoft.euframe.message.realtime.config;

import com.eypasoft.euframe.message.realtime.RealtimeMessagingTopology;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.DefaultJackson2JavaTypeMapper;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RealtimeRabbitConfig {

    @Bean
    public Declarables realtimeMessagingDeclarables() {
        TopicExchange events = new TopicExchange(RealtimeMessagingTopology.EXCHANGE, true, false);
        DirectExchange deadLetters = new DirectExchange(RealtimeMessagingTopology.DEAD_LETTER_EXCHANGE, true, false);
        Queue queue = QueueBuilder.durable(RealtimeMessagingTopology.QUEUE)
                .deadLetterExchange(RealtimeMessagingTopology.DEAD_LETTER_EXCHANGE)
                .deadLetterRoutingKey(RealtimeMessagingTopology.DEAD_LETTER_ROUTING_KEY)
                .build();
        Queue deadLetterQueue = QueueBuilder.durable(RealtimeMessagingTopology.DEAD_LETTER_QUEUE).build();
        Binding eventBinding = BindingBuilder.bind(queue).to(events).with(RealtimeMessagingTopology.ROUTING_KEY);
        Binding deadLetterBinding = BindingBuilder.bind(deadLetterQueue).to(deadLetters)
                .with(RealtimeMessagingTopology.DEAD_LETTER_ROUTING_KEY);
        return new Declarables(events, deadLetters, queue, deadLetterQueue, eventBinding, deadLetterBinding);
    }

    @Bean
    public MessageConverter rabbitMessageConverter(ObjectMapper objectMapper) {
        Jackson2JsonMessageConverter converter = new Jackson2JsonMessageConverter(objectMapper);
        DefaultJackson2JavaTypeMapper typeMapper = new DefaultJackson2JavaTypeMapper();
        typeMapper.addTrustedPackages("com.eypasoft.euframe.message.realtime");
        converter.setJavaTypeMapper(typeMapper);
        return converter;
    }
}
