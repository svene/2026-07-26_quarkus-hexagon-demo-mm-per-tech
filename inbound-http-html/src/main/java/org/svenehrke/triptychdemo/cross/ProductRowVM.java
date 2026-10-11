package org.svenehrke.triptychdemo.cross;

/**
 * A product in the shop as this customer sees it: {@code availableAmount} is what they can get - what is left plus
 * what their cart already holds of it; {@code quantity} what their cart holds (null: not in the cart); {@code hint}
 * why they got less than they wanted (null: they got it all).
 */
public record ProductRowVM(String name, String type, int availableAmount, Integer quantity, String hint) {}
