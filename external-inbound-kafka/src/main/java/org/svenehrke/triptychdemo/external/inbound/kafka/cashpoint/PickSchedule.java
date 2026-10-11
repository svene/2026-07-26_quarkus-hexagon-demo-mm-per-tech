package org.svenehrke.triptychdemo.external.inbound.kafka.cashpoint;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * When the customers take each product of their basket: spread at random over their shopping time. Remembers which
 * carts got any pick at all, since only those are checked out (an empty cart is no purchase).
 *
 * <p>Not thread-safe, like {@link StoreSimulation}.
 */
final class PickSchedule {

    record Planned(Instant at, String storeId, String cartId, BasketItem item) {}

    private final PriorityQueue<Planned> planned = new PriorityQueue<>(Comparator.comparing(Planned::at));
    private final Set<String> cartsWithPicks = new HashSet<>();

    /** Plans the picks of {@code basket} between {@code from} and {@code until}, the end of the shopping. */
    void plan(String storeId, String cartId, List<BasketItem> basket, Instant from, Instant until, RandomGenerator random) {
        long span = Math.max(1, Duration.between(from, until).toNanos());
        for (var item : basket) {
            planned.add(new Planned(from.plusNanos(random.nextLong(span)), storeId, cartId, item));
            cartsWithPicks.add(cartId);
        }
    }

    /** The picks due at {@code now}, earliest first; they are no longer planned. */
    List<Planned> due(Instant now) {
        var due = new ArrayList<Planned>();
        while (!planned.isEmpty() && !planned.peek().at().isAfter(now)) due.add(planned.poll());
        return due;
    }

    /**
     * The cart's picks not sent yet, earliest first (none: they were all due before the customer was done shopping),
     * and whether the cart got any pick; forgets the cart.
     */
    Checkout checkout(String cartId) {
        var remaining = planned.stream().filter(p -> p.cartId().equals(cartId))
            .sorted(Comparator.comparing(Planned::at)).toList();
        planned.removeAll(remaining);
        return new Checkout(remaining, cartsWithPicks.remove(cartId));
    }

    record Checkout(List<Planned> remaining, boolean hadPicks) {}
}
