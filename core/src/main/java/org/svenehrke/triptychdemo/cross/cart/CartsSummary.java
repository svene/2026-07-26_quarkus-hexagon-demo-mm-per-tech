package org.svenehrke.triptychdemo.cross.cart;

import java.util.Map;

/** What is in the open carts of a location: units reserved per product, and the number of open carts. */
public record CartsSummary(Map<String, Integer> reservedByProduct, int openCarts) {

	public CartsSummary {
		reservedByProduct = Map.copyOf(reservedByProduct);
	}

	public int reservedUnits() {
		return reservedByProduct.values().stream().mapToInt(Integer::intValue).sum();
	}

	public int reserved(String productName) {
		return reservedByProduct.getOrDefault(productName, 0);
	}
}
