package org.svenehrke.triptychdemo.external.inbound.kafka.cashpoint;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;

/** What the checkout system sends about a cart, with a {@code "type"} property naming the message. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
sealed interface CartEvent {

    String cartId();

    /** {@code wanted}: the cart's quantity of the product (set, not added). */
    @JsonTypeName("ITEM_PICKED")
    record ItemPicked(String storeId, String cartId, String productName, int wanted) implements CartEvent {}

    @JsonTypeName("CART_CHECKED_OUT")
    record CartCheckedOut(String storeId, String cartId) implements CartEvent {}
}
