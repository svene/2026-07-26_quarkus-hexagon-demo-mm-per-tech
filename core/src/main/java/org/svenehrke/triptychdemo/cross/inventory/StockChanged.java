package org.svenehrke.triptychdemo.cross.inventory;

import org.svenehrke.triptychdemo.cross.location.Replenished;

import java.util.Set;

/**
 * What is available of {@code productNames} at {@code location} changed by a customer: an online checkout took stock,
 * or a pick into a cart reserved some (or gave some back).
 */
public record StockChanged(Replenished location, Set<String> productNames) implements InventoryEvent {

	public StockChanged {
		productNames = Set.copyOf(productNames);
	}
}
