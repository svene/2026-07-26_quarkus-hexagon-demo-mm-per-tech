package org.svenehrke.triptychdemo.cross.cart;

import java.util.List;
import java.util.Optional;

/** A cart as the customer sees it; a closed cart has no lines. */
public record Cart(CartStatus status, List<CartLine> lines) {

	public Cart {
		lines = List.copyOf(lines);
	}

	public Optional<CartLine> line(String productName) {
		return lines.stream().filter(l -> l.productName().equals(productName)).findFirst();
	}

	public int reserved(String productName) {
		return line(productName).map(CartLine::reserved).orElse(0);
	}
}
