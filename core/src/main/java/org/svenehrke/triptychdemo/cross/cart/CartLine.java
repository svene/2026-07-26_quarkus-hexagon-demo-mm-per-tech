package org.svenehrke.triptychdemo.cross.cart;

/** One product in a cart: what the customer wanted, and what was reserved for them (at most what was available). */
public record CartLine(String productName, int wanted, int reserved) {}
