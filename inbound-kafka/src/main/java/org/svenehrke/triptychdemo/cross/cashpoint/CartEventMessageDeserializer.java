package org.svenehrke.triptychdemo.cross.cashpoint;

import io.quarkus.kafka.client.serialization.ObjectMapperDeserializer;

public class CartEventMessageDeserializer extends ObjectMapperDeserializer<CartEventMessage> {
    public CartEventMessageDeserializer() { super(CartEventMessage.class); }
}
