package org.svenehrke.triptychdemo.cross.cart;

import org.svenehrke.triptychdemo.cross.location.Replenished;

import java.time.Instant;

/**
 * The open carts per location and what is reserved in them. A reservation is taken off the stock's available amount
 * at once, so everything that reads the stock sees reserved units as gone; the cart lines remember them.
 */
public interface CartRepositorySPI {

	/**
	 * Sets the cart's quantity of the product to {@code pick.wanted()}, as far as there is stock: the reserved quantity
	 * is at most what is available plus what the cart already holds of it. Creates the cart on its first pick. Locks
	 * the cart, then the stock row, in one transaction: concurrent picks of the last units never both get them.
	 */
	PickResult reserve(Replenished location, Pick pick, Instant now);

	/**
	 * Closes the cart: its reserved quantities are sold (they already left the stock with the pick). A checked-out cart
	 * is kept, so a repeated checkout or pick is recognized, and deleted once it was checked out before
	 * {@code keepSince}.
	 */
	CheckoutResult checkout(Replenished location, String cartId, Instant now, Instant keepSince);

	CartsSummary summary(Replenished location);
}
