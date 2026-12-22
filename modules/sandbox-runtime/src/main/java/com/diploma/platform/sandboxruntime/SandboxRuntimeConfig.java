package com.diploma.platform.sandboxruntime;

import com.diploma.platform.sandboxruntime.instance.InstanceRepository;
import com.diploma.platform.sandboxruntime.messaging.FactPublisher;
import com.diploma.platform.sandboxruntime.messaging.RedisStreamFactPublisher;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
class SandboxRuntimeConfig {

    @Bean
    @ConditionalOnMissingBean
    StringRedisTemplate stringRedisTemplate(RedisConnectionFactory connectionFactory) {
        return new StringRedisTemplate(connectionFactory);
    }

    @Bean
    FactPublisher factPublisher(StringRedisTemplate redisTemplate) {
        return new RedisStreamFactPublisher(redisTemplate);
    }

    @Bean
    InstanceRepository instanceRepository(com.diploma.platform.sandboxruntime.instance.InstanceStateStore stateStore) {
        return new InstanceRepository(stateStore);
    }
}
