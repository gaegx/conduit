package com.diploma.platform.platformapi.messaging;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
class RedisStreamsConfig {

    @Bean
    @ConditionalOnMissingBean
    StringRedisTemplate stringRedisTemplate(RedisConnectionFactory connectionFactory) {
        return new StringRedisTemplate(connectionFactory);
    }

    @Bean
    CommandPublisher commandPublisher(StringRedisTemplate redisTemplate) {
        return new RedisStreamCommandPublisher(redisTemplate);
    }
}
