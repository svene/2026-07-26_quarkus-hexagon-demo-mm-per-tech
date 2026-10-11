package org.svenehrke.triptychdemo.cross.cart;

import java.util.List;

/** A cart whose reservations {@link CartRepositorySPI#expireInactiveSince} gave back: the lines as they were. */
public record ExpiredCart(String cartId, List<CartLine> lines) {

	public ExpiredCart {
		lines = List.copyOf(lines);
	}
}
