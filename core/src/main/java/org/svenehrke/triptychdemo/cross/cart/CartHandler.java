package org.svenehrke.triptychdemo.cross.cart;

import org.svenehrke.triptychdemo.cross.auditlog.AuditLogSPI;
import org.svenehrke.triptychdemo.cross.events.AsyncEvents;
import org.svenehrke.triptychdemo.cross.inventory.CartCheckedOut;
import org.svenehrke.triptychdemo.cross.inventory.InventoryRepositorySPI;
import org.svenehrke.triptychdemo.cross.inventory.StockChanged;
import org.svenehrke.triptychdemo.cross.location.Replenished;
import org.svenehrke.triptychdemo.cross.purchase.Purchase;
import org.svenehrke.triptychdemo.cross.purchase.PurchaseHandler;
import org.svenehrke.triptychdemo.cross.purchase.PurchaseItem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Stock is reserved as it goes into the cart, like at a shelf: only one customer at a time can take from it, whoever
 * comes first gets what is there, the next one what is left. A pick is never rejected, it is capped at the stock; the
 * checkout sells what the cart holds, so it cannot fail on stock. Store carts don't expire: what is picked is bought.
 * <p>
 * The demand (what the reorder levels are learned from) is recorded at the pick, with what the customer
 * <em>wanted</em>: "wanted 5, got 3" is lost demand, too.
 */
@ApplicationScoped
public class CartHandler {

    /** How long a checked-out cart is kept to recognize a repeated pick or checkout: like the purchases. */
    static final Duration CHECKED_OUT_RETENTION = Duration.ofMinutes(30);

    @Inject
    CartRepositorySPI cartRepository;
    @Inject
    InventoryRepositorySPI inventoryRepository;
    @Inject
    PurchaseHandler purchaseHandler;
    @Inject
    AuditLogSPI auditLog;
    @Inject
    AsyncEvents inventoryEvents;

    public PickResult pick(Replenished location, Pick pick) {
        var result = cartRepository.reserve(location, pick, Instant.now());
        switch (result) {
            case PickResult.CartClosed closed -> auditLog.log("CartHandler: CART_CLOSED",
                "%s cart %s: %s qty=%d ignored, already checked out".formatted(
                    location.id(), pick.cartId(), pick.productName(), pick.wanted()));
            case PickResult.Reserved reserved -> {
                if (reserved.addedDemand() > 0) {
                    inventoryRepository.recordDemand(location, new TreeMap<>(Map.of(pick.productName(), reserved.addedDemand())));
                }
                if (reserved.stockChanged()) {
                    inventoryEvents.fire(new StockChanged(location, Set.of(pick.productName())));
                }
                auditLog.log("CartHandler: ITEM_RESERVED", "%s cart %s: %s wanted=%d reserved=%d available=%d".formatted(
                    location.id(), pick.cartId(), pick.productName(), reserved.after().wanted(),
                    reserved.after().reserved(), reserved.available()));
            }
        }
        return result;
    }

    /** Sells what the cart holds; a cart with nothing reserved (e.g. everything was out of stock) is no purchase. */
    public CheckoutResult checkout(Replenished location, String cartId) {
        var now = Instant.now();
        var result = cartRepository.checkout(location, cartId, now, now.minus(CHECKED_OUT_RETENTION));
        switch (result) {
            case CheckoutResult.Unknown unknown ->
                auditLog.log("CartHandler: CART_UNKNOWN", "%s cart %s: nothing to check out".formatted(location.id(), cartId));
            case CheckoutResult.AlreadyCheckedOut already ->
                auditLog.log("CartHandler: CART_CLOSED", "%s cart %s: already checked out".formatted(location.id(), cartId));
            case CheckoutResult.CheckedOut checkedOut -> {
                var items = checkedOut.lines().stream()
                    .filter(l -> l.reserved() > 0)
                    .map(l -> new PurchaseItem(l.productName(), l.reserved()))
                    .toList();
                if (!items.isEmpty()) purchaseHandler.record(location, new Purchase(items));
                inventoryEvents.fire(new CartCheckedOut(location));
                auditLog.log("CartHandler: CART_CHECKED_OUT", "%s cart %s: %s".formatted(location.id(), cartId,
                    items.isEmpty() ? "nothing reserved"
                        : items.stream().map(i -> i.productName() + " qty=" + i.quantity()).collect(Collectors.joining(", "))));
            }
        }
        return result;
    }

    public CartsSummary summary(Replenished location) {
        return cartRepository.summary(location);
    }
}
