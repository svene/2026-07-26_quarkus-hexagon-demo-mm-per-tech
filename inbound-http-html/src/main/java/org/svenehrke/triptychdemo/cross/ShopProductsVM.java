package org.svenehrke.triptychdemo.cross;

import java.util.List;

/** {@code expired}: the customer's cart expired (left alone too long), its reservations are back in stock. */
public record ShopProductsVM(List<ProductRowVM> products, boolean expired) {}
