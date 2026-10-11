package org.svenehrke.triptychdemo.cross.cart;

/**
 * {@code OPEN}: picks reserve into it. {@code CHECKED_OUT}: sold. {@code EXPIRED}: an online cart left alone too long,
 * its reservations went back into stock. A closed cart (checked out or expired) is kept for a while without its lines,
 * so a repeated pick or checkout is recognized.
 */
public enum CartStatus { OPEN, CHECKED_OUT, EXPIRED }
