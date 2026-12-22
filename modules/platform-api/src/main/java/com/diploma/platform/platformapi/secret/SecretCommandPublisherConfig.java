package com.diploma.platform.platformapi.secret;

import com.diploma.platform.platformapi.messaging.CommandPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

@Configuration
class SecretCommandPublisherConfig {

    @Bean
    @Primary
    CommandPublisher secretInjectingCommandPublisher(
            @Qualifier("commandPublisher") CommandPublisher commandPublisher,
            SecretService secretService,
            ObjectMapper objectMapper,
            SecretCipher cipher) {
        return new SecretInjectingCommandPublisher(commandPublisher, secretService, objectMapper, cipher);
    }
}
