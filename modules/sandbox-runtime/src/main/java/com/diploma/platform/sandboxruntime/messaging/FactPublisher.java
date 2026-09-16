package com.diploma.platform.sandboxruntime.messaging;

import com.diploma.platform.events.EventEnvelope;

public interface FactPublisher {

    void publish(EventEnvelope envelope);
}
