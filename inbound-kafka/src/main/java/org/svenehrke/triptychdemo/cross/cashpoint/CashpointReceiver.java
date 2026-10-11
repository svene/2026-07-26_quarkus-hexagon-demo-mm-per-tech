package org.svenehrke.triptychdemo.cross.cashpoint;

import org.svenehrke.triptychdemo.cross.auditlog.AuditLogHandler;
import org.svenehrke.triptychdemo.cross.cart.CartHandler;
import org.svenehrke.triptychdemo.cross.cart.ParsedPick;
import org.svenehrke.triptychdemo.cross.cart.Pick;
import org.svenehrke.triptychdemo.cross.location.Locations;
import org.svenehrke.triptychdemo.cross.location.Store;

import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.faulttolerance.Retry;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.svenehrke.triptychdemo.cross.kafka.UnprocessableMessageException;

import java.time.temporal.ChronoUnit;
import java.util.Optional;

/**
 * The stores' carts: each pick reserves stock, the checkout at a till sells the cart ({@link CartHandler}). Both are
 * safe to receive twice - a pick sets a quantity, a cart is checked out once.
 */
@ApplicationScoped
public class CashpointReceiver {

    @Inject
    CartHandler cartHandler;
    @Inject
    AuditLogHandler auditLog;

    @Incoming("cashpoint-cart-events")
    @RunOnVirtualThread
    @Retry(maxRetries = 3, delay = 1, delayUnit = ChronoUnit.SECONDS, abortOn = UnprocessableMessageException.class)
    public void receive(CartEventMessage message) {
        logReceived(message);
        rejectUnprocessable(message);
        var store = store(message);
        if (store.isEmpty()) return;
        switch (message) {
            case CartEventMessage.ItemPicked picked -> {
                if (validated(picked) instanceof Pick pick) cartHandler.pick(store.get(), pick);
            }
            case CartEventMessage.CartCheckedOut checkedOut -> cartHandler.checkout(store.get(), checkedOut.cartId());
        }
    }

    private void logReceived(CartEventMessage message) {
        switch (message) {
            case null -> auditLog.log("CashpointReceiver: CART_EVENT_RECEIVED", "null payload (tombstone)");
            case CartEventMessage.ItemPicked p -> auditLog.log("CashpointReceiver: ITEM_PICKED_RECEIVED",
                "%s cart %s: %s wanted=%s".formatted(p.storeId(), p.cartId(), p.productName(), p.wanted()));
            case CartEventMessage.CartCheckedOut c -> auditLog.log("CashpointReceiver: CART_CHECKED_OUT_RECEIVED",
                "%s cart %s".formatted(c.storeId(), c.cartId()));
        }
    }

    // Empty if storeId names no store (audit-logged, then skipped), like any other invalid content.
    private Optional<Store> store(CartEventMessage message) {
        var store = Locations.storeById(message.storeId());
        if (store.isEmpty()) {
            auditLog.log("CashpointReceiver: INVALID",
                "cart %s: storeId '%s' is not a store".formatted(message.cartId(), message.storeId()));
        }
        return store;
    }

    // Invalid content is audit-logged, then skipped.
    private ParsedPick validated(CartEventMessage.ItemPicked picked) {
        var parsed = Pick.parse(picked.cartId(), picked.productName(), picked.wanted());
        if (parsed instanceof ParsedPick.Invalid invalid) {
            auditLog.log("CashpointReceiver: INVALID", "cart %s: %s wanted=%d: %s".formatted(
                picked.cartId(), picked.productName(), picked.wanted(), String.join(", ", invalid.messages())));
        }
        return parsed;
    }

    // UnprocessableMessageException skips @Retry and sends the message to the dead-letter topic (see DeadLetterOrFailStop).
    // Undeserializable messages (also an unknown "type") never get here: SmallRye sends those to the DLQ directly.
    private static void rejectUnprocessable(CartEventMessage message) {
        if (message == null) {
            throw new UnprocessableMessageException("null payload (tombstone)");
        }
        if (message.storeId() == null) {
            throw new UnprocessableMessageException("storeId is required");
        }
        if (message.cartId() == null) {
            throw new UnprocessableMessageException("cartId is required");
        }
        if (message instanceof CartEventMessage.ItemPicked picked && picked.wanted() == null) {
            throw new UnprocessableMessageException("wanted is required");
        }
    }
}
