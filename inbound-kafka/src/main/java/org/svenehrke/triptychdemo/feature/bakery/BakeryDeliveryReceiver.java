package org.svenehrke.triptychdemo.feature.bakery;

import org.svenehrke.triptychdemo.cross.auditlog.AuditLogHandler;
import org.svenehrke.triptychdemo.cross.inventory.InventoryHandler;

import com.acmebakery.delivery.DeliveryNotification;

import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.validation.ConstraintViolation;
import org.eclipse.microprofile.faulttolerance.Retry;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.svenehrke.triptychdemo.cross.kafka.UnprocessableMessageException;

import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.stream.Collectors;

@ApplicationScoped
public class BakeryDeliveryReceiver {

    @Inject
    InventoryHandler inventoryHandler;
    @Inject
    AuditLogHandler auditLog;

    @Incoming("bakery-deliveries")
    @RunOnVirtualThread
    @Retry(maxRetries = 3, delay = 1, delayUnit = ChronoUnit.SECONDS, abortOn = UnprocessableMessageException.class)
    public void receive(DeliveryNotification message) {
        logReceived(message);
        validated(message).ifPresent(inventoryHandler::updateBakeryAmount);
    }

    private void logReceived(DeliveryNotification message) {
        auditLog.log("BakeryDeliveryReceiver: BAKERY_DELIVERY_RECEIVED",
            message == null ? "null payload (tombstone)" : message.getProductName() + " qty=" + message.getQuantity());
    }

    // Empty if the message is invalid (audit-logged, then skipped).
    private Optional<BakeryDelivery> validated(DeliveryNotification message) {
        rejectUnprocessable(message);
        // Mapping: DeliveryNotification (generated from the supplier's Avro schema) -> BakeryDelivery:
        return switch (BakeryDelivery.parse(message.getProductName(), message.getQuantity())) {
            case ParsedBakeryDelivery.Invalid invalid -> {
                String errors = invalid.violations().stream()
                    .map(ConstraintViolation::getMessage)
                    .collect(Collectors.joining(", "));
                auditLog.log("BakeryDeliveryReceiver: INVALID",
                    "%s, %d: %s".formatted(message.getProductName(), message.getQuantity(), errors));
                yield Optional.empty();
            }
            case BakeryDelivery bakeryDelivery -> Optional.of(bakeryDelivery);
        };
    }

    // UnprocessableMessageException skips @Retry and sends the message to the dead-letter topic (see DeadLetterOrFailStop).
    // Undeserializable messages never get here: SmallRye sends those to the DLQ directly.
    private static void rejectUnprocessable(DeliveryNotification message) {
        if (message == null) {
            throw new UnprocessableMessageException("null payload (tombstone)");
        }
    }
}
