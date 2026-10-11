package org.svenehrke.triptychdemo.cross.cart;

/** Result of {@link CartRepositorySPI#reserve}. */
public sealed interface PickResult {

	/**
	 * The cart's line before and after the pick ({@code before} has 0/0 for a product new in the cart);
	 * {@code available}: what is left at the location afterwards - 0 for a product it has no stock row for.
	 */
	record Reserved(CartLine before, CartLine after, int available) implements PickResult {

		public boolean stockChanged() {
			return before.reserved() != after.reserved();
		}

		/** What the pick adds to the demand: a raised wanted quantity counts, a lowered one doesn't. */
		public int addedDemand() {
			return Math.max(0, after.wanted() - before.wanted());
		}
	}

	/** The cart was already checked out (e.g. a pick redelivered after the checkout): nothing reserved. */
	record CartClosed() implements PickResult {}
}
