package com.diploma.platform.research.messaging;

import com.diploma.platform.events.EventEnvelope;

public interface FactPublisher {

    void publish(EventEnvelope envelope);
}
