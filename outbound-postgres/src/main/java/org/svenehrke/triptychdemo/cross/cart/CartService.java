package org.svenehrke.triptychdemo.cross.cart;

import org.svenehrke.triptychdemo.cross.inventory.StockTable;
import org.svenehrke.triptychdemo.cross.location.Replenished;
import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Always the cart first, then the stock row(s): a pick, a checkout and an expiry of the same cart wait for each other,
 * and two picks of the same product (in different carts) for the stock row - in the same order everywhere, so no
 * deadlock.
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
        if (carts.lockOrCreate(location, pick.cartId(), now) != CartStatus.OPEN) {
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
    public boolean touch(Replenished location, String cartId, Instant now) {
        return carts.touch(location, cartId, now);
    }

    @Override
    @Transactional
    public CheckoutResult checkout(Replenished location, String cartId, Instant now, Instant keepSince) {
        var status = carts.lock(location, cartId);
        if (status.isEmpty()) return new CheckoutResult.Unknown();
        switch (status.get()) {
            case CHECKED_OUT -> { return new CheckoutResult.AlreadyCheckedOut(); }
            case EXPIRED -> { return new CheckoutResult.Expired(); }
            case OPEN -> { }
        }
        var lines = carts.lines(location, cartId);
        carts.close(location, cartId, CartStatus.CHECKED_OUT, now);
        carts.deleteClosedBefore(keepSince);
        return new CheckoutResult.CheckedOut(lines);
    }

    /** Not {@code @Transactional}: each cart gets a transaction of its own, so a run never holds many locks. */
    @Override
    public List<ExpiredCart> expireInactiveSince(Replenished location, Instant cutoff) {
        var expired = new ArrayList<ExpiredCart>();
        for (var cartId : QuarkusTransaction.requiringNew().call(() -> carts.inactiveSince(location, cutoff))) {
            QuarkusTransaction.requiringNew().call(() -> expire(location, cartId, cutoff)).ifPresent(expired::add);
        }
        return expired;
    }

    private Optional<ExpiredCart> expire(Replenished location, String cartId, Instant cutoff) {
        if (!carts.lockIfInactive(location, cartId, cutoff)) return Optional.empty();
        var lines = carts.lines(location, cartId); // sorted by product name: the stock rows are locked in that order
        for (var line : lines) {
            if (line.reserved() == 0) continue;
            stockTable.findByNameForUpdate(location, line.productName())
                .ifPresent(row -> stockTable.addAvailable(row.id(), line.reserved()));
        }
        carts.close(location, cartId, CartStatus.EXPIRED, Instant.now());
        return Optional.of(new ExpiredCart(cartId, lines));
    }

    @Override
    @Transactional
    public Optional<Cart> find(Replenished location, String cartId) {
        return carts.status(location, cartId).map(status -> new Cart(status, carts.lines(location, cartId)));
    }

    @Override
    public CartsSummary summary(Replenished location) {
        return new CartsSummary(carts.reservedByProduct(location), carts.openCarts(location));
    }
}
