package org.svenehrke.triptychdemo.cross.cart;

import java.util.List;

/** Result of {@link CartRepositorySPI#checkout}. */
public sealed interface CheckoutResult {

	/** The cart's lines as they were at the checkout, incl. those with nothing reserved. */
	record CheckedOut(List<CartLine> lines) implements CheckoutResult {

		public CheckedOut {
			lines = List.copyOf(lines);
		}
	}

	/** No such cart: nothing was ever picked into it. */
	record Unknown() implements CheckoutResult {}

	/** Checked out before (e.g. a redelivered checkout): nothing is sold twice. */
	record AlreadyCheckedOut() implements CheckoutResult {}

	/** An online cart left alone too long: its reservations went back into stock, nothing to sell. */
	record Expired() implements CheckoutResult {}
}
