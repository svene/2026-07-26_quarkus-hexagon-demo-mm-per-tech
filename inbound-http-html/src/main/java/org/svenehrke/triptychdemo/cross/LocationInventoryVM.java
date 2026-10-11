package org.svenehrke.triptychdemo.cross;

import java.util.List;

/** {@code cartUnits} / {@code openCarts}: what the customers' open carts hold, reserved off the stock. */
public record LocationInventoryVM(String locationId, String locationName, List<LocationProductRowVM> products,
                                  int cartUnits, int openCarts, List<PurchaseVM> purchases, List<RequestVM> requests) {}
