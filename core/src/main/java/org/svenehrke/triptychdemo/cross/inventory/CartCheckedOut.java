package org.svenehrke.triptychdemo.cross.inventory;

import org.svenehrke.triptychdemo.cross.location.Replenished;

/**
 * A cart at {@code location} was checked out: no stock changed (the pick reserved it), but the open carts and the
 * purchases did. In this package because {@link InventoryEvent} is sealed.
 */
public record CartCheckedOut(Replenished location) implements InventoryEvent {}
