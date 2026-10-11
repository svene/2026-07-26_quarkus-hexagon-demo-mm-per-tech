package org.svenehrke.triptychdemo.external.inbound.kafka.cashpoint;

/** What a customer wants of one product - not capped at the stock: the shop's system reserves what is there. */
public record BasketItem(String productName, int quantity) {}
