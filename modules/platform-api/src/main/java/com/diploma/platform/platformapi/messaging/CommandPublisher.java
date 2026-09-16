package com.diploma.platform.platformapi.messaging;

import com.diploma.platform.events.EventEnvelope;

public interface CommandPublisher {

    void publish(EventEnvelope envelope);
}
