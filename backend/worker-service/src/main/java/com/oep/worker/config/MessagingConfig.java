package com.oep.worker.config;

import com.oep.coremodel.constant.MessagingConstants;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class MessagingConfig {

    @Bean
    TopicExchange oepExchange() {
        return new TopicExchange(MessagingConstants.EXCHANGE);
    }

    /** Messages that fail after the listener's retries are dead-lettered here instead of being requeued forever. */
    @Bean
    DirectExchange deadLetterExchange() {
        return new DirectExchange(MessagingConstants.DLX);
    }

    @Bean
    Queue notificationDeadLetterQueue() {
        return QueueBuilder.durable(MessagingConstants.QUEUE_NOTIFICATION_DLQ).build();
    }

    @Bean
    Binding notificationDeadLetterBinding(Queue notificationDeadLetterQueue, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(notificationDeadLetterQueue).to(deadLetterExchange).with(MessagingConstants.DLQ_ROUTING_KEY);
    }

    // ---- video transcoding: one job at a time, failures are dead-lettered ----------------------------------------------
    @Bean
    Queue videoQueue() {
        return QueueBuilder.durable(MessagingConstants.QUEUE_VIDEO)
                .deadLetterExchange(MessagingConstants.DLX).deadLetterRoutingKey(MessagingConstants.DLQ_VIDEO_KEY).build();
    }

    @Bean
    Queue videoDeadLetterQueue() {
        return QueueBuilder.durable(MessagingConstants.QUEUE_VIDEO_DLQ).build();
    }

    @Bean
    Binding videoBinding(Queue videoQueue, TopicExchange oepExchange) {
        return BindingBuilder.bind(videoQueue).to(oepExchange).with(MessagingConstants.RK_VIDEO_TRANSCODE);
    }

    @Bean
    Binding videoDeadLetterBinding(Queue videoDeadLetterQueue, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(videoDeadLetterQueue).to(deadLetterExchange).with(MessagingConstants.DLQ_VIDEO_KEY);
    }

    @Bean
    Queue aiIndexQueue() {
        return QueueBuilder.durable(MessagingConstants.QUEUE_AI_INDEX)
                .deadLetterExchange(MessagingConstants.DLX)
                .deadLetterRoutingKey(MessagingConstants.DLQ_AI_INDEX_KEY).build();
    }

    @Bean
    Queue aiIndexDeadLetterQueue() {
        return QueueBuilder.durable(MessagingConstants.QUEUE_AI_INDEX_DLQ).build();
    }

    @Bean
    Binding aiIndexBinding(Queue aiIndexQueue, TopicExchange oepExchange) {
        return BindingBuilder.bind(aiIndexQueue).to(oepExchange).with(MessagingConstants.RK_AI_INDEX);
    }

    @Bean
    Binding aiIndexDeadLetterBinding(Queue aiIndexDeadLetterQueue, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(aiIndexDeadLetterQueue).to(deadLetterExchange).with(MessagingConstants.DLQ_AI_INDEX_KEY);
    }

    /** prefetch 1 + one consumer: a transcoding worker never holds more than one video. */
    @Bean
    org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory videoListenerFactory(
            org.springframework.boot.autoconfigure.amqp.SimpleRabbitListenerContainerFactoryConfigurer configurer,
            org.springframework.amqp.rabbit.connection.ConnectionFactory connectionFactory) {
        var factory = new org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory();
        configurer.configure(factory, connectionFactory);
        factory.setPrefetchCount(1);
        factory.setConcurrentConsumers(1);
        factory.setMaxConcurrentConsumers(1);
        return factory;
    }

    @Bean
    Queue notificationQueue() {
        return QueueBuilder.durable(MessagingConstants.QUEUE_NOTIFICATION)
                .deadLetterExchange(MessagingConstants.DLX)
                .deadLetterRoutingKey(MessagingConstants.DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    Queue scoreSyncQueue() {
        return QueueBuilder.durable(MessagingConstants.QUEUE_SCORE_SYNC)
                .deadLetterExchange(MessagingConstants.DLX)
                .deadLetterRoutingKey(MessagingConstants.DLQ_SCORE_SYNC_KEY)
                .build();
    }

    @Bean
    Queue scoreSyncDeadLetterQueue() {
        return QueueBuilder.durable(MessagingConstants.QUEUE_SCORE_SYNC_DLQ).build();
    }

    @Bean
    Binding scoreSyncDeadLetterBinding(Queue scoreSyncDeadLetterQueue, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(scoreSyncDeadLetterQueue).to(deadLetterExchange).with(MessagingConstants.DLQ_SCORE_SYNC_KEY);
    }

    @Bean
    Queue emailQueue() {
        return QueueBuilder.durable(MessagingConstants.QUEUE_EMAIL)
                .deadLetterExchange(MessagingConstants.DLX)
                .deadLetterRoutingKey(MessagingConstants.DLQ_EMAIL_KEY)
                .build();
    }

    @Bean
    Queue emailDeadLetterQueue() {
        return QueueBuilder.durable(MessagingConstants.QUEUE_EMAIL_DLQ).build();
    }

    @Bean
    Binding emailBinding(Queue emailQueue, TopicExchange oepExchange) {
        return BindingBuilder.bind(emailQueue).to(oepExchange).with(MessagingConstants.RK_EMAIL);
    }

    @Bean
    Binding emailDeadLetterBinding(Queue emailDeadLetterQueue, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(emailDeadLetterQueue).to(deadLetterExchange).with(MessagingConstants.DLQ_EMAIL_KEY);
    }

    /** Dedicated email retry policy: 3x exponential backoff before DLQ (BUG-05, WK-06). */
    @Bean
    org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory emailListenerFactory(
            org.springframework.boot.autoconfigure.amqp.SimpleRabbitListenerContainerFactoryConfigurer configurer,
            org.springframework.amqp.rabbit.connection.ConnectionFactory connectionFactory) {
        var factory = new org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory();
        configurer.configure(factory, connectionFactory);
        factory.setDefaultRequeueRejected(false);
        factory.setAdviceChain(org.springframework.amqp.rabbit.config.RetryInterceptorBuilder.stateless()
                .maxAttempts(3)
                .backOffOptions(1000, 2.0, 10000)
                .recoverer(new org.springframework.amqp.rabbit.retry.RejectAndDontRequeueRecoverer())
                .build());
        return factory;
    }

    @Bean
    Binding notificationBinding(Queue notificationQueue, TopicExchange oepExchange) {
        return BindingBuilder.bind(notificationQueue).to(oepExchange).with(MessagingConstants.RK_NOTIFICATION);
    }

    @Bean
    Binding scoreSyncBinding(Queue scoreSyncQueue, TopicExchange oepExchange) {
        return BindingBuilder.bind(scoreSyncQueue).to(oepExchange).with(MessagingConstants.RK_SCORE_SYNC);
    }

    // ---- Mass Exam async submission pipeline (W01) -----------------------------------------------------------------------
    @Bean
    Queue examSubmissionQueue() {
        return QueueBuilder.durable(MessagingConstants.QUEUE_EXAM_SUBMISSION)
                .deadLetterExchange(MessagingConstants.DLX)
                .deadLetterRoutingKey(MessagingConstants.DLQ_EXAM_SUBMISSION_KEY)
                .build();
    }

    @Bean
    Queue examSubmissionDeadLetterQueue() {
        return QueueBuilder.durable(MessagingConstants.QUEUE_EXAM_SUBMISSION_DLQ).build();
    }

    @Bean
    Binding examSubmissionBinding(Queue examSubmissionQueue, TopicExchange oepExchange) {
        return BindingBuilder.bind(examSubmissionQueue).to(oepExchange).with(MessagingConstants.RK_EXAM_SUBMISSION);
    }

    @Bean
    Binding examSubmissionDeadLetterBinding(Queue examSubmissionDeadLetterQueue, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(examSubmissionDeadLetterQueue).to(deadLetterExchange)
                .with(MessagingConstants.DLQ_EXAM_SUBMISSION_KEY);
    }

    @Bean
    org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory examSubmissionListenerFactory(
            org.springframework.boot.autoconfigure.amqp.SimpleRabbitListenerContainerFactoryConfigurer configurer,
            org.springframework.amqp.rabbit.connection.ConnectionFactory connectionFactory) {
        var factory = new org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory();
        configurer.configure(factory, connectionFactory);
        factory.setConcurrentConsumers(4);
        factory.setMaxConcurrentConsumers(8);
        factory.setPrefetchCount(10);
        return factory;
    }

    @Bean
    MessageConverter jsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }
}
