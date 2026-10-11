package org.svenehrke.triptychdemo.cross.cart;

import org.svenehrke.triptychdemo.cross.location.Replenished;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The carts per location and what is reserved in them. A reservation is taken off the stock's available amount at
 * once, so everything that reads the stock sees reserved units as gone; the cart lines remember them. Always the cart
 * row first, then the stock row, so concurrent picks, checkouts and expiries cannot deadlock.
 */
public interface CartRepositorySPI {

	/**
	 * Sets the cart's quantity of the product to {@code pick.wanted()}, as far as there is stock: the reserved quantity
	 * is at most what is available plus what the cart already holds of it. Creates the cart on its first pick, and
	 * marks it active at {@code now}. One transaction: concurrent picks of the last units never both get them.
	 */
	PickResult reserve(Replenished location, Pick pick, Instant now);

	/** Marks an open cart active at {@code now}, without changing it; false if there is no open cart. */
	boolean touch(Replenished location, String cartId, Instant now);

	/**
	 * Closes the cart: its reserved quantities are sold (they already left the stock with the pick). A closed cart
	 * is kept, so a repeated checkout or pick is recognized, and deleted once it was closed before {@code keepSince}.
	 */
	CheckoutResult checkout(Replenished location, String cartId, Instant now, Instant keepSince);

	/**
	 * Expires the location's open carts last active before {@code cutoff}: their reserved quantities go back into
	 * stock, they are marked expired and lose their lines. One transaction per cart; a cart another transaction holds
	 * (a pick right now) is skipped - it is active anyway.
	 */
	List<ExpiredCart> expireInactiveSince(Replenished location, Instant cutoff);

	Optional<Cart> find(Replenished location, String cartId);

	CartsSummary summary(Replenished location);
}
