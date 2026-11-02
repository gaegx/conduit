package com.diploma.platform.research.config;

import com.diploma.platform.research.messaging.FactPublisher;
import com.diploma.platform.research.messaging.RedisStreamFactPublisher;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
public class ResearchMessagingConfig {

    @Bean
    @ConditionalOnProperty(prefix = "app.research.redis", name = "enabled", havingValue = "false")
    FactPublisher noopFactPublisher() {
        return envelope -> {
            // Redis off: only sync POST /api/study
        };
    }

    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(prefix = "app.research.redis", name = "enabled", havingValue = "true", matchIfMissing = true)
    static class RedisEnabledConfig {

        @Bean
        LettuceConnectionFactory redisConnectionFactory(
                @Value("${spring.data.redis.host:localhost}") String host,
                @Value("${spring.data.redis.port:6379}") int port) {
            return new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port));
        }

        @Bean
        StringRedisTemplate stringRedisTemplate(RedisConnectionFactory connectionFactory) {
            return new StringRedisTemplate(connectionFactory);
        }

        @Bean
        FactPublisher factPublisher(StringRedisTemplate redisTemplate) {
            return new RedisStreamFactPublisher(redisTemplate);
        }
    }
}
