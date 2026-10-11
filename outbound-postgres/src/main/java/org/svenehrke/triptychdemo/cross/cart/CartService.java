package org.svenehrke.triptychdemo.cross.cart;

import org.svenehrke.triptychdemo.cross.inventory.StockTable;
import org.svenehrke.triptychdemo.cross.location.Replenished;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Instant;

/**
 * Always the cart first, then the stock row: a pick and a checkout of the same cart wait for each other, and two
 * picks of the same product (in different carts) for the stock row - in the same order everywhere, so no deadlock.
 */
@ApplicationScoped
public class CartService implements CartRepositorySPI {

    @Inject
    CartTable carts;

    @Inject
    StockTable stockTable;

    @Override
    @Transactional
    public PickResult reserve(Replenished location, Pick pick, Instant now) {
        if (carts.lockOrCreate(location, pick.cartId(), now) == CartTable.Status.CHECKED_OUT) {
            return new PickResult.CartClosed();
        }
        carts.touch(location, pick.cartId(), now);
        var before = carts.line(location, pick.cartId(), pick.productName());
        var row = stockTable.findByNameForUpdate(location, pick.productName());
        // what this cart could have: what is left, plus what it already holds
        int obtainable = row.map(r -> r.availableAmount() + before.reserved()).orElse(0);
        var after = new CartLine(pick.productName(), pick.wanted(), Math.min(pick.wanted(), obtainable));
        int available = obtainable - after.reserved();
        if (row.isPresent() && after.reserved() != before.reserved()) {
            stockTable.setAvailable(row.get().id(), available);
        }
        carts.setLine(location, pick.cartId(), after);
        return new PickResult.Reserved(before, after, available);
    }

    @Override
    @Transactional
    public CheckoutResult checkout(Replenished location, String cartId, Instant now, Instant keepSince) {
        var status = carts.lock(location, cartId);
        if (status.isEmpty()) return new CheckoutResult.Unknown();
        if (status.get() == CartTable.Status.CHECKED_OUT) return new CheckoutResult.AlreadyCheckedOut();
        var lines = carts.lines(location, cartId);
        carts.close(location, cartId, now);
        carts.deleteCheckedOutBefore(keepSince);
        return new CheckoutResult.CheckedOut(lines);
    }

    @Override
    public CartsSummary summary(Replenished location) {
        return new CartsSummary(carts.reservedByProduct(location), carts.openCarts(location));
    }
}
