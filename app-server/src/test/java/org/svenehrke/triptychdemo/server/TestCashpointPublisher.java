package org.svenehrke.triptychdemo.server;

import org.svenehrke.triptychdemo.cross.cashpoint.CartEventMessage;
import io.smallrye.reactive.messaging.kafka.api.OutgoingKafkaRecordMetadata;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.Message;

/** Keyed by cart id, like the cashpoint stub: a cart's events stay in order. */
@ApplicationScoped
public class TestCashpointPublisher {

    @Inject @Channel("testing-cashpoint-cart-events-out") Emitter<CartEventMessage> emitter;

    public void pick(String storeId, String cartId, String productName, int wanted) {
        publish(new CartEventMessage.ItemPicked(storeId, cartId, productName, wanted));
    }

    public void checkout(String storeId, String cartId) {
        publish(new CartEventMessage.CartCheckedOut(storeId, cartId));
    }

    public void publish(CartEventMessage message) {
        emitter.send(Message.of(message)
            .addMetadata(OutgoingKafkaRecordMetadata.<String>builder().withKey(message.cartId()).build()));
    }
}
