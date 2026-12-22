package io.lolance.notification.config;

import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.DefaultJackson2JavaTypeMapper;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.amqp.autoconfigure.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitTopologyConfig {

    @Bean
    public Jackson2JsonMessageConverter messageConverter() {
        var converter = new Jackson2JsonMessageConverter();
        // Spring AMQP 4 resolves the target type from the __TypeId__ header, which requires
        // an explicit trust list for our own payloads.
        var typeMapper = new DefaultJackson2JavaTypeMapper();
        typeMapper.setTrustedPackages("java.util", "java.lang", "io.lolance.notification.domain");
        converter.setJavaTypeMapper(typeMapper);
        return converter;
    }

    @Bean
    public org.springframework.amqp.rabbit.core.RabbitAdmin rabbitAdmin(ConnectionFactory connectionFactory) {
        return new org.springframework.amqp.rabbit.core.RabbitAdmin(connectionFactory);
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory, Jackson2JsonMessageConverter converter) {
        var template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(converter);
        template.setObservationEnabled(true);
        return template;
    }

    // Exchanges
    @Bean
    public DirectExchange notifyExchange(NotificationProperties props) {
        return new DirectExchange(props.bus().exchange(), true, false);
    }

    @Bean
    public DirectExchange notifyRetryExchange(NotificationProperties props) {
        return new DirectExchange(props.bus().retryExchange(), true, false);
    }

    // Queues
    @Bean
    public Queue notifySendQueue(NotificationProperties props) {
        return QueueBuilder.durable(props.bus().sendQueue())
                .withArgument("x-dead-letter-exchange", props.bus().retryExchange())
                .withArgument("x-dead-letter-routing-key", "retry.5s")
                .build();
    }

    @Bean
    public Queue notifyRetry5sQueue(NotificationProperties props) {
        return QueueBuilder.durable(props.bus().sendQueue() + ".retry.5s")
                .withArgument("x-dead-letter-exchange", props.bus().exchange())
                .withArgument("x-dead-letter-routing-key", "send")
                .withArgument("x-message-ttl", props.retry().intervalsMs().get(0))
                .build();
    }

    @Bean
    public Queue notifyRetry15sQueue(NotificationProperties props) {
        return QueueBuilder.durable(props.bus().sendQueue() + ".retry.15s")
                .withArgument("x-dead-letter-exchange", props.bus().exchange())
                .withArgument("x-dead-letter-routing-key", "send")
                .withArgument("x-message-ttl", props.retry().intervalsMs().get(1))
                .build();
    }

    @Bean
    public Queue notifyRetry45sQueue(NotificationProperties props) {
        return QueueBuilder.durable(props.bus().sendQueue() + ".retry.45s")
                .withArgument("x-dead-letter-exchange", props.bus().exchange())
                .withArgument("x-dead-letter-routing-key", "send")
                .withArgument("x-message-ttl", props.retry().intervalsMs().get(2))
                .build();
    }

    @Bean
    public Queue notifyRetry2mQueue(NotificationProperties props) {
        return QueueBuilder.durable(props.bus().sendQueue() + ".retry.2m")
                .withArgument("x-dead-letter-exchange", props.bus().exchange())
                .withArgument("x-dead-letter-routing-key", "send")
                .withArgument("x-message-ttl", props.retry().intervalsMs().get(3))
                .build();
    }

    @Bean
    public Queue notifyRetry5mQueue(NotificationProperties props) {
        return QueueBuilder.durable(props.bus().sendQueue() + ".retry.5m")
                .withArgument("x-dead-letter-exchange", props.bus().exchange())
                .withArgument("x-dead-letter-routing-key", "send")
                .withArgument("x-message-ttl", props.retry().intervalsMs().get(4))
                .build();
    }

    @Bean
    public Queue notifyDlqQueue(NotificationProperties props) {
        return QueueBuilder.durable(props.bus().dlq()).build();
    }

    @Bean
    public Queue notifyDigestDelayQueue(NotificationProperties props) {
        // No queue-level TTL - per-message expiration only; routes expired digests to notify.exchange -> send
        return QueueBuilder.durable(props.bus().digestDelay())
                .withArgument("x-dead-letter-exchange", props.bus().exchange())
                .withArgument("x-dead-letter-routing-key", "send")
                .build();
    }

    // Bindings
    @Bean
    public Binding bindSendQueue(Queue notifySendQueue, DirectExchange notifyExchange) {
        return BindingBuilder.bind(notifySendQueue).to(notifyExchange).with("send");
    }

    @Bean
    public Binding bindRetry5sQueue(Queue notifyRetry5sQueue, DirectExchange notifyRetryExchange) {
        return BindingBuilder.bind(notifyRetry5sQueue).to(notifyRetryExchange).with("retry.5s");
    }

    @Bean
    public Binding bindRetry15sQueue(Queue notifyRetry15sQueue, DirectExchange notifyRetryExchange) {
        return BindingBuilder.bind(notifyRetry15sQueue).to(notifyRetryExchange).with("retry.15s");
    }

    @Bean
    public Binding bindRetry45sQueue(Queue notifyRetry45sQueue, DirectExchange notifyRetryExchange) {
        return BindingBuilder.bind(notifyRetry45sQueue).to(notifyRetryExchange).with("retry.45s");
    }

    @Bean
    public Binding bindRetry2mQueue(Queue notifyRetry2mQueue, DirectExchange notifyRetryExchange) {
        return BindingBuilder.bind(notifyRetry2mQueue).to(notifyRetryExchange).with("retry.2m");
    }

    @Bean
    public Binding bindRetry5mQueue(Queue notifyRetry5mQueue, DirectExchange notifyRetryExchange) {
        return BindingBuilder.bind(notifyRetry5mQueue).to(notifyRetryExchange).with("retry.5m");
    }

    @Bean
    public Binding bindDlqQueue(Queue notifyDlqQueue, DirectExchange notifyRetryExchange) {
        // DLQ bound to retry exchange for messages that exceed max retries
        return BindingBuilder.bind(notifyDlqQueue).to(notifyRetryExchange).with("dlq");
    }

    @Bean
    public Binding bindDigestDelayQueue(Queue notifyDigestDelayQueue, DirectExchange notifyExchange) {
        return BindingBuilder.bind(notifyDigestDelayQueue).to(notifyExchange).with("digest.delay");
    }

    // Listener container factory with virtual threads
    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            SimpleRabbitListenerContainerFactoryConfigurer configurer,
            ConnectionFactory connectionFactory) {
        var factory = new SimpleRabbitListenerContainerFactory();
        configurer.configure(factory, connectionFactory);
        factory.setPrefetchCount(50);
        factory.setDefaultRequeueRejected(false);
        factory.setAcknowledgeMode(AcknowledgeMode.MANUAL);
        factory.setObservationEnabled(true);
        factory.setTaskExecutor(new org.springframework.core.task.VirtualThreadTaskExecutor("rabbit-listener-"));
        return factory;
    }
}